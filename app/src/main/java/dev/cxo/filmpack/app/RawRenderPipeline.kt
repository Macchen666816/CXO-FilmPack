package dev.cxo.filmpack.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import dev.cxo.filmpack.core.PostProcessSettings
import dev.cxo.filmpack.core.PostProcessTransform
import dev.cxo.filmpack.core.RawCameraNormalization
import dev.cxo.filmpack.core.RawColorIntentEstimator
import dev.cxo.filmpack.core.RawOriginalTone
import dev.cxo.filmpack.core.RawNegativeProviderCatalog
import dev.cxo.filmpack.core.RawRgbContext
import dev.cxo.filmpack.core.RawRgbGridBaker
import dev.cxo.filmpack.core.RawRgbFilmRenderer
import dev.cxo.filmpack.core.RawSensorToWorking
import java.util.LinkedHashMap
import java.util.concurrent.CancellationException
import kotlin.math.max
import kotlin.math.sqrt

/** Camera-linear RAW path with independent source-camera calibration and
 * provider parameters constructed at the actual white-balance temperature.
 */
internal class RawRenderPipeline(context: Context, private val suppliedOutput: OutputColorTransform? = null,
                                 private val nativeSensor: Boolean = false,
                                 private val accelerator: PreviewDevelopment? = null) {
    private val context = context.applicationContext
    private val packedOutput by lazy { suppliedOutput ?: OutputColorTransform.read(this.context) }
    private val cameraProfiles = RawCameraProfiles(this.context)
    private val runtimeBakes = object : LinkedHashMap<String, RawNegativeProviderCatalog.Bake>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RawNegativeProviderCatalog.Bake>?): Boolean = size > 3
    }
    private val rgbContexts = object : LinkedHashMap<String, RawRgbContext>(3, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RawRgbContext>?): Boolean = size > 2
    }
    // A renderer owns a copy of its 65³ grid. Keep it across row batches rather
    // than rebuilding/copying several megabytes for every export chunk.
    private val rgbRenderers = object : LinkedHashMap<String, RawRgbFilmRenderer>(3, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RawRgbFilmRenderer>?): Boolean = size > 2
    }
    private val negativeProviders by lazy {
        context.assets.open("raw-negative-providers/catalog.cxornp").use(RawNegativeProviderCatalog::read)
    }
    private val fixedProviders by lazy {
        context.assets.open("raw-static-providers/catalog.cxornp").use(RawNegativeProviderCatalog::read)
    }
    private val specialProviders by lazy {
        context.assets.open("raw-special-providers/catalog.cxornp").use(RawNegativeProviderCatalog::read)
    }
    private val cameraBwProviders by lazy { RawCameraBwCatalog(context) }
    // Statistics belong to the decoded photo and development, not the WB/grid
    // cache. Interactive and precise samples/intents occupy different domains;
    // final preview/export always resolve the original full-source mean.
    private var intentSourceId: String? = null
    private var intentSample: RawColorIntentEstimator.SampledImage? = null
    private var sceneRenderingIntent: Float? = null
    private val sceneIntents = HashMap<String, Float>()
    private var dngSampleId: String? = null
    private var dngSample: RawColorIntentEstimator.SampledImage? = null
    private var interactiveSourceId: String? = null
    private var interactiveSource: RawInteractiveSceneSample? = null


    // Worker-owned. Sample the unchanged sensor grid once, before development.
    // 640² RGB16 costs at most 2.35 MiB. Never use this grid for export or lens rows.
    private class PreviewGrid(val id: String, val width: Int, val height: Int, val data: ShortArray)
    private var previewGrid: PreviewGrid? = null

    internal class PreviewRows(private val data: ShortArray, private val width: Int, val developed: Boolean) {
        operator fun invoke(y: Int, dst: ShortArray) {
            val offset = y * width * 3
            data.copyInto(dst, 0, offset, offset + width * 3)
        }
    }

    internal fun interactiveRows(raw: RawCameraLinear16Photo, width: Int, height: Int,
                                 cancelled: () -> Boolean, settings: PostProcessSettings): PreviewRows? {
        if (max(width, height) > 640) return null
        val grid = previewGrid?.takeIf { it.id == raw.decodeId && it.width == width && it.height == height }
            ?: run {
                val data = ShortArray(width * height * 3)
                val offsets = IntArray(width) { (it.toLong() * raw.width / width).toInt() * 3 }
                val row = ShortArray(raw.width * 3)
                for (y in 0 until height) {
                    checkCancelled(cancelled)
                    raw.readRows((y.toLong() * raw.height / height).toInt(), 1, row)
                    var to = y * width * 3
                    for (from in offsets) {
                        data[to++] = row[from]
                        data[to++] = row[from + 1]
                        data[to++] = row[from + 2]
                    }
                }
                PreviewGrid(raw.decodeId, width, height, data).also { previewGrid = it }
            }
        val scale = RawCameraNormalization.scale(raw.maximumAfterProcess, raw.rawBps) * raw.cameraLinearScale
        val adjusted = accelerator?.develop(grid.data, settings, scale, cancelled)
        return PreviewRows(adjusted ?: grid.data, width, adjusted != null)
    }

    // As with export, the plan is frozen on the caller. Workers see no file,
    // mutable cache, GL context or grain state, only disjoint scan lines.
    private fun parallelFilm(grid: PreviewRows, width: Int, height: Int, cancelled: () -> Boolean,
                             apply: (ShortArray, ShortArray, ShortArray, ShortArray) -> Unit): ShortArray {
        val stride = width * 3
        val result = ShortArray(stride * height)
        val jobs = (0 until 4).map { part ->
            java.util.concurrent.Callable {
                val input = ShortArray(stride)
                val normalized = ShortArray(stride)
                val working = ShortArray(stride)
                val encoded = ShortArray(stride)
                for (y in part * height / 4 until (part+1) * height / 4) {
                    checkCancelled(cancelled)
                    grid(y, input)
                    apply(input, normalized, working, encoded)
                    encoded.copyInto(result, y * stride)
                }
            }
        }
        try {
            for (task in previewWorkers.invokeAll(jobs)) task.get()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException()
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        }
        return result
    }

    fun supports(source: RawCameraLinear16Photo, film: FilmChoice?): Boolean {
        val camera = cameraProfiles.forModel(source.model, source.make) ?: return false
        return film == null || providerFor(film) != null || cameraBwProviders.supports(camera.id, film.id)
    }

    fun requireSupported(source: RawCameraLinear16Photo, film: FilmChoice?) {
        if (cameraProfiles.forModel(source.model, source.make) == null) {
            throw java.io.IOException("暂不支持这台相机的 RAW：${source.make} ${source.model}（缺少机身标定）")
        }
        if (film != null && !supports(source, film)) {
            throw java.io.IOException("该相机暂不支持「${film.name}」的 RAW 效果，请更换胶片")
        }
    }

    private fun providerFor(film: FilmChoice): RawNegativeProviderCatalog.Film? =
        negativeProviders.film(film.id) ?: fixedProviders.film(film.id) ?: specialProviders.film(film.id)

    /** Linear DNG enters after AdobeColorPart1, with its own source-space
     * matrices. It shares the recovered RAW film providers, never the RGB entry. */
    @Synchronized
    fun prepareDngRows(source: RawSrgb16Photo, film: FilmChoice?, intensity: Int,
                       sensorMatrix: FloatArray, extraMatrix: FloatArray,
                       original: (ShortArray, ShortArray) -> Unit,
                       cancelled: () -> Boolean,
                       development: PostProcessSettings = PostProcessSettings(),
                       interactive: Boolean = false): (ShortArray, FloatArray, Int, Int) -> Unit {
        // Product endpoint: zero removes the entire film route, including its
        // sensor/highlight policy and runtime BW. Recovered core semantics stay intact.
        if (intensity == 0 && film != null) return prepareDngRows(source, null, 100,
            sensorMatrix, extraMatrix, original, cancelled, development, interactive)
        require(source.colorDomain == "prophoto_linear_q15")
        require(intensity in 0..200)
        checkCancelled(cancelled)
        val prepareStarted = SystemClock.elapsedRealtime()
        val adjustment = PostProcessTransform.cached(development)
        val provider = film?.let { providerFor(it)
            ?: throw java.io.IOException("该胶片尚未支持 ProRAW：${it.name}") }
        val temperature = source.metadata.getDouble("dngTemperature").toFloat()
        val key = "DNG:${film?.id}@${temperature.toRawBits()}:${extraMatrix.contentHashCode()}"
        val rgb = if (film != null && film.id in RGB_IDS) {
            synchronized(this) { rgbContexts.getOrPut(key) {
                requireNotNull(provider).rgbContext(temperature, 0f, extraMatrix, ::readCurve)
            } }.let { rgbRendererFor(key to it) }
        } else null
        val bake = if (provider != null && rgb == null) synchronized(this) {
            runtimeBakes.getOrPut(key) { provider.bake(temperature, 0f, extraMatrix, ::readCurve) }
        } else null
        val runtimeBw = provider?.runtimeBw ?: false
        val needsColor = provider?.requiresAdditionalColorStage == true && intensity > 0
        val intents = if (film != null && (!runtimeBw || needsColor)) {
            val decodeId = source.metadata.getString("decodeId")
            val id = "$decodeId:$interactive:$development"
            if (dngSampleId != id) { dngSampleId = id; dngSample = null }
            val sample = dngSample ?: run {
                val sampleStarted = SystemClock.elapsedRealtime()
                val sampled = if (interactive) interactiveSourceFor(decodeId, source.width, source.height,
                    { y, row -> source.readRows(y, 1, row) }, cancelled).develop({ input, output ->
                    input.copyInto(output)
                    adjustment.applyLinearQ15InPlace(output)
                }, cancelled) else NativeScene.sample(source.width, source.height, adjustment,
                    null, source::duplicateForStatistics, cancelled)
                    ?: RawColorIntentEstimator.meanDownsampleQ15(source.width, source.height,
                    { y, target ->
                        source.readRows(y, 1, target)
                        adjustment.applyLinearQ15InPlace(target)
                    }, cancelled)
                sampled.also {
                    dngSample = it
                    Log.i("CXOPerf", "RAW_SCENE_SAMPLE domain=ProRAW interactive=$interactive source=${source.width}x${source.height} elapsedMs=${SystemClock.elapsedRealtime() - sampleStarted}")
                }
            }
            RawColorIntentEstimator.estimateIntentsSampledQ15(sample.pixels, sensorMatrix, -.84f,
                if (needsColor) provider.scaleFilterMatrix(intensity) else null,
                estimateRenderingIntent = !runtimeBw, isCancelled = cancelled)
        } else null
        val sensor = if (film != null) RawSensorToWorking(sensorMatrix, 0f,
            if (!runtimeBw) intents?.rendering?.let(RawColorIntentEstimator::throughNativePercent) ?: 0f else 0f) else null
        val renderer = bake?.renderer(if (needsColor) provider.colorStage(
            RawColorIntentEstimator.throughNativePercent(requireNotNull(intents?.scalesAndFilter)), intensity) else null)
        Log.i("CXOPerf", "RAW_PREPARE domain=ProRAW interactive=$interactive film=${film?.token ?: "Original"} elapsedMs=${SystemClock.elapsedRealtime() - prepareStarted}")
        val sensorPass = sensor?.let { SensorPass(it, nativeSensor) }
        val scratch = ThreadLocal<Array<ShortArray>>()
        return { input, output, _, _ ->
            checkCancelled(cancelled)
            val buffers = scratch.get()?.takeIf { it[0].size == input.size }
                ?: arrayOf(ShortArray(input.size), ShortArray(input.size)).also(scratch::set)
            input.copyInto(buffers[0])
            adjustment.applyLinearQ15InPlace(buffers[0])
            if (sensorPass == null) original(buffers[0], buffers[1]) else {
                sensorPass.render(buffers[0], buffers[0])
                if (rgb != null) rgb.renderQ15(buffers[0], buffers[1], intensity)
                else requireNotNull(renderer).renderQ15(buffers[0], buffers[1], intensity)
            }
            for (i in output.indices) output[i] = buffers[1][i].toInt().coerceIn(0, 32767) / 32767f
            checkCancelled(cancelled)
        }
    }

    fun renderPreview(source: RawCameraLinear16Photo, film: FilmChoice?, maxEdge: Int,
                      maxPixels: Long, cancelled: () -> Boolean, intensity: Int = 100,
                      targetDisplaySize: Pair<Int, Int>? = null,
                      development: PostProcessSettings = PostProcessSettings(),
                      interactive: Boolean = false,
                      beforeOutputCmm: ((FloatArray, Int, Int) -> Unit)? = null): Bitmap {
        require(intensity in 0..200) { "强度必须在 0 到 200 之间" }
        require(supports(source, if (intensity == 0) null else film)) { "当前 RAW 机身或胶片尚未进入受控核心路径" }
        val scale = minOf(1.0, maxEdge.toDouble() / max(source.width, source.height),
            sqrt(maxPixels.toDouble() / (source.width.toLong() * source.height)))
        val target = targetDisplaySize?.let { (width, height) ->
            require(width > 0 && height > 0 && max(width, height) <= maxEdge && width.toLong() * height <= maxPixels)
            if (source.orientation >= 5) height to width else width to height
        }
        val outWidth = target?.first ?: max(1, (source.width * scale).toInt())
        val outHeight = target?.second ?: max(1, (source.height * scale).toInt())
        require(outWidth <= source.width && outHeight <= source.height)
        checkCancelled(cancelled)
        val prepareStarted = SystemClock.elapsedRealtime()
        val grid = if (interactive) interactiveRows(source, outWidth, outHeight, cancelled, development) else null
        val transform = transform(source, film, intensity, cancelled, development, interactive, grid?.developed == true)
        val frameStarted = SystemClock.elapsedRealtime()
        val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        try {
            val parallel = if (grid != null && outWidth*outHeight >= 65536)
                parallelFilm(grid,outWidth,outHeight,cancelled,transform) else null
            val sourceRow = ShortArray(source.width * 3)
            val sampled = ShortArray(outWidth * 3)
            val normalized = ShortArray(sampled.size)
            val working = ShortArray(sampled.size)
            val encoded = ShortArray(sampled.size)
            val cmm = FloatArray(sampled.size)
            val sourceOffsets = IntArray(outWidth) { dx ->
                (dx.toLong() * source.width / outWidth).toInt().coerceIn(0, source.width - 1) * 3
            }
            val bandRows = minOf(32, OutputColorTransform.MAX_PIXELS / outWidth).coerceAtLeast(1)
            val band = FloatArray(outWidth * bandRows * 3)
            val argb = IntArray(outWidth * bandRows)
            for (top in 0 until outHeight step bandRows) {
                val rows = minOf(bandRows, outHeight - top)
                for (dy in top until top + rows) {
                    checkCancelled(cancelled)
                    if (parallel != null) {
                        parallel.copyInto(encoded, 0, dy*encoded.size, (dy+1)*encoded.size)
                    } else {
                        if (grid != null) grid(dy, sampled) else {
                            val sourceY = (dy.toLong() * source.height / outHeight).toInt().coerceIn(0, source.height - 1)
                            source.readRows(sourceY, 1, sourceRow)
                            // Select the same nearest source samples before the pointwise film chain.
                            for (dx in 0 until outWidth) {
                                val from = sourceOffsets[dx]
                                val to = dx * 3
                                sampled[to] = sourceRow[from]
                                sampled[to + 1] = sourceRow[from + 1]
                                sampled[to + 2] = sourceRow[from + 2]
                            }
                        }
                        transform(sampled, normalized, working, encoded)
                    }
                    for (i in encoded.indices) cmm[i] = encoded[i].toInt() / 32767f
                    beforeOutputCmm?.invoke(cmm, outWidth, dy)
                    cmm.copyInto(band, (dy - top) * outWidth * 3)
                }
                packedOutput.pack(band, argb, outWidth * rows, cancelled)
                bitmap.setPixels(argb, 0, outWidth, 0, top, outWidth, rows)
            }
            checkCancelled(cancelled)
            val result = applyOrientation(bitmap, source.orientation)
            Log.i("CXOPerf", "RAW_PREVIEW domain=camera interactive=$interactive film=${film?.token ?: "Original"} output=${result.width}x${result.height} prepareMs=${frameStarted - prepareStarted} frameMs=${SystemClock.elapsedRealtime() - frameStarted}")
            return result
        } catch (failure: Throwable) {
            bitmap.recycle(); throw failure
        }
    }

    private fun applyOrientation(source: Bitmap, orientation: Int): Bitmap {
        if (orientation == 1) return source
        val matrix = Matrix()
        when (orientation) {
            2 -> matrix.setScale(-1f, 1f)
            3 -> matrix.setRotate(180f)
            4 -> matrix.setScale(1f, -1f)
            5 -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            6 -> matrix.setRotate(90f)
            7 -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            8 -> matrix.setRotate(-90f)
            else -> return source
        }
        val result = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, false)
        if (result !== source) source.recycle()
        return result
    }

    fun renderRows(source: RawCameraLinear16Photo, film: FilmChoice?, input: ShortArray,
                   normalized: ShortArray, working: ShortArray, encoded: ShortArray,
                   intensity: Int = 100, development: PostProcessSettings = PostProcessSettings(), cancelled: () -> Boolean) {
        prepareRows(source, film, intensity, development, cancelled)(input, normalized, working, encoded)
    }

    /** Prepare once per export, then reuse immutable parameters across its row batches.
     * Scene intent is resolved on the owner thread before the returned plan is used. */
    fun prepareRows(source: RawCameraLinear16Photo, film: FilmChoice?, intensity: Int = 100,
                    development: PostProcessSettings = PostProcessSettings(), cancelled: () -> Boolean): (ShortArray, ShortArray, ShortArray, ShortArray) -> Unit =
        prepareRows(source, film, intensity, development, cancelled, interactive = false)

    internal fun prepareRows(source: RawCameraLinear16Photo, film: FilmChoice?, intensity: Int,
                             development: PostProcessSettings, cancelled: () -> Boolean,
                             interactive: Boolean, developed: Boolean = false): (ShortArray, ShortArray, ShortArray, ShortArray) -> Unit {
        require(intensity in 0..200) { "强度必须在 0 到 200 之间" }
        require(supports(source, if (intensity == 0) null else film)) { "当前 RAW 机身或胶片尚未进入受控核心路径" }
        checkCancelled(cancelled)
        val apply = transform(source, film, intensity, cancelled, development, interactive, developed)
        return { input, normalized, working, encoded ->
            checkCancelled(cancelled)
            apply(input, normalized, working, encoded)
            checkCancelled(cancelled)
        }
    }

    /** Precise previews share export statistics. Interactive callers explicitly
     * opt into a separate approximate sample; no captured photo constants. */
    @Synchronized
    internal fun colorIntent(source: RawCameraLinear16Photo, film: FilmChoice, intensity: Int = 100, development: PostProcessSettings = PostProcessSettings(), interactive: Boolean = false, cancelled: () -> Boolean): Float {
        checkCancelled(cancelled)
        val camera = requireNotNull(cameraProfiles.forModel(source.model, source.make))
        val provider = requireNotNull(providerFor(film))
        require(intensity in 0..200)
        if (!provider.requiresAdditionalColorStage || intensity == 0) return 0f
        val key = "${film.id}:${minOf(intensity, 100)}"
        selectIntentSource(source, development, interactive)
        sceneIntents[key]?.let { return it }
        val sampled = sampleFor(source, cancelled, development, interactive)
        val temperature = camera.whiteBalance.estimate(source.camMul).temperatureKelvin
        val intents = RawColorIntentEstimator.estimateIntentsSampledQ15(
            sampled.pixels, camera.fidelity.sensorToWorking(temperature), camera.exposureBiasEv - .84f,
            provider.scaleFilterMatrix(intensity), estimateRenderingIntent = sceneRenderingIntent == null,
            isCancelled = cancelled,
        )
        intents.rendering?.let { sceneRenderingIntent = RawColorIntentEstimator.throughNativePercent(it) }
        return RawColorIntentEstimator.throughNativePercent(requireNotNull(intents.scalesAndFilter))
            .also { sceneIntents[key] = it }
    }

    /** Scene statistic before the rendering consumer's BW/Original gate. */
    @Synchronized
    internal fun renderingIntent(source: RawCameraLinear16Photo, development: PostProcessSettings = PostProcessSettings(), interactive: Boolean = false, cancelled: () -> Boolean): Float {
        checkCancelled(cancelled)
        selectIntentSource(source, development, interactive)
        sceneRenderingIntent?.let { return it }
        val camera = requireNotNull(cameraProfiles.forModel(source.model, source.make))
        val temperature = camera.whiteBalance.estimate(source.camMul).temperatureKelvin
        val intents = RawColorIntentEstimator.estimateIntentsSampledQ15(
            sampleFor(source, cancelled, development, interactive).pixels, camera.fidelity.sensorToWorking(temperature),
            camera.exposureBiasEv - .84f, isCancelled = cancelled,
        )
        return RawColorIntentEstimator.throughNativePercent(requireNotNull(intents.rendering))
            .also { sceneRenderingIntent = it }
    }

    private fun selectIntentSource(source: RawCameraLinear16Photo, development: PostProcessSettings, interactive: Boolean) {
        val id = "${source.decodeId}:$interactive:$development"
        if (intentSourceId != id) {
            intentSourceId = id
            intentSample = null
            sceneRenderingIntent = null
            sceneIntents.clear()
        }
    }

    @Synchronized
    private fun sampleFor(source: RawCameraLinear16Photo, cancelled: () -> Boolean, development: PostProcessSettings, interactive: Boolean): RawColorIntentEstimator.SampledImage {
        checkCancelled(cancelled)
        selectIntentSource(source, development, interactive)
        return intentSample ?: run {
            val sampleStarted = SystemClock.elapsedRealtime()
            val rawRow = ShortArray(source.width * 3)
            val adjustment = PostProcessTransform.cached(development)
            val scale = RawCameraNormalization.scale(source.maximumAfterProcess, source.rawBps) * source.cameraLinearScale
            val sampled = if (interactive) interactiveSourceFor(source.decodeId, source.width, source.height,
                { y, row -> source.readRows(y, 1, row) }, cancelled).develop({ input, output ->
                accelerator?.develop(input, development, scale, cancelled)?.copyInto(output)
                    ?: adjustment.applyScaledLinearRgb16ToQ15(input, output, scale)
            }, cancelled) else NativeScene.sample(source.width, source.height, adjustment,
                    scale, source::duplicateForStatistics, cancelled)
                    ?: RawColorIntentEstimator.meanDownsampleQ15(source.width, source.height, { y, normalized ->
                source.readRows(y, 1, rawRow)
                adjustment.applyScaledLinearRgb16ToQ15(rawRow, normalized, scale)
            }, cancelled)
            sampled.also {
                intentSample = it
                Log.i("CXOPerf", "RAW_SCENE_SAMPLE domain=camera interactive=$interactive source=${source.width}x${source.height} elapsedMs=${SystemClock.elapsedRealtime() - sampleStarted}")
            }
        }
    }

    @Synchronized
    private fun interactiveSourceFor(decodeId: String, width: Int, height: Int,
                                     readRow: (Int, ShortArray) -> Unit,
                                     cancelled: () -> Boolean): RawInteractiveSceneSample {
        checkCancelled(cancelled)
        if (interactiveSourceId == decodeId) return requireNotNull(interactiveSource)
        val sampled = RawInteractiveSceneSample.capture(width, height, readRow, cancelled)
        interactiveSourceId = decodeId
        interactiveSource = sampled
        return sampled
    }

    private fun transform(source: RawCameraLinear16Photo, film: FilmChoice?, intensity: Int, cancelled: () -> Boolean, development: PostProcessSettings, interactive: Boolean = false, developed: Boolean = false): (ShortArray, ShortArray, ShortArray, ShortArray) -> Unit {
        if (intensity == 0 && film != null) return transform(source, null, 100, cancelled, development, interactive, developed)
        val camera = requireNotNull(cameraProfiles.forModel(source.model, source.make))
        val temperature = camera.whiteBalance.estimate(source.camMul).temperatureKelvin
        val adjustment = PostProcessTransform.cached(development)
        val matrix = camera.fidelity.sensorToWorking(temperature)
        val rgbContext = film?.takeIf { it.id in RGB_IDS }?.let { rgbContextFor(camera, temperature, it) }
        val bake = film?.takeIf { rgbContext == null }?.let { bakeFor(camera, temperature, it) }
        val runtimeBw = rgbContext?.second?.runtimeBw ?: bake?.runtimeBw ?: false
        val sensor = RawSensorToWorking(
            matrix,
            exposureEv = camera.exposureBiasEv,
            // Original does not consume rendering intent; BW disables it at
            // the rendering consumer even when the estimator has a result.
            highlightControl = if (film != null && !runtimeBw) renderingIntent(source, development, interactive, cancelled) else 0f,
        )
        val rgbRenderer = rgbContext?.let { rgbRendererFor(it) }
        val renderer = bake?.let { prepared ->
            val selected = requireNotNull(film)
            val stage = providerFor(selected)?.let { provider ->
                if (provider.requiresAdditionalColorStage && intensity > 0) provider.colorStage(colorIntent(source, selected, intensity, development, interactive, cancelled), intensity) else null
            }
            prepared.renderer(stage)
        }
        val sensorPass = SensorPass(sensor, nativeSensor)
        return { input, normalized, working, encoded ->
            if (developed) input.copyInto(normalized) else adjustment.applyScaledLinearRgb16ToQ15(input, normalized,
                RawCameraNormalization.scale(source.maximumAfterProcess, source.rawBps) * source.cameraLinearScale)
            sensorPass.render(normalized, working)
            when {
                rgbRenderer != null -> rgbRenderer.renderQ15(working, encoded, intensity)
                renderer != null -> renderer.renderQ15(working, encoded, intensity)
                else -> RawOriginalTone.renderQ15(working, encoded)
            }
            for (i in encoded.indices) encoded[i] = encoded[i].coerceAtLeast(0).coerceAtMost(32767)
        }
    }


    private fun checkCancelled(cancelled: () -> Boolean) {
        if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException("RAW 操作已取消")
    }

    @Synchronized
    private fun bakeFor(camera: RawCameraProfiles.Camera, temperature: Float, film: FilmChoice): RawNegativeProviderCatalog.Bake {
        val key = "${camera.id}:${film.id}@${temperature.toRawBits()}:${camera.exposureBiasEv.toRawBits()}"
        runtimeBakes[key]?.let { return it }
        val extra = camera.fidelity.engineExtraMatrix()
        val bake = if (cameraBwProviders.supports(film.id)) {
            cameraBwProviders.bake(camera.id, temperature, camera.exposureBiasEv, extra, film.id)
        } else {
            requireNotNull(providerFor(film)).bake(temperature, camera.exposureBiasEv, extra, ::readCurve)
        }
        return bake.also { runtimeBakes[key] = it }
    }

    private fun readCurve(name: String): FloatArray =
        context.assets.open("raw-films/curves/$name").use(RawNegativeProviderCatalog::readQ15Curve)

    @Synchronized
    private fun rgbContextFor(camera: RawCameraProfiles.Camera, temperature: Float, film: FilmChoice): Pair<String, RawRgbContext> {
        val key = "${camera.id}:${film.id}@rgb:${temperature.toRawBits()}:${camera.exposureBiasEv.toRawBits()}"
        val parameters = rgbContexts.getOrPut(key) {
            requireNotNull(providerFor(film)).rgbContext(temperature, camera.exposureBiasEv,
                camera.fidelity.engineExtraMatrix(), ::readCurve)
        }
        return key to parameters
    }

    @Synchronized
    private fun rgbRendererFor(asset: Pair<String, RawRgbContext>): RawRgbFilmRenderer =
        rgbRenderers.getOrPut(asset.first) {
            RawRgbFilmRenderer(RawRgbGridBaker.bake(asset.second.bakeParameters()), asset.second.runtimeBw)
        }

    companion object {
        private val previewWorkers = java.util.concurrent.ThreadPoolExecutor(
            4, 4, 20, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue()
        ).apply { allowCoreThreadTimeOut(true) }
        private val RGB_IDS = setOf(
            "ColorModeArgentiqueKodakEIR", "ColorModeArgentiqueKodakHIE", "ColorModeCineTealAndPink",
        )
    }
}
