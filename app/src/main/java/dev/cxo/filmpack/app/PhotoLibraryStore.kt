package dev.cxo.filmpack.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Size
import android.system.Os
import dev.cxo.filmpack.app.post.EdgeDefectSettings
import dev.cxo.filmpack.app.post.EdgePosition
import dev.cxo.filmpack.app.post.PostEditingSettings
import dev.cxo.filmpack.core.NativeGrain8Geometry
import dev.cxo.filmpack.core.PostProcessSettings
import dev.cxo.filmpack.core.ToneCurvePreset
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Non-destructive per-photo edit recipe persisted in the app's local catalog. */
data class PhotoRecipe(
    val filmToken: String = "",
    val intensity: Int = 100,
    val grain: GrainSettings = GrainSettings(),
    val post: PostEditingSettings = PostEditingSettings(),
) {
    fun summary(filmName: String?): String {
        val parts = mutableListOf<String>()
        val name = filmName?.takeIf { it.isNotBlank() } ?: filmToken.ifBlank { "默认胶片" }
        parts += "$name · $intensity%"
        post.lens?.takeIf { it.enabled }?.let { parts += "虚化 ƒ/${it.aperture}" }
        if (grain.enabled) parts += "颗粒 ${grain.intensity}"
        if (!post.development.isIdentity) parts += "调色"
        if (post.edge.id.isNotEmpty() && post.edge.intensity > 0) parts += "边框"
        if (ExperimentalLab.isAvailable) {
            val exp = post.experimental
            if (exp.denoise.enabled) parts += "降噪"
            if (exp.perspective.isActive) parts += "构图"
            if (exp.portrait.isActive) parts += "人像"
            if (exp.superRes.enabled) parts += "超分"
        }
        return parts.joinToString(" · ")
    }
}

/** Selective mask for Lightroom-style Copy / Paste / Sync Settings. */
data class CopySettingsMask(
    val includeFilm: Boolean = true,
    val includeGrain: Boolean = true,
    val includePost: Boolean = true,
    val includeBokeh: Boolean = includePost,
    val includePortrait: Boolean = includePost,
    val includePerspective: Boolean = includePost,
    val includeDenoise: Boolean = includePost,
    val includeSuperRes: Boolean = includePost,
    val includeIndigoColorMode: Boolean = includePost,
    val includeSheetLayout: Boolean = includePost,
) {
    val anySelected: Boolean
        get() = includeFilm || includeGrain || includePost ||
            includeBokeh || includePortrait || includePerspective ||
            includeDenoise || includeSuperRes || includeIndigoColorMode || includeSheetLayout

    fun apply(source: PhotoRecipe, target: PhotoRecipe): PhotoRecipe = target.copy(
        filmToken = if (includeFilm) source.filmToken else target.filmToken,
        intensity = if (includeFilm) source.intensity else target.intensity,
        grain = if (includeGrain) source.grain else target.grain,
        post = target.post.copy(
            development = if (includePost) source.post.development else target.post.development,
            edge = if (includePost) source.post.edge else target.post.edge,
            lens = if (includeBokeh) source.post.lens else target.post.lens,
            experimental = target.post.experimental.copy(
                portrait = if (includePortrait) source.post.experimental.portrait else target.post.experimental.portrait,
                perspective = if (includePerspective) source.post.experimental.perspective else target.post.experimental.perspective,
                denoise = if (includeDenoise) source.post.experimental.denoise else target.post.experimental.denoise,
                superRes = if (includeSuperRes) source.post.experimental.superRes else target.post.experimental.superRes,
                watermark = if (includePost) source.post.experimental.watermark else target.post.experimental.watermark,
                contactSheet = if (includeSheetLayout) source.post.experimental.contactSheet else target.post.experimental.contactSheet,
                indigoColorMode = if (includeIndigoColorMode) source.post.experimental.indigoColorMode else target.post.experimental.indigoColorMode,
                sheetCrop = if (includeSheetLayout) source.post.experimental.sheetCrop else target.post.experimental.sheetCrop,
                sheetCropFraming = if (includeSheetLayout) source.post.experimental.sheetCropFraming else target.post.experimental.sheetCropFraming,
                sheetVertical = if (includeSheetLayout) source.post.experimental.sheetVertical else target.post.experimental.sheetVertical,
            ),
        ),
    )
}

/** One entry in the persistent Lightroom-style photo library. */
data class LibraryPhoto(
    val id: String,
    val uriString: String,
    val displayName: String,
    val isRaw: Boolean,
    val addedAt: Long,
    val edited: Boolean = false,
    val recipe: PhotoRecipe = PhotoRecipe(),
) {
    val uri: Uri get() = Uri.parse(uriString)
}

/** Private URI/recipe catalog. Originals are never copied or modified. */
internal class PhotoLibraryStore(
    context: Context,
    private val directory: File = context.applicationContext.filesDir,
) {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val catalogFile = File(directory, "photo-library-v1.json")
    private val lastGoodFile = File(directory, "photo-library-v1.json.last-good")
    private val thumbsDir = File(directory, "library-thumbs").apply { mkdirs() }
    private var loaded = false
    private var blockedFailure: IOException? = null
    private var damagedCatalogArchived = false
    private var loadWarning: String? = null

    /** A recovered catalog is usable, but the user must be told which data was restored. */
    @Synchronized
    fun takeLoadWarning(): String? = loadWarning.also { loadWarning = null }

    @Synchronized
    @Throws(IOException::class)
    fun load(): List<LibraryPhoto> {
        loadWarning = null
        loaded = true
        blockedFailure = null
        damagedCatalogArchived = false
        try {
            if (!catalogFile.exists()) {
                if (!lastGoodFile.exists()) return emptyList()
                val bytes = lastGoodFile.readBytes()
                val photos = decodeCatalog(bytes)
                atomicWrite(catalogFile, bytes)
                loadWarning = "图库索引缺失，已从上次保存的备份恢复。"
                return photos
            }
            val bytes = catalogFile.readBytes()
            try {
                return decodeCatalog(bytes)
            } catch (unsupported: UnsupportedCatalogException) {
                // Never reinterpret a newer schema as an empty library and overwrite it.
                throw unsupported
            } catch (invalid: Exception) {
                val archived = archiveDamagedCatalog(bytes)
                damagedCatalogArchived = true
                val backup = runCatching { lastGoodFile.readBytes().let { it to decodeCatalog(it) } }.getOrNull()
                if (backup != null) {
                    atomicWrite(catalogFile, backup.first)
                    loadWarning = "图库索引损坏，已恢复上次保存的备份；损坏文件已保留为 ${archived.name}。最近一次修改可能需要重新调整。"
                    return backup.second
                }
                throw IOException("图库索引损坏且没有可用备份，损坏文件已保留为 ${archived.name}。", invalid)
            }
        } catch (failure: Exception) {
            val error = if (failure is IOException) failure else IOException("无法读取图库索引", failure)
            blockedFailure = error
            throw error
        }
    }

    @Synchronized
    fun canResetAfterLoadFailure(): Boolean = blockedFailure != null && damagedCatalogArchived

    /** Explicit recovery action after the UI has explained that the old index cannot be read.
     * The damaged bytes must already have been durably archived before starting an empty catalog. */
    @Synchronized
    @Throws(IOException::class)
    fun resetAfterLoadFailure() {
        check(blockedFailure != null && damagedCatalogArchived) { "当前图库不能重建，请先重试读取" }
        atomicWrite(catalogFile, encodeCatalog(emptyList()))
        blockedFailure = null
        damagedCatalogArchived = false
        loadWarning = null
        loaded = true
    }

    @Synchronized
    @Throws(IOException::class)
    fun save(photos: List<LibraryPhoto>) {
        if (!loaded) load()
        blockedFailure?.let { throw IOException("图库尚未恢复，未覆盖现有索引", it) }
        try {
            val bytes = encodeCatalog(photos)
            // Keep the last committed, valid catalog independently of the in-progress write.
            if (catalogFile.exists()) {
                val old = catalogFile.readBytes()
                try {
                    decodeCatalog(old)
                } catch (unsupported: UnsupportedCatalogException) {
                    blockedFailure = unsupported
                    throw unsupported
                } catch (invalid: Exception) {
                    val archived = archiveDamagedCatalog(old)
                    damagedCatalogArchived = true
                    val error = IOException("图库索引已损坏，未覆盖；原文件已保留为 ${archived.name}。请重新读取图库。", invalid)
                    blockedFailure = error
                    throw error
                }
                atomicWrite(lastGoodFile, old)
            }
            atomicWrite(catalogFile, bytes)
        } catch (failure: Exception) {
            throw if (failure is IOException) failure else IOException("无法保存图库，请检查可用存储空间后重试", failure)
        }
    }

    /** fsync the complete temporary file before an atomic same-directory rename.
     * A write/rename failure leaves the previous committed target intact and is reported. */
    private fun atomicWrite(target: File, bytes: ByteArray) {
        val temporary = File(target.parentFile, "${target.name}.tmp")
        var stream: FileOutputStream? = null
        try {
            stream = FileOutputStream(temporary)
            stream.write(bytes)
            stream.fd.sync()
            stream.close()
            stream = null
            Os.rename(temporary.absolutePath, target.absolutePath)
        } catch (failure: Exception) {
            throw IOException("无法写入图库文件 ${target.name}", failure)
        } finally {
            runCatching { stream?.close() }
            // A crash may leave a tmp file; it is never loaded as a committed catalog.
            if (temporary.isFile) temporary.delete()
        }
    }

    private fun archiveDamagedCatalog(bytes: ByteArray): File {
        val archive = File(directory, "photo-library-v1.corrupt-${System.currentTimeMillis()}-${UUID.randomUUID()}.json")
        atomicWrite(archive, bytes)
        return archive
    }

    private fun encodeCatalog(photos: List<LibraryPhoto>): ByteArray {
        require(photos.map { it.id }.distinct().size == photos.size) { "图库照片ID重复" }
        val array = JSONArray()
        for (photo in photos) {
            require(photo.id.isNotBlank() && photo.uriString.isNotBlank()) { "图库照片缺少ID或URI" }
            array.put(JSONObject().apply {
                put("id", photo.id)
                put("uri", photo.uriString)
                put("displayName", photo.displayName)
                put("isRaw", photo.isRaw)
                put("addedAt", photo.addedAt)
                put("edited", photo.edited)
                put("recipe", encodeRecipe(photo.recipe))
            })
        }
        return JSONObject().apply {
            put("version", 1)
            put("photos", array)
        }.toString().toByteArray(Charsets.UTF_8)
    }

    private fun decodeCatalog(bytes: ByteArray): List<LibraryPhoto> {
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        val version = root.getInt("version")
        if (version != 1) throw UnsupportedCatalogException("不支持图库格式版本 $version，未改写原索引。请使用兼容版本打开。")
        val items = root.getJSONArray("photos")
        val ids = mutableSetOf<String>()
        return List(items.length()) { i ->
            val obj = items.getJSONObject(i)
            val id = obj.getString("id").also { require(it.isNotBlank() && ids.add(it)) }
            val uri = obj.getString("uri").also { require(it.isNotBlank()) }
            val name = obj.optString("displayName").ifBlank { "照片" }
            LibraryPhoto(id, uri, name, obj.optBoolean("isRaw", isRawName(name)),
                obj.optLong("addedAt", 0L), obj.optBoolean("edited", false),
                decodeRecipe(obj.optJSONObject("recipe")))
        }
    }

    private class UnsupportedCatalogException(message: String) : IOException(message)

    fun createEntry(uri: Uri, defaultRecipe: PhotoRecipe): LibraryPhoto {
        val name = queryDisplayName(uri)
        return LibraryPhoto(
            id = UUID.randomUUID().toString(),
            uriString = uri.toString(),
            displayName = name,
            isRaw = isRawName(name),
            addedAt = System.currentTimeMillis(),
            edited = false,
            recipe = defaultRecipe,
        )
    }

    fun thumbnailFile(id: String): File = File(thumbsDir, "$id.jpg")

    fun loadCachedThumbnail(id: String): Bitmap? {
        val file = thumbnailFile(id)
        if (!file.isFile) return null
        return runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
    }

    fun deleteThumbnail(id: String) {
        runCatching { thumbnailFile(id).delete() }
    }

    /** Fast original thumbnail extraction: OS thumbnail first (instant for gallery & RAW embedded JPEG),
     * falling back to bounded decode. Cached to disk for instant library startup. */
    fun loadOrBuildThumbnail(photo: LibraryPhoto, cancelled: () -> Boolean = { false }): Bitmap? {
        if (cancelled()) return null
        loadCachedThumbnail(photo.id)?.let { return it }
        val uri = photo.uri
        val bitmap = decodeFastThumbnail(uri, photo.isRaw, cancelled) ?: return null
        if (cancelled()) { bitmap.recycle(); return null }
        runCatching {
            val file = thumbnailFile(photo.id)
            val tmp = File(thumbsDir, "${photo.id}.tmp")
            tmp.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out) }
            if (!tmp.renameTo(file)) {
                file.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out) }
                tmp.delete()
            }
        }
        return bitmap
    }

    private fun decodeFastThumbnail(uri: Uri, isRaw: Boolean, cancelled: () -> Boolean): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29 && uri.scheme == "content") {
            val osThumb = runCatching { resolver.loadThumbnail(uri, Size(360, 360), null) }.getOrNull()
            if (osThumb != null) return downscaleIfNeeded(osThumb, 360)
        }
        if (!isRaw) {
            val decoded = runCatching {
                if (Build.VERSION.SDK_INT >= 28) {
                    val source = if (uri.scheme == "file") ImageDecoder.createSource(File(requireNotNull(uri.path)))
                    else ImageDecoder.createSource(resolver, uri)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val w = info.size.width
                        val h = info.size.height
                        val longest = maxOf(w, h)
                        if (longest > 360) {
                            val scale = 360f / longest
                            decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
                        }
                    }
                } else {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    openStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    val longest = maxOf(opts.outWidth, opts.outHeight)
                    var sample = 1
                    while (longest / sample > 720) sample *= 2
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    openStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
                }
            }.getOrNull()
            if (decoded != null) return downscaleIfNeeded(decoded, 360)
        }
        if (cancelled()) return null
        // A fallback thumbnail owns its decoder and cache; never invalidate the editor's RAW store.
        return runCatching {
            PhotoProcessor(appContext).use { engine -> engine.decodePreview(uri, maxEdge = 360, cancelled = cancelled) }
        }.getOrNull()
    }

    private fun openStream(uri: Uri) =
        if (uri.scheme == "file") File(requireNotNull(uri.path)).inputStream()
        else resolver.openInputStream(uri)

    private fun downscaleIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            maxOf(1, (bitmap.width * scale).toInt()),
            maxOf(1, (bitmap.height * scale).toInt()),
            true
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    fun queryDisplayName(uri: Uri): String = runCatching {
        if (uri.scheme == "file") File(requireNotNull(uri.path)).name
        else resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "照片"

    internal fun encodeRecipe(recipe: PhotoRecipe): JSONObject = JSONObject().apply {
        put("filmToken", recipe.filmToken)
        put("intensity", recipe.intensity)
        put("grain", JSONObject().apply {
            val g = recipe.grain
            put("enabled", g.enabled)
            put("identifier", g.identifier)
            put("intensity", g.intensity)
            put("format", g.format.name)
            put("manualSize", g.manualSize.toDouble())
            put("seed", g.seed)
        })
        put("post", JSONObject().apply {
            recipe.post.lens?.let { lens ->
                put("lens", ExperimentalRecipeCodec.encodeLens(lens))
            }
            if (ExperimentalLab.isAvailable && !recipe.post.experimental.isIdentity) {
                put("experimental", ExperimentalRecipeCodec.encodeExperimental(recipe.post.experimental))
            }
            val d = recipe.post.development
            put("ev", d.exposureEv.toDouble())
            put("brightness", d.brightness)
            put("contrast", d.contrast)
            put("temperature", d.temperature)
            put("tint", d.tint)
            put("hue", d.hue)
            put("saturation", d.saturation)
            put("vibrance", d.vibrance)
            put("highlights", d.highlights)
            put("shadows", d.shadows)
            put("whites", d.whites)
            put("blacks", d.blacks)
            put("curve", d.curve.name)
            val e = recipe.post.edge
            put("edgeId", e.id)
            put("edgeIntensity", e.intensity)
            put("edgePosition", e.position.name)
            put("edgeSeed", e.seed)
        })
    }

    private fun decodeRecipe(obj: JSONObject?): PhotoRecipe {
        if (obj == null) return PhotoRecipe()
        val gObj = obj.optJSONObject("grain")
        val grain = if (gObj != null) GrainSettings(
            enabled = gObj.optBoolean("enabled", false),
            identifier = gObj.optString("identifier", ""),
            intensity = gObj.optInt("intensity", 100).coerceIn(0, 200),
            format = NativeGrain8Geometry.Format.entries.firstOrNull { it.name == gObj.optString("format", "") }
                ?: NativeGrain8Geometry.Format.SMALL,
            manualSize = gObj.optDouble("manualSize", 1.0).toFloat().takeIf { it.isFinite() }?.coerceIn(0.5f, 5f) ?: 1f,
            seed = gObj.optLong("seed", 17L).coerceIn(0L, 0xFFFFFFFFL),
        ) else GrainSettings()

        val pObj = obj.optJSONObject("post")
        val post = if (pObj != null) {
            fun v(k: String) = pObj.optInt(k, 0).coerceIn(-100, 100)
            PostEditingSettings(
                lens = ExperimentalRecipeCodec.decodeLens(pObj.optJSONObject("lens")),
                experimental = if (ExperimentalLab.isAvailable) {
                    ExperimentalRecipeCodec.decodeExperimental(pObj.optJSONObject("experimental"))
                } else ExperimentalSettings(),
                development = PostProcessSettings(
                    exposureEv = pObj.optDouble("ev", 0.0).toFloat().takeIf { it.isFinite() }?.coerceIn(-3f, 3f) ?: 0f,
                    brightness = v("brightness"),
                    contrast = v("contrast"),
                    temperature = v("temperature"),
                    tint = v("tint"),
                    hue = pObj.optInt("hue", 0).coerceIn(-180, 180),
                    saturation = v("saturation"),
                    vibrance = v("vibrance"),
                    highlights = v("highlights"),
                    shadows = v("shadows"),
                    whites = v("whites"),
                    blacks = v("blacks"),
                    curve = ToneCurvePreset.entries.firstOrNull { it.name == pObj.optString("curve", "") }
                        ?: ToneCurvePreset.LINEAR,
                ),
                edge = EdgeDefectSettings(
                    id = pObj.optString("edgeId", ""),
                    intensity = pObj.optInt("edgeIntensity", 50).coerceIn(0, 100),
                    position = EdgePosition.entries.firstOrNull { it.name == pObj.optString("edgePosition", "") }
                        ?: EdgePosition.ALL,
                    seed = pObj.optLong("edgeSeed", 0L),
                ),
            )
        } else PostEditingSettings()

        return PhotoRecipe(
            filmToken = obj.optString("filmToken", ""),
            intensity = obj.optInt("intensity", 100).coerceIn(0, 200),
            grain = grain,
            post = post,
        )
    }

    companion object {
        private val RAW_EXTENSIONS = setOf(
            "dng", "rw2", "arw", "cr2", "cr3", "nef", "nrw", "orf", "raf", "pef", "srw", "raw", "iiq", "3fr"
        )
        fun isRawName(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase() in RAW_EXTENSIONS
    }
}
