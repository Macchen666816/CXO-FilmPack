package dev.cxo.filmpack.app

import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.core.*
import java.io.File
import java.util.concurrent.CancellationException

@Suppress("DEPRECATION")
class NativeSceneTest : InstrumentationTestCase() {
    private val context get() = instrumentation.targetContext

    private fun compare(name: String, width: Int, height: Int, scale: Double?,
                        read: (Int, Int, ShortArray) -> Unit, duplicate: () -> ParcelFileDescriptor) {
        val input = ShortArray(width * 3)
        for (settings in listOf(PostProcessSettings(), PostProcessSettings(exposureEv = -.5f, brightness = 15),
            PostProcessSettings(exposureEv = -2f, tint = 25, temperature = -20, hue = 80, shadows = 33, saturation = 25))) {
            val transform = PostProcessTransform.cached(settings)
            transform.sceneTables(scale)
            fun native() = requireNotNull(NativeScene.sample(width, height, transform, scale, duplicate) { false })
            var polls = 0
            try {
                NativeScene.sample(width, height, transform, scale, duplicate) { ++polls >= 3 }
                fail("Expected cancellation")
            } catch (_: CancellationException) {}
            val start = System.nanoTime()
            val reference = RawColorIntentEstimator.meanDownsampleQ15(width, height, { y, row ->
                if (scale == null) {
                    read(y, 1, row)
                    transform.applyLinearQ15InPlace(row)
                } else {
                    read(y, 1, input)
                    transform.applyScaledLinearRgb16ToQ15(input, row, scale)
                }
            })
            val elapsed = (System.nanoTime() - start) / 1000000
            val times = List(3) {
                val t = System.nanoTime()
                val actual = native()
                val ms = (System.nanoTime() - t) / 1000000
                val mismatch = reference.pixels.indices.firstOrNull { actual.pixels[it] != reference.pixels[it] }
                assertNull("$name $settings mismatch index", mismatch)
                ms
            }
            instrumentation.sendStatus(2, Bundle().apply {
                putString("scene", "$name EV=${settings.exposureEv} kotlinMs=$elapsed nativeMs=$times")
            })
        }
    }

    fun testExactStatistics() {
        RawPhotoStore(context).use { store ->
            for (name in listOf("P1035087.RW2", "IMG_3046.DNG")) {
                val file = File(context.cacheDir, "raw-fixtures/$name")
                file.parentFile!!.mkdirs()
                ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                    "cat /data/local/tmp/$name")).use { stream -> file.outputStream().use { stream.copyTo(it) } }
                val uri = Uri.fromFile(file)
                if (name.endsWith(".DNG")) requireNotNull(store.openAppleProRaw(uri)).use {
                    compare(name, it.width, it.height, null, it::readRows, it::duplicateForStatistics)
                } else requireNotNull(store.openCameraIfRaw(uri)).use {
                    val scale = RawCameraNormalization.scale(it.maximumAfterProcess, it.rawBps) * it.cameraLinearScale
                    compare(name, it.width, it.height, scale, it::readRows, it::duplicateForStatistics)
                }
            }
        }
    }
}
