package dev.cxo.filmpack.app

import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.app.post.PostEditingSettings
import dev.cxo.filmpack.core.PostProcessSettings
import java.io.File
import java.security.MessageDigest

/** Same source, recipe, codec and workers; only the output color backend changes. */
@Suppress("DEPRECATION")
class RawOutputAccelerationTest : InstrumentationTestCase() {
    private val context get() = instrumentation.targetContext
    private fun staged(name: String): File = File(context.cacheDir, "raw-fixtures/$name").also { file ->
        if (!file.exists()) {
            file.parentFile!!.mkdirs()
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "cat /data/local/tmp/$name"
            )).use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        assertTrue(file.length() > 1_000_000)
    }
    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
    fun testSensorRoundingAndInPlace() {
        val random = java.util.Random(46)
        val input = ShortArray(32771 * 3) { i ->
            (if (i % 15 < 3) (i / 3) % 32768 else random.nextInt(32768)).toShort()
        }
        for (ev in listOf(-1f, .84f, 1.6f)) for (intent in listOf(0f, .35f, 1f)) {
            val ref = dev.cxo.filmpack.core.RawSensorToWorking(
                floatArrayOf(1.2f,-.3f,.1f, -.1f,1.1f,0f, .1f,-.4f,1.3f), ev, intent)
            val expected = ShortArray(input.size)
            ref.renderQ15(input, expected)
            val pass = SensorPass(ref, true)
            val output = ShortArray(input.size)
            pass.render(input, output)
            assertTrue(expected.contentEquals(output))
            val inplace = input.copyOf()
            pass.render(inplace, inplace)
            assertTrue(expected.contentEquals(inplace))
        }
    }

    fun testPreparedFilmPreviewSensor() {
        for (name in listOf("P1035087.RW2", "IMG_3046.DNG")) {
            val uri = Uri.fromFile(staged(name))
            PhotoProcessor(context, useGpuOutput = false, nativeSensor = false).use { serial ->
                PhotoProcessor(context, useGpuOutput = false, nativeSensor = true).use { accelerated ->
                    for (edge in listOf(640, 1280)) {
                        val base = serial.decodePreview(uri, edge)
                        try {
                            for (token in listOf("KodakPortra400", "KodakTriX400")) {
                                val film = serial.films.single { it.token == token }
                                val post = PostEditingSettings(development = PostProcessSettings(brightness = 25))
                                val times = mutableListOf<String>()
                                repeat(4) { round ->
                                    fun frame(engine: PhotoProcessor): Pair<android.graphics.Bitmap, Long> {
                                        val start = System.nanoTime()
                                        val bitmap = engine.render(base, film, {}, { false }, rawUri = uri,
                                            post = post, interactive = edge == 640)
                                        return bitmap to (System.nanoTime() - start) / 1000000
                                    }
                                    val first = frame(if (round % 2 == 0) serial else accelerated)
                                    try {
                                        val second = frame(if (round % 2 == 0) accelerated else serial)
                                        try {
                                            assertTrue("$name $edge $token", first.first.sameAs(second.first))
                                            if (round > 0) times += if (round % 2 == 0) "${first.second}/${second.second}"
                                                else "${second.second}/${first.second}"
                                        } finally { second.first.recycle() }
                                    } finally { first.first.recycle() }
                                }
                                instrumentation.sendStatus(2, Bundle().apply {
                                    putString("referenceNativeMs", "$name $edge $token $times")
                                })
                            }
                        } finally { base.recycle() }
                    }
                }
            }
        }
    }

    fun testCameraAndProRawPreviewAndExportMatchReference() {
        val gpu = (instrumentation as android.test.InstrumentationTestRunner).arguments.getString("outputGpu") == "true"
        instrumentation.sendStatus(2, Bundle().apply { putString("outputMode", if (gpu) "adaptive GPU" else "native CPU") })
        for (name in listOf("P1035087.RW2", "IMG_3046.DNG")) {
            val uri = Uri.fromFile(staged(name))
            PhotoProcessor(context, useNativeOutput = false, useGpuOutput = false, nativeSensor = false).use { cpu ->
                PhotoProcessor(context, useGpuOutput = gpu).use { accelerated ->
                    val base = cpu.decodePreview(uri, 640)
                    try {
                        for (token in listOf("KodakPortra400", "KodakTriX400")) {
                            val film = cpu.films.single { it.token == token }
                            for (strength in listOf(0, 100)) {
                                val post = PostEditingSettings(development = PostProcessSettings(exposureEv = -.5f, brightness = 15))
                                val expected = cpu.render(base, film, {}, { false }, strength, rawUri = uri, post = post)
                                try {
                                    val actual = accelerated.render(base, film, {}, { false }, strength, rawUri = uri, post = post)
                                    try { assertTrue("$name/$token/$strength", expected.sameAs(actual)) }
                                    finally { actual.recycle() }
                                } finally { expected.recycle() }
                            }
                        }
                        val film = cpu.films.single { it.token == "KodakPortra400" }
                        val first = File(context.cacheDir, "output-reference.jpg")
                        val next = File(context.cacheDir, "output-accelerated.jpg")
                        try {
                            repeat(3) { round ->
                                val order = if (round % 2 == 0) listOf(cpu, accelerated) else listOf(accelerated, cpu)
                                val results = order.associateWith { engine ->
                                    val destination = if (engine === cpu) first else next
                                    engine.export(uri, film, Uri.fromFile(destination), {}, { false })
                                }
                                val reference = results.getValue(cpu)
                                val result = results.getValue(accelerated)
                                assertEquals(reference.width, result.width)
                                assertEquals(reference.height, result.height)
                                assertEquals("Full size JPEG $name", digest(first), digest(next))
                                instrumentation.sendStatus(2, Bundle().apply {
                                    putString("rawOutput", "$name,$round,${reference.elapsedMillis},${result.elapsedMillis},${digest(next)}")
                                })
                            }
                        } finally { first.delete(); next.delete() }
                    } finally { base.recycle() }
                }
            }
        }
    }
}
