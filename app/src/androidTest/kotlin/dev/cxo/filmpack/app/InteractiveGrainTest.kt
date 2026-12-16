package dev.cxo.filmpack.app

import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.core.NativeGrain8Geometry
import java.io.File

@Suppress("DEPRECATION")
class InteractiveGrainTest : InstrumentationTestCase() {
    fun testSmallGrainFrameAndExactRelease() {
        val context = instrumentation.targetContext
        PhotoProcessor(context).use { engine ->
            GrainPackStore(context).use { store ->
                for (name in listOf("P1035087.RW2", "IMG_3046.DNG")) {
                    val file = File(context.cacheDir, "raw-fixtures/$name")
                    file.parentFile!!.mkdirs()
                    ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                        "cat /data/local/tmp/$name")).use { src -> file.outputStream().use { src.copyTo(it) } }
                    val uri = Uri.fromFile(file)
                    val photo = engine.decodeGrainPreview(uri)
                    val film = engine.films.single { it.token == "KodakPortra400" }
                    val request = engine.grainRequest(photo, film, "KodakPortra400",
                        NativeGrain8Geometry.Format.SMALL, 1f, 100, 17)
                    try {
                        PreviewBaseCache().use { cache ->
                            val layer = store.prepare(request)
                            fun frame(key: Int, small: Boolean, legacy: Boolean) =
                                cache.frame(key to legacy, photo.bitmap, small, legacy, { false }, { input ->
                                    val active = if (small && !legacy) store.interactive(request, input.width, input.height) else layer
                                    engine.render(input, film, {}, { false }, key, active, uri, interactive = small)
                                }, { it })
                            val times = mutableListOf<String>()
                            for (i in 0..3) {
                                val start = System.nanoTime()
                                val old = frame(95 + i, true, true)
                                val middle = System.nanoTime()
                                val small = frame(95 + i, true, false)
                                times += "${(middle-start)/1000000}/${(System.nanoTime()-middle)/1000000}"
                                assertEquals(640, maxOf(small.width, small.height))
                                assertEquals(old.width, small.width)
                                old.recycle()
                                val reduced = store.interactive(request, small.width, small.height)
                                assertSame(reduced, store.interactive(request, small.width, small.height))
                                if (i == 3) {
                                    val changed = store.interactive(request.copy(seed = 18), small.width, small.height)
                                    assertNotSame(reduced, changed)
                                    val plain = engine.render(small, film, {}, { false }, 98, null, uri, interactive = true)
                                    val other = engine.render(small, film, {}, { false }, 98, changed, uri, interactive = true)
                                    try {
                                        assertFalse(small.sameAs(plain))
                                        assertFalse(small.sameAs(other))
                                    } finally { plain.recycle(); other.recycle() }
                                }
                                small.recycle()
                            }
                            val expected = engine.render(photo.bitmap, film, {}, { false }, 98, layer, uri)
                            val actual = frame(98, false, false)
                            assertTrue(expected.sameAs(actual))
                            expected.recycle()
                            actual.recycle()
                            instrumentation.sendStatus(2, Bundle().apply { putString("grainMs", "$name $times") })
                        }
                    } finally { photo.bitmap.recycle() }
                }
            }
        }
    }
}
