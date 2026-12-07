package dev.cxo.filmpack.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import dev.cxo.filmpack.app.post.PostEditingSettings
import dev.cxo.filmpack.core.PostProcessSettings
import dev.cxo.filmpack.core.PostProcessTransform
import dev.cxo.filmpack.core.RawColorIntentEstimator
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs

/** Actual 16-bit camera/ProRAW inputs: interaction statistics may approximate,
 * but must never enter the precise preview or export preparation cache. */
@Suppress("DEPRECATION")
class RawInteractiveSceneTest : ForegroundEditorTest() {
    private val context get() = instrumentation.targetContext

    private fun fixture(name: String): File {
        activity // Keep instrumentation and decoding foreground on physical devices.
        val staged = File(context.cacheDir, "raw-fixtures/$name")
        if (staged.isFile && staged.length() > 1024) return staged
        return File(context.cacheDir, "interactive-$name").also { target ->
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "cat /data/local/tmp/$name")).use { input -> target.outputStream().use { input.copyTo(it) } }
            assertTrue("Stage actual $name in /data/local/tmp", target.length() > 1024)
        }
    }

    private fun difference(a: Bitmap, b: Bitmap): JSONObject {
        assertEquals(a.width, b.width); assertEquals(a.height, b.height)
        val left = IntArray(a.width * a.height)
        val right = IntArray(left.size)
        a.getPixels(left, 0, a.width, 0, 0, a.width, a.height)
        b.getPixels(right, 0, b.width, 0, 0, b.width, b.height)
        var total = 0L; var maximum = 0; var different = 0
        for (i in left.indices) {
            if (left[i] != right[i]) different++
            for (c in 0..2) {
                val shift = 16 - c * 8
                val delta = abs((left[i] ushr shift and 255) - (right[i] ushr shift and 255))
                total += delta; maximum = maxOf(maximum, delta)
            }
        }
        return JSONObject().put("differentPixels", different).put("maxRgb8", maximum)
            .put("meanRgb8", total.toDouble() / (left.size * 3))
    }

    private fun exercise(name: String) {
        val source = fixture(name)
        val uri = Uri.fromFile(source)
        try {
            PhotoProcessor(context).use { engine ->
                val input = engine.decodePreview(uri, maxEdge = 640)
                try {
                    for (token in listOf("KodakPortra400", "KodakEliteColor400")) {
                        val film = engine.films.single { it.token == token }
                        val first = PostEditingSettings(PostProcessSettings(brightness = 25))
                        val changed = PostEditingSettings(PostProcessSettings(exposureEv = -1.2f,
                            temperature = 25, brightness = 50, saturation = -15))
                        val preciseBefore = engine.render(input, film, {}, { false }, rawUri = uri, post = first)
                        try {
                            var tick = SystemClock.elapsedRealtime()
                            val interactiveFirst = engine.render(input, film, {}, { false }, rawUri = uri,
                                post = first, interactive = true)
                            val firstMs = SystemClock.elapsedRealtime() - tick
                            val delta = try { difference(preciseBefore, interactiveFirst) }
                                finally { interactiveFirst.recycle() }
                            tick = SystemClock.elapsedRealtime()
                            engine.render(input, film, {}, { false }, rawUri = uri, post = changed,
                                interactive = true).recycle()
                            val warmMs = SystemClock.elapsedRealtime() - tick
                            // Same settings after the interactive call must force precise
                            // statistics; a domainless sample key would poison this frame.
                            val preciseAfter = engine.render(input, film, {}, { false }, rawUri = uri, post = changed)
                            try {
                                PhotoProcessor(context).use { fresh ->
                                    val freshInput = fresh.decodePreview(uri, maxEdge = 640)
                                    try {
                                        val expected = fresh.render(freshInput, film, {}, { false }, rawUri = uri, post = changed)
                                        try { assertTrue("$name $token interaction polluted precise statistics", preciseAfter.sameAs(expected)) }
                                        finally { expected.recycle() }
                                    } finally { freshInput.recycle() }
                                }
                            } finally { preciseAfter.recycle() }
                            val returned = engine.render(input, film, {}, { false }, rawUri = uri, post = first)
                            try { assertTrue("$name $token precise pixels changed after interaction", returned.sameAs(preciseBefore)) }
                            finally { returned.recycle() }
                            val report = JSONObject().put("fixture", name).put("film", token)
                                .put("interactiveFirstMs", firstMs).put("interactiveChangedMs", warmMs)
                                .put("differenceFromPrecise", delta).put("finalExact", true)
                            android.util.Log.i("CXOPerf", "RAW_INTERACTIVE $report")
                            instrumentation.sendStatus(2, Bundle().apply { putString("cxoRawInteractive", report.toString()) })
                        } finally { preciseBefore.recycle() }
                    }
                } finally { input.recycle() }
            }
        } finally {
            if (source.name.startsWith("interactive-")) source.delete()
        }
    }

    fun testActualS9PreciseInteractivePreciseIsolation() = exercise("P1035087.RW2")
    fun testActualApplePreciseInteractivePreciseIsolation() = exercise("IMG_3046.DNG")

    fun testBoundedProxyRetainsUnsignedHeadroomAndCancellationDoesNotCommit() {
        val proxy = RawInteractiveSceneSample.capture(640, 640, { _, row ->
            row.fill(50000.toShort())
        }, { false })
        val transform = PostProcessTransform.cached(PostProcessSettings(exposureEv = -2f))
        val sample = proxy.develop({ source, destination ->
            transform.applyScaledLinearRgb16ToQ15(source, destination, 2.0 / 65535.0)
        }, { false })
        assertEquals(320, sample.width); assertEquals(320, sample.height)
        val expected = Math.rint(50000.0 * (2.0 / 65535.0 * 32767.0) * .25).toInt().toShort()
        assertTrue("Proxy clipped unsigned RAW carriers before lowering EV", sample.pixels.all { it == expected })
        try {
            proxy.develop({ _, _ -> fail("Cancelled sample must not develop") }, { true })
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        // Reusing the immutable raw sample after a cancelled value remains valid.
        val recovered = proxy.develop({ source, destination ->
            transform.applyScaledLinearRgb16ToQ15(source, destination, 2.0 / 65535.0)
        }, { false })
        assertTrue(sample.pixels.contentEquals(recovered.pixels))
    }

    fun testTwoByTwoWindowsDevelopBeforeMean() {
        fun read(y: Int, row: ShortArray) {
            for (x in 0 until 640) for (c in 0..2) {
                row[x * 3 + c] = when ((x + y + c) % 3) {
                    0 -> 60000
                    1 -> 17000
                    else -> 600
                }.toShort()
            }
        }
        val proxy = RawInteractiveSceneSample.capture(640, 640, ::read, { false })
        val transform = PostProcessTransform.cached(PostProcessSettings(exposureEv = -1.3f,
            brightness = 75, contrast = 50, temperature = 13))
        val scale = 2.0 / 65535.0
        val actual = proxy.develop({ source, destination ->
            transform.applyScaledLinearRgb16ToQ15(source, destination, scale)
        }, { false })
        val raw = ShortArray(640 * 3)
        val expected = RawColorIntentEstimator.meanDownsampleQ15(640, 640, { y, row ->
            read(y, raw)
            transform.applyScaledLinearRgb16ToQ15(raw, row, scale)
        })
        assertTrue("Exhaustive 2×2 strata must preserve develop-then-mean, including headroom",
            expected.pixels.contentEquals(actual.pixels))
    }
}
