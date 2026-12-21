package dev.cxo.filmpack.app

import android.graphics.Bitmap
import android.net.Uri
import android.test.AndroidTestCase
import java.io.File
import java.io.RandomAccessFile

class DiskPreviewCacheTest : AndroidTestCase() {
    private val namespace = "disk-preview-test"
    private val recipe = PhotoRecipe(filmToken = "sample")
    private lateinit var source: File
    private lateinit var frame: Bitmap
    private lateinit var cache: DiskPreviewCache
    private val uri get() = Uri.fromFile(source)
    private val root get() = File(context.cacheDir, namespace)

    override fun setUp() {
        super.setUp()
        context.getSharedPreferences(namespace, 0).edit().clear().commit()
        cache = DiskPreviewCache(context, namespace)
        cache.clear()
        source = File.createTempFile("preview-test", ".raw", context.cacheDir)
        source.writeBytes(ByteArray(16384) { it.toByte() })
        frame = Bitmap.createBitmap(321, 253, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xff234567.toInt())
            setPixel(320, 252, 0xff987654.toInt())
        }
    }

    override fun tearDown() {
        frame.recycle()
        source.delete()
        root.deleteRecursively()
        context.getSharedPreferences(namespace, 0).edit().clear().commit()
        super.tearDown()
    }

    private fun assertHit(store: DiskPreviewCache = cache, key: Uri = uri) {
        val restored = checkNotNull(store.read(key, recipe))
        try {
            assertTrue(frame.sameAs(restored))
        } finally {
            restored.recycle()
        }
    }

    fun testRestartRecipeAndSourceValidation() {
        assertEquals(1L shl 30, cache.limitBytes)
        cache.write(uri, recipe, frame)
        assertHit(DiskPreviewCache(context, namespace))
        assertNull(cache.read(uri, recipe.copy(intensity = 30)))
        val portrait = recipe.post.experimental.copy(portrait = PortraitConfig(smooth = 15))
        assertNull(cache.read(uri, recipe.copy(post = recipe.post.copy(experimental = portrait))))
        assertHit()
        val modified = source.lastModified()
        RandomAccessFile(source, "rw").use { it.seek(8192); it.write(72) }
        source.setLastModified(modified)
        assertNull(cache.read(uri, recipe))
        cache.write(uri, recipe, frame)
        assertHit()
        source.delete()
        assertNull(cache.read(uri, recipe))
    }

    fun testCancelledReplacementAndCorruptFrame() {
        cache.write(uri, recipe, frame)
        var checks = 0
        cache.write(uri, recipe.copy(intensity = 5), frame) { ++checks >= 4 }
        assertTrue(checks >= 4)
        assertHit()
        val file = root.listFiles()!!.single()
        RandomAccessFile(file, "rw").use {
            it.seek(100)
            val changed = it.read() xor 1
            it.seek(100)
            it.write(changed)
        }
        assertNull(cache.read(uri, recipe))
        assertEquals(0L, cache.sizeBytes())
        cache.write(uri, recipe, frame)
        RandomAccessFile(file, "rw").use { it.setLength(10) }
        assertNull(cache.read(uri, recipe))
        assertEquals(0L, cache.sizeBytes())
    }

    fun testQuotaEvictsLeastRecentlyReadAndDisablePersists() {
        val other = File.createTempFile("other-photo", ".raw", context.cacheDir)
        try {
            other.writeText("another photo")
            val second = Uri.fromFile(other)
            cache.write(uri, recipe, frame)
            val size = cache.sizeBytes()
            assertTrue(size > 0)
            val firstFile = root.listFiles()!!.single()
            cache.write(second, recipe, frame)
            val secondFile = root.listFiles()!!.single { it != firstFile }
            assertTrue(firstFile.setLastModified(10000))
            assertTrue(secondFile.setLastModified(20000))
            assertHit()
            cache.limitBytes = size
            assertNull(cache.read(second, recipe))
            assertEquals(size, cache.sizeBytes())
            assertHit()
            cache.remove(uri)
            assertEquals(0L, cache.sizeBytes())
            cache.write(uri, recipe, frame)
            assertHit()
            cache.clear()
            assertEquals(0L, cache.sizeBytes())
            cache.write(uri, recipe, frame)
            cache.limitBytes = 0
            val restarted = DiskPreviewCache(context, namespace)
            assertEquals(0L, restarted.limitBytes)
            restarted.write(uri, recipe, frame)
            assertEquals(0L, restarted.sizeBytes())
            assertNull(restarted.read(uri, recipe))
        } finally {
            other.delete()
        }
    }
}
