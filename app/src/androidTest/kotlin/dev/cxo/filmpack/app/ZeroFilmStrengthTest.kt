package dev.cxo.filmpack.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.app.post.PostEditingSettings
import dev.cxo.filmpack.core.PostProcessSettings
import java.io.File

/** Strength zero is the product's no-film endpoint, independently of film category. */
@Suppress("DEPRECATION")
class ZeroFilmStrengthTest : InstrumentationTestCase() {
    private val context get() = instrumentation.targetContext
    private val tokens = listOf("KodakPortra400", "KodakEIR", "DigitalFujiMonochromeRedFilter")
    private fun fixture(name: String): Uri {
        val file=File(context.cacheDir,"raw-fixtures/$name")
        if (!file.isFile) {
            file.parentFile!!.mkdirs()
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "cat /data/local/tmp/$name")).use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        assertTrue("Stage $name",file.length()>1_000_000)
        return Uri.fromFile(file)
    }
    private fun same(label:String, expected:Bitmap, actual:Bitmap) {
        val a=IntArray(expected.width*expected.height);val b=IntArray(actual.width*actual.height)
        assertEquals(expected.width,actual.width);assertEquals(expected.height,actual.height)
        expected.getPixels(a,0,expected.width,0,0,expected.width,expected.height)
        actual.getPixels(b,0,actual.width,0,0,actual.width,actual.height)
        val count=a.indices.count {a[it]!=b[it]}
        instrumentation.sendStatus(2,android.os.Bundle().apply { putString("zeroFilm","$label differentPixels=$count/${a.size}") })
        assertEquals(label,0,count)
    }
    fun testCameraZeroEqualsOriginalAcrossFilmCategories() {
        val uri=fixture("P1035087.RW2")
        RawPhotoStore(context).use { store ->
            val raw=requireNotNull(store.openCameraIfRaw(uri))
            raw.use {
                val pipeline=RawRenderPipeline(context)
                PhotoProcessor(context).use { engine ->
                    for (settings in listOf(PostProcessSettings(),PostProcessSettings(exposureEv=-1f,brightness=13))) {
                        val original=pipeline.renderPreview(raw,null,160,25600,{false},development=settings)
                        try { for (token in tokens) {
                            val film=engine.films.single {it.token==token}
                            val zero=pipeline.renderPreview(raw,film,160,25600,{false},intensity=0,development=settings)
                            try {same("camera $token $settings",original,zero)} finally {zero.recycle()}
                        }} finally {original.recycle()}
                    }
                }
            }
        }
    }
    fun testProRawZeroUsesOriginalDevelopment() {
        val uri=fixture("IMG_3046.DNG")
        PhotoProcessor(context).use { engine ->
            val original=engine.decodePreview(uri,160)
            try { for (token in tokens) {
                val film=engine.films.single {it.token==token}
                val zero=engine.render(original,film,{}, {false},intensity=0,rawUri=uri)
                try {same("ProRAW $token",original,zero)} finally {zero.recycle()}
            }} finally {original.recycle()}
        }
    }
    fun testRgbZeroPreservesInput() {
        val source=Bitmap.createBitmap(128,96,Bitmap.Config.ARGB_8888)
        for (y in 0 until source.height) for(x in 0 until source.width)
            source.setPixel(x,y,android.graphics.Color.rgb(x*2,y*2,(x+y)%256))
        PhotoProcessor(context).use { engine ->
            try {for(token in tokens) {
                val zero=engine.render(source,engine.films.single {it.token==token},{},{false},intensity=0)
                try {same("RGB $token",source,zero)} finally {zero.recycle()}
            }} finally {source.recycle()}
        }
    }

    /** Exercise the actual full-resolution camera row plan used by streaming export. */
    fun testCameraZeroExportRowsEqualOriginalWithDevelopment() {
        RawPhotoStore(context).use { store ->
            requireNotNull(store.openCameraIfRaw(fixture("P1035087.RW2"))).use { raw ->
                val pipeline = RawRenderPipeline(context)
                PhotoProcessor(context).use { engine ->
                    for (settings in listOf(PostProcessSettings(),
                        PostProcessSettings(exposureEv = -1f, brightness = 13, highlights = -27))) {
                        val original = pipeline.prepareRows(raw, null, 100, settings) { false }
                        val zeroPlans = tokens.map { token -> token to pipeline.prepareRows(raw,
                            engine.films.single { it.token == token }, 0, settings) { false } }
                        for (y in listOf(0, raw.height / 2, raw.height - 1)) {
                            val source = ShortArray(raw.width * 3)
                            raw.readRows(y, 1, source)
                            val retained = source.copyOf()
                            val expected = Array(3) { ShortArray(source.size) }
                            original(source, expected[0], expected[1], expected[2])
                            for ((token, zero) in zeroPlans) {
                                val actual = Array(3) { ShortArray(source.size) }
                                zero(source, actual[0], actual[1], actual[2])
                                for (stage in expected.indices) assertTrue(
                                    "camera export $token row=$y stage=$stage settings=$settings",
                                    expected[stage].contentEquals(actual[stage]))
                                assertTrue("Camera source row modified", retained.contentEquals(source))
                            }
                        }
                    }
                }
            }
        }
    }

    /** ProRAW export must retain its own null-film development, before output ICC. */
    fun testProRawZeroExportRowsEqualOriginalWithDevelopment() {
        RawPhotoStore(context).use { store ->
            requireNotNull(store.openAppleProRaw(fixture("IMG_3046.DNG"))).use { raw ->
                PhotoProcessor(context).use { engine ->
                    for (settings in listOf(PostProcessSettings(),
                        PostProcessSettings(exposureEv = -1f, brightness = 13, highlights = -27))) {
                        val original = engine.dngTransform(raw, null, 100, { false }, settings)
                        val zeroPlans = tokens.map { token -> token to engine.dngTransform(raw,
                            engine.films.single { it.token == token }, 0, { false }, settings) }
                        for (y in listOf(0, raw.height / 2, raw.height - 1)) {
                            val source = ShortArray(raw.width * 3)
                            raw.readRows(y, 1, source)
                            val retained = source.copyOf()
                            val expected = FloatArray(source.size)
                            original(source, expected, raw.width, 0)
                            assertTrue("ProRAW original must be finite", expected.all { it.isFinite() })
                            for ((token, zero) in zeroPlans) {
                                val actual = FloatArray(source.size)
                                zero(source, actual, raw.width, 0)
                                assertTrue("ProRAW export $token row=$y settings=$settings",
                                    expected.indices.all { expected[it].toRawBits() == actual[it].toRawBits() })
                                assertTrue("ProRAW source row modified", retained.contentEquals(source))
                            }
                        }
                    }
                }
            }
        }
    }
}
