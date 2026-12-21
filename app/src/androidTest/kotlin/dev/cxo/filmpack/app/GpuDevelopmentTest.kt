package dev.cxo.filmpack.app

import android.test.InstrumentationTestCase
import android.util.Log
import dev.cxo.filmpack.core.PostProcessSettings
import dev.cxo.filmpack.core.PostProcessTransform
import dev.cxo.filmpack.core.ToneCurvePreset
import kotlin.math.abs
import kotlin.random.Random

@Suppress("DEPRECATION")
class GpuDevelopmentTest : InstrumentationTestCase() {
    fun testDriverFailureFallsBackAndCancellationPropagates() {
        var attempts = 0
        val preview = PreviewDevelopment { attempts++; error("No GLES") }
        val pixels = ShortArray(65536*3)
        repeat(2) { assertNull(preview.develop(pixels,PostProcessSettings(contrast=1),null) { false }) }
        assertEquals(1,attempts)
        val cancelled = PreviewDevelopment { error("Cancelled before driver startup") }
        try {
            cancelled.develop(pixels,PostProcessSettings(contrast=1),null) { true }
            fail("Cancellation swallowed")
        } catch (_: java.util.concurrent.CancellationException) {}
    }

    fun testInteractiveRawComparison() {
        val context = instrumentation.targetContext
        val file = java.io.File.createTempFile("gpu-check",".RW2",context.cacheDir)
        try {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "cat /data/local/tmp/P1035087.RW2")).use { input -> file.outputStream().use { input.copyTo(it) } }
            if (file.length()<1024) return
            PhotoProcessor(context).use { engine ->
                val cpu = RawRenderPipeline(context,engine.packedOutput,true)
                val uri = android.net.Uri.fromFile(file)
                engine.decodePreview(uri).recycle()
                requireNotNull(engine.rawStore.openCameraIfRaw(uri)).use { raw ->
                    val film = engine.films.first()
                    val timings = Array(2) { mutableListOf<Long>() }
                    for (i in 0..8) {
                        val frames = arrayOfNulls<android.graphics.Bitmap>(2)
                        // Distinct settings on every turn, alternate order, avoid CPU LUT cache hits.
                        val settings=PostProcessSettings(brightness=i*6-20,contrast=10,saturation=12,shadows=10)
                        for (j in 0..1) {
                            val k = (i+j)%2
                            val pipeline = if (k==0) cpu else engine.rawPipeline
                            val start = System.nanoTime()
                            frames[k] = pipeline.renderPreview(raw,film,640,409600,{ false },
                                intensity=if(i==0) 0 else 100, development=settings, interactive=true)
                            timings[k].add((System.nanoTime()-start)/1000000)
                        }
                        val a = frames[0]!!
                        val b = frames[1]!!
                        val pixels = IntArray(a.width*a.height)
                        val other = IntArray(pixels.size)
                        a.getPixels(pixels,0,a.width,0,0,a.width,a.height)
                        b.getPixels(other,0,b.width,0,0,b.width,b.height)
                        a.recycle()
                        b.recycle()
                        var peak = 0
                        var sum = 0L
                        for (n in pixels.indices) for (shift in 0..16 step 8) {
                            val d = abs(((pixels[n] ushr shift) and 255)-((other[n] ushr shift) and 255))
                            peak=maxOf(peak,d)
                            sum+=d
                        }
                        val mean=sum.toDouble()/(pixels.size*3)
                        Log.i("GpuDevelopmentTest","rw2 step=$i cpu=${timings[0].last()} gpu=${timings[1].last()} peak=$peak mean=$mean")
                        assertTrue("visible discrepancy peak=$peak mean=$mean",peak<=4 && mean<0.1)
                    }
                }
            }
        } finally { file.delete() }
    }

    fun testGpuMatchesCpu() {
        val inputs = listOf(
            "corners" to corners(),
            "even256" to randomRgb16(256, 101),
            "odd257" to randomRgb16(257, 202),
        )
        val cases = listOf(
            "linear" to PostProcessSettings(curve = ToneCurvePreset.LINEAR),
            "soft" to PostProcessSettings(curve = ToneCurvePreset.SOFT_CONTRAST),
            "strong" to PostProcessSettings(curve = ToneCurvePreset.STRONG_CONTRAST),
            "matte" to PostProcessSettings(curve = ToneCurvePreset.MATTE),
            "brightness" to PostProcessSettings(brightness = 40, exposureEv = 0.5f, contrast = 20),
            "hsl" to PostProcessSettings(hue = 45, saturation = 35, vibrance = -25),
            "wb" to PostProcessSettings(temperature = 50, tint = -35),
            "combined" to PostProcessSettings(
                exposureEv = -0.4f, brightness = -25, contrast = 30, temperature = -40, tint = 30,
                hue = -60, saturation = 30, vibrance = 40, highlights = -35, shadows = 35,
                whites = 20, blacks = -20, curve = ToneCurvePreset.MATTE,
            ),
        )
        val scales = listOf(null, 2.5 / 65535.0, 1.0 / 65535.0)
        var maxPeak = 0
        val manager = instrumentation.targetContext.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        if (manager.deviceConfigurationInfo.reqGlEsVersion < 0x30001) {
            Log.i("GpuDevelopmentTest","No GLES 3.1, run CPU fallback tests instead")
            return
        }
        val gpu = GpuDevelopment()
        try {
            for ((cfgName, settings) in cases) for ((inName, input) in inputs) for (scale in scales) {
                maxPeak = maxOf(maxPeak, verify(gpu, "$inName/$cfgName/scale=$scale", input, settings, scale))
            }
        } finally {
            gpu.close()
        }
        Log.i("GpuDevelopmentTest", "overall peak=$maxPeak")
    }

    private fun verify(gpu: GpuDevelopment, label: String, input: ShortArray, settings: PostProcessSettings, scale: Double?): Int {
        val snapshot = input.copyOf()
        val actual = gpu.apply(input, settings, scale) { false }
        assertTrue("$label mutated input", input.contentEquals(snapshot))
        val cpu = PostProcessTransform.cached(settings)
        val expected = if (scale == null) snapshot.copyOf().also { cpu.applyRgb16InPlace(it) }
        else ShortArray(snapshot.size).also { cpu.applyScaledLinearRgb16ToQ15(snapshot, it, scale) }
        assertEquals("$label size", expected.size, actual.size)
        var peak = 0
        for (i in expected.indices) {
            peak = maxOf(peak, abs((actual[i].toInt() and 0xFFFF) - (expected[i].toInt() and 0xFFFF)))
        }
        Log.i("GpuDevelopmentTest", "$label peak=$peak")
        assertTrue("$label peak=$peak > 4", peak <= 4)
        return peak
    }

    private fun corners() = ShortArray(24) { i -> (if (((i / 3) shr (i % 3)) and 1 == 1) 0xFFFF else 0).toShort() }
    private fun randomRgb16(pixels: Int, seed: Int) = Random(seed).let { r -> ShortArray(pixels * 3) { r.nextInt(65536).toShort() } }
}
