package dev.cxo.filmpack.app

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.core.NativeGrain8Patch
import dev.cxo.filmpack.core.PostProcessSettings
import dev.cxo.filmpack.core.PostProcessTransform
import dev.cxo.filmpack.app.post.*
import java.io.File
import java.io.RandomAccessFile

/** No-film output keeps independent grain, across preview tiles and export row workers. */
@Suppress("DEPRECATION")
class ZeroFilmGrainTest : InstrumentationTestCase() {
    private fun source(): Bitmap = Bitmap.createBitmap(517, 37, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until height) for (x in 0 until width)
            setPixel(x, y, Color.rgb((x * 17 + y * 43) and 255,
                (x * 71 + y * 13) and 255, (x * 29 + y * 97) and 255))
    }

    private fun layer(source: Bitmap, amplitude: Int): PhotoGrainLayer {
        // A period different from both preview tile dimensions and export row groups.
        val patch = ByteArray(7 * 7 * 3) { i -> (70 + (i * 37 % 115)).toByte() }
        return PhotoGrainLayer(source.width, source.height,
            NativeGrain8Patch(patch, 7, 7, 7, IntArray(256) { amplitude }))
    }

    private fun pixels(bitmap: Bitmap): IntArray = IntArray(bitmap.width * bitmap.height).also {
        bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    }

    fun testZeroAmplitudeLayerDoesNotTintOriginal() {
        val source = source()
        val before = pixels(source)
        try {
            PhotoProcessor(instrumentation.targetContext).use { engine ->
                for (token in listOf("KodakPortra400", "DigitalFujiMonochromeRedFilter")) {
                    val output = engine.render(source, engine.films.single { it.token == token },
                        {}, { false }, intensity = 0, grain = layer(source, 0))
                    try {
                        assertTrue("$token zero-amplitude grain changed base", before.contentEquals(pixels(output)))
                    } finally { output.recycle() }
                }
            }
            assertTrue("Retained source changed", before.contentEquals(pixels(source)))
        } finally { source.recycle() }
    }

    fun testGrainSurvivesZeroFilmAndMatchesLosslessExport() {
        val context = instrumentation.targetContext
        val source = source()
        val before = pixels(source)
        val input = File(context.cacheDir, "zero-film-grain-source.png")
        val output = File(context.cacheDir, "zero-film-grain-output.tif")
        try {
            input.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            PhotoProcessor(context).use { engine ->
                val film = engine.films.single { it.token == "KodakPortra400" }
                val grain = layer(source, 64)
                val preview = engine.render(source, film, {}, { false }, intensity = 0, grain = grain)
                try {
                    val expected = pixels(preview)
                    assertTrue("Independent grain disappeared at zero film", before.indices.count {
                        before[it] != expected[it]
                    } > before.size / 2)
                    val exported = engine.export(Uri.fromFile(input), film, Uri.fromFile(output),
                        {}, { false }, intensity = 0, grain = grain,
                        settings = ExportSettings(ExportFormat.TIFF))
                    assertFalse(exported.resized)
                    assertTrue("Preview tile/export row grain phase differs",
                        expected.contentEquals(readTiff(output, source.width, source.height)))
                } finally { preview.recycle() }
            }
            assertTrue("Retained source changed", before.contentEquals(pixels(source)))
        } finally { source.recycle(); input.delete(); output.delete() }
    }

    fun testZeroFilmKeepsDevelopmentAndEdgesInPreviewAndExport() {
        val context = instrumentation.targetContext
        val source = source()
        val before = pixels(source)
        val input = File(context.cacheDir, "zero-film-edited-source.png")
        val output = File(context.cacheDir, "zero-film-edited-output.tif")
        val post = PostEditingSettings(PostProcessSettings(exposureEv = -.7f, brightness = 15, saturation = -30),
            EdgeDefectSettings("fuitelum1", 75, EdgePosition.LEFT, 123))
        val rgb16 = ShortArray(before.size * 3) { i ->
            ((before[i / 3] ushr (16 - i % 3 * 8) and 255) * 257).toShort()
        }
        PostProcessTransform.cached(post.development).applyRgb16InPlace(rgb16)
        val developed = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        developed.setPixels(IntArray(before.size) { i ->
            fun channel(c: Int) = Math.round((rgb16[i * 3 + c].toInt() and 65535) * (255f / 65535f))
            Color.rgb(channel(0), channel(1), channel(2))
        }, 0, source.width, 0, 0, source.width, source.height)
        val expected = applyPostEditing(context, developed, post) { false }
        try {
            input.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            PhotoProcessor(context).use { engine ->
                val film = engine.films.single { it.token == "DigitalFujiMonochromeRedFilter" }
                val preview = engine.render(source, film, {}, { false }, intensity = 0, post = post)
                try {
                    assertTrue("Zero film bypassed independent edits", expected.sameAs(preview))
                    assertFalse(source.sameAs(preview))
                    engine.export(Uri.fromFile(input), film, Uri.fromFile(output), {}, { false },
                        intensity = 0, post = post, settings = ExportSettings(ExportFormat.TIFF))
                    assertTrue("Edited preview/export differ", pixels(preview).contentEquals(
                        readTiff(output, source.width, source.height)))
                } finally { preview.recycle() }
            }
            assertTrue(before.contentEquals(pixels(source)))
        } finally { expected.recycle(); source.recycle(); input.delete(); output.delete() }
    }

    /** Read the writer's uncompressed RGB8 TIFF without another color conversion. */
    private fun readTiff(file: File, width: Int, height: Int): IntArray = RandomAccessFile(file, "r").use { input ->
        fun short(): Int = input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
        fun long(): Long = short().toLong() or (short().toLong() shl 16)
        check(input.readUnsignedByte() == 73 && input.readUnsignedByte() == 73 && short() == 42)
        input.seek(long())
        val tags = HashMap<Int, Long>()
        repeat(short()) { val tag = short(); short(); long(); tags[tag] = long() }
        assertEquals(width.toLong(), requireNotNull(tags[256])); assertEquals(height.toLong(), requireNotNull(tags[257]))
        assertEquals(1L, requireNotNull(tags[259])); assertEquals(3L, requireNotNull(tags[277]))
        input.seek(requireNotNull(tags[273]))
        IntArray(width * height) { Color.rgb(input.readUnsignedByte(), input.readUnsignedByte(), input.readUnsignedByte()) }
    }
}
