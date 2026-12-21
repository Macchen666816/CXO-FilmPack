package dev.cxo.filmpack.app

import android.os.Bundle
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.core.FixedWideGamutToSrgb
import java.util.Random
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
class OutputAccelerationTest : InstrumentationTestCase() {
    private val context get() = instrumentation.targetContext
    private fun reference(input: FloatArray): IntArray {
        val values = FloatArray(input.size)
        FixedWideGamutToSrgb.read(context.assets.open("films/output-cmm/widegamut-to-srgb.lcmsbin").use { it.readBytes() })
            .render(input, values)
        return IntArray(values.size / 3) { i ->
            fun c(n: Int) = (values[i * 3 + n] * 255f).roundToInt()
            (255 shl 24) or (c(0) shl 16) or (c(1) shl 8) or c(2)
        }
    }
    private fun assertPixels(expected: IntArray, actual: IntArray) {
        for (i in expected.indices) assertEquals("pixel $i", expected[i], actual[i])
    }
    private fun source(count: Int): FloatArray {
        val random = Random(417)
        return FloatArray(count * 3) { i -> when (i % 19) {
            0 -> 0f
            1 -> 1f
            2 -> ((i / 3) % 32767 + .5f) / 32767f
            3 -> (i % 32768) / 32767f
            else -> random.nextFloat()
        } }
    }
    fun testNativeAndFallbackAgainstKotlinAcrossQ15Boundaries() {
        OutputColorTransform.read(context).use { native ->
            assertTrue("Native output library required for this regression", native.nativeAvailable)
            OutputColorTransform.read(context, enableNative = false).use { fallback ->
                // All Q15 codes and half-step ties, plus random six-tetrahedron coverage.
                for (half in listOf(0f, .5f)) {
                    val values = FloatArray(32768 * 3) { i ->
                        minOf(32767f, (i / 3 + if (i % 3 == 1) 14317 else 0) % 32768 + half) / 32767f
                    }
                    val original = values.copyOf()
                    val expected = reference(values)
                    val actual = IntArray(expected.size)
                    native.pack(values, actual, actual.size)
                    assertPixels(expected, actual)
                    fallback.pack(values, actual, actual.size)
                    assertPixels(expected, actual)
                    assertTrue(values.contentEquals(original))
                }
                val values = source(65536)
                val actual = IntArray(65536)
                native.pack(values, actual, actual.size)
                assertPixels(reference(values), actual)
                for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -0.01f, 1.01f)) {
                    try {
                        native.pack(floatArrayOf(bad, 0f, 1f), actual, 1)
                        fail("Invalid working domain accepted")
                    } catch (_: IllegalArgumentException) { }
                }
            }
        }
    }
    fun testGpuPixelsFailureRecoveryAndCancellation() {
        OutputColorTransform.read(context, enableGpu = true, assessGpuSpeed = false).use { output ->
            val values = source(32769)
            val expected = reference(values)
            val actual = IntArray(expected.size)
            output.pack(values, actual, actual.size)
            if (output.lastBackend != "gpu") {
                val required = (instrumentation as android.test.InstrumentationTestRunner).arguments.getString("requireGpu") == "true"
                assertFalse("Compute GPU required", required)
                assertNotNull("Expected an explicit GPU fallback reason", output.fallbackReason)
                assertPixels(expected, actual)
                instrumentation.sendStatus(2, Bundle().apply { putString("gpuSkipped", output.fallbackReason) })
                return
            }
            assertEquals("GPU unavailable: ${output.fallbackReason}", "gpu", output.lastBackend)
            assertPixels(expected, actual)
            val renderer = output.gpuRenderer
            var polls = 0
            try {
                output.pack(values, actual, actual.size) { ++polls >= 3 }
                fail("Expected GPU cancellation")
            } catch (_: CancellationException) { }
            output.pack(values, actual, actual.size)
            assertEquals("gpu", output.lastBackend)
            assertPixels(expected, actual)
            output.failGpuAfterTiles = 0
            output.pack(values, actual, actual.size)
            assertEquals("native", output.lastBackend)
            assertPixels(expected, actual)
            assertTrue(output.fallbackReason?.contains("Injected") == true)
            output.pack(values, actual, actual.size)
            assertPixels(expected, actual)
            instrumentation.sendStatus(2, Bundle().apply { putString("gpuRenderer", renderer) })
        }
    }
    fun testOutputTiming() {
        val values = source(640 * 64)
        val actual = IntArray(values.size / 3)
        val paths = listOf("kotlin", "native", "gpu")
        for (path in paths) {
            OutputColorTransform.read(context, enableNative = path != "kotlin", enableGpu = path == "gpu",
                assessGpuSpeed = false).use { output ->
                repeat(3) { output.pack(values, actual, actual.size) }
                val times = LongArray(9) {
                    val start = System.nanoTime()
                    output.pack(values, actual, actual.size)
                    System.nanoTime() - start
                }.sorted()
                instrumentation.sendStatus(2, Bundle().apply {
                    putString("outputTiming", "$path,${output.lastBackend},${times[4] / 1000},${output.fallbackReason}")
                })
                assertPixels(reference(values), actual)
            }
        }
    }

    fun testMultipleTilesAndTailPreserveOffsets() {
        val values = source(65536 + 32769)
        val actual = IntArray(values.size / 3)
        val expected = reference(values)
        for (native in listOf(true, false)) {
            OutputColorTransform.read(context, enableNative = native).use { output ->
                output.pack(values, actual, actual.size)
                assertPixels(expected, actual)
            }
        }
        OutputColorTransform.read(context, enableGpu = true, assessGpuSpeed = false).use { output ->
            output.pack(values, actual, actual.size)
            assertPixels(expected, actual)
        }
    }
}
