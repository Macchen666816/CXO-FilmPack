package dev.cxo.filmpack.app

import android.content.ContentValues
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.test.InstrumentationTestCase
import android.test.mock.MockContentProvider
import android.test.mock.MockContentResolver
import dev.cxo.filmpack.app.post.PostEditingSettings
import java.io.File

/** Real MediaStore rows and encoder output, plus publication failure at the provider boundary. */
@Suppress("DEPRECATION")
class MediaStoreDestinationTest : InstrumentationTestCase() {
    private val context get() = instrumentation.targetContext
    private val directory get() = File(context.cacheDir, "gallery-publication-test").apply { mkdirs() }
    private val outputs = mutableListOf<Uri>()

    override fun tearDown() {
        outputs.forEach { context.contentResolver.delete(it, null, null) }
        directory.deleteRecursively()
        super.tearDown()
    }

    private fun source(name: String): File = File(directory, name).also { target ->
        instrumentation.context.assets.open("photo-mosaic.png").use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
    }

    private fun settings(engine: PhotoProcessor) = BatchPhotoSettings(
        engine.films.first { it.token == "KodakPortra400" }, 100,
        GrainSettings(), PostEditingSettings(), ExportSettings(ExportFormat.JPEG, maxLongEdge = 127),
    )

    private fun exists(uri: Uri): Boolean = context.contentResolver.query(
        uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null,
    )?.use { it.moveToFirst() } == true

    private fun assertPublished(uri: Uri) {
        val resolver = context.contentResolver
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.SIZE),
            null, null, null)!!.use { cursor ->
            assertTrue("Completed export must remain queryable", cursor.moveToFirst())
            assertEquals("Completed export must be visible to the gallery", 0, cursor.getInt(0))
            assertTrue("Published file must contain encoded data", cursor.getLong(1) > 0)
        }
        val bitmap = resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
        assertNotNull("Published export must decode", bitmap)
        requireNotNull(bitmap).let {
            try { assertEquals(127, maxOf(it.width, it.height)) } finally { it.recycle() }
        }
    }

    fun testRealGalleryExportPublishesOnlyAfterEncoding() {
        if (Build.VERSION.SDK_INT < 29) return
        val source = source("published.png")
        val gallery = MediaStoreBatchPhotoDestination(context, "Pictures/CXO FilmPack-tests")
        val destination = object : BatchPhotoDestination {
            override fun create(name: String, mimeType: String): Uri =
                gallery.create("test-${System.nanoTime()}-$name", mimeType).also(outputs::add)

            override fun finalize(uri: Uri) = gallery.finalize(uri)
        }
        PhotoProcessor(context).use { engine ->
            GrainPackStore(context).use { grains ->
                val result = BatchPhotoExporter(context, engine, grains, emptyList()).run(
                    listOf(Uri.fromFile(source)), settings(engine), destination, {}, { false },
                )
                assertEquals("${result.failures}", 1, result.succeeded)
                assertTrue(result.failures.isEmpty())
                assertPublished(outputs.single())
                assertTrue(source.isFile)
            }
        }
    }

    fun testZeroUpdatedRowsFailCleanCurrentOutputAndContinue() {
        verifyPublicationFailure(throws = false)
    }

    fun testProviderExceptionFailsCleanCurrentOutputAndContinue() {
        verifyPublicationFailure(throws = true)
    }

    private fun verifyPublicationFailure(throws: Boolean) {
        if (Build.VERSION.SDK_INT < 29) return
        val first = source("cannot-publish.png")
        val second = source("can-publish.png")
        val gallery = MediaStoreBatchPhotoDestination(context, "Pictures/CXO FilmPack-tests")
        var updateCalls = 0
        val resolver = MockContentResolver(context).apply {
            addProvider(MediaStore.AUTHORITY, object : MockContentProvider(context) {
                override fun update(uri: Uri, values: ContentValues?, selection: String?,
                                    selectionArgs: Array<out String>?): Int {
                    updateCalls++
                    if (throws) throw SecurityException("provider rejected publication")
                    return 0
                }
            })
        }
        val unavailableGallery = MediaStoreBatchPhotoDestination(resolver)
        var finalized = 0
        val destination = object : BatchPhotoDestination {
            override fun create(name: String, mimeType: String): Uri =
                gallery.create("test-${System.nanoTime()}-$name", mimeType).also(outputs::add)

            override fun finalize(uri: Uri) {
                finalized++
                if (finalized == 1) unavailableGallery.finalize(uri) else gallery.finalize(uri)
            }
        }
        PhotoProcessor(context).use { engine ->
            GrainPackStore(context).use { grains ->
                val result = BatchPhotoExporter(context, engine, grains, emptyList()).run(
                    listOf(Uri.fromFile(first), Uri.fromFile(second)), settings(engine), destination, {}, { false },
                )
                assertEquals(1, updateCalls)
                assertEquals(2, finalized)
                assertEquals("Unpublished output cannot count as success", 1, result.succeeded)
                assertEquals(1, result.failures.size)
                assertEquals(first.name, result.failures.single().name)
                assertTrue(result.failures.single().reason.contains("发布到系统相册"))
                assertFalse(result.cancelled)
                assertEquals(0, result.remaining)
                assertEquals(2, outputs.size)
                assertFalse("Failed pending row must be removed", exists(outputs.first()))
                // The exporter already deleted this row. Re-deleting its stale URI can
                // require permissions which no longer apply once MediaStore ownership is gone.
                outputs.removeAt(0)
                assertPublished(outputs.last())
                assertTrue(first.isFile && second.isFile)
            }
        }
    }
}
