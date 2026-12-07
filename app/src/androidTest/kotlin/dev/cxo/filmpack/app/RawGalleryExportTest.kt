package dev.cxo.filmpack.app

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.test.InstrumentationTestCase
import dev.cxo.filmpack.app.post.PostEditingSettings
import java.io.File
import java.security.MessageDigest

/** Real RAWs through the same batch/MediaStore destination as the product's gallery action. */
@Suppress("DEPRECATION")
class RawGalleryExportTest : InstrumentationTestCase() {
    fun testCameraAndProRawFullSizeGalleryExports() {
        val context = instrumentation.targetContext
        val outputs = mutableListOf<Uri>()
        val destination = MediaStoreBatchPhotoDestination(context, "Pictures/CXO FilmPack-tests")
        val tracked = object : BatchPhotoDestination {
            override fun create(name: String, mimeType: String) = destination.create(
                "raw-regression-${System.nanoTime()}-$name", mimeType).also(outputs::add)
            override fun finalize(uri: Uri) = destination.finalize(uri)
        }
        fun sha(file: File): ByteArray {
            val hash = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val bytes = ByteArray(65536)
                while (true) { val n = input.read(bytes); if (n < 0) break; hash.update(bytes, 0, n) }
            }
            return hash.digest()
        }
        try {
            PhotoProcessor(context).use { engine -> GrainPackStore(context).use { grains ->
                for ((name, expectedLong, expectedShort) in listOf(
                    Triple("P1035087.RW2", 6000, 4000), Triple("IMG_3046.DNG", 8064, 6048))) {
                    val file = File(context.cacheDir, "raw-fixtures/$name")
                    if (!file.isFile) {
                        file.parentFile!!.mkdirs()
                        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                            "cat /data/local/tmp/$name")).use { input -> file.outputStream().use { input.copyTo(it) } }
                    }
                    assertTrue(file.length() > 1_000_000)
                    val originalHash = sha(file)
                    val settings = BatchPhotoSettings(engine.films.single { it.token == "KodakPortra400" },
                        100, GrainSettings(), PostEditingSettings(), ExportSettings(ExportFormat.JPEG))
                    val result = BatchPhotoExporter(context, engine, grains, emptyList()).run(
                        listOf(Uri.fromFile(file)), settings, tracked, {}, { false })
                    assertEquals(result.failures.toString(), 1, result.succeeded)
                    assertTrue(result.failures.isEmpty()); assertFalse(result.cancelled)
                    val uri = outputs.last()
                    context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.IS_PENDING,
                        MediaStore.MediaColumns.SIZE), null, null, null)!!.use { cursor ->
                        assertTrue(cursor.moveToFirst()); assertEquals(0, cursor.getInt(0)); assertTrue(cursor.getLong(1) > 1024)
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
                    assertEquals(expectedLong, maxOf(bounds.outWidth, bounds.outHeight))
                    assertEquals(expectedShort, minOf(bounds.outWidth, bounds.outHeight))
                    val bitmap = context.contentResolver.openInputStream(uri)!!.use {
                        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 8 })
                    }
                    assertNotNull("Published RAW export must decode", bitmap); bitmap?.recycle()
                    assertTrue("Original RAW changed", originalHash.contentEquals(sha(file)))
                    instrumentation.sendStatus(2, Bundle().apply { putString("rawGallery",
                        "$name JPEG ${bounds.outWidth}x${bounds.outHeight} published=true originalUnchanged=true elapsedMs=${result.elapsedMillis}") })
                }
            } }
        } finally { outputs.forEach { context.contentResolver.delete(it, null, null) } }
    }
}
