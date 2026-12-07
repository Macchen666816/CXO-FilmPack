package dev.cxo.filmpack.app

import android.app.AlertDialog
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.cxo.filmpack.app.ui.CatalogGlassSlider
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** Real Activity recovery/retry behavior. Saves and restores the pre-test catalog and preferences. */
@Suppress("DEPRECATION")
class LibraryRecoveryUiTest : ForegroundEditorTest() {
    private lateinit var originalFiles: File
    private var originalNames = emptyList<String>()
    private var originalPreferences: Map<String, *> = emptyMap<String, Any>()
    private var snapshotReady = false
    private var editor: MainActivity? = null
    private val fixtures = mutableListOf<File>()
    private val filesDir get() = instrumentation.targetContext.filesDir
    private val catalog get() = File(filesDir, "photo-library-v1.json")

    private fun catalogFiles() = filesDir.listFiles().orEmpty()
        .filter { it.name.startsWith("photo-library-v1") || it.name == "library-thumbs" }

    private fun clearCatalog() = catalogFiles().forEach {
        check(it.deleteRecursively()) { "Cannot clear test catalog ${it.name}" }
    }

    override fun setUp() {
        super.setUp()
        originalFiles = File(instrumentation.targetContext.cacheDir, "recovery-ui-original-${System.nanoTime()}")
        check(originalFiles.mkdirs())
        val originals = catalogFiles()
        originalNames = originals.map { it.name }
        for (source in originals) check(source.copyRecursively(File(originalFiles, source.name)))
        originalPreferences = instrumentation.targetContext.getSharedPreferences("photo-settings", 0).all
            .mapValues { (_, value) -> if (value is Set<*>) value.toSet() else value }
        snapshotReady = true
        try {
            clearCatalog()
            check(instrumentation.targetContext.getSharedPreferences("photo-settings", 0).edit().clear().commit())
        } catch (failure: Throwable) {
            runCatching { restoreOriginalState() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private fun restoreOriginalState() {
        if (!snapshotReady) return
        clearCatalog()
        for (name in originalNames) {
            check(File(originalFiles, name).copyRecursively(File(filesDir, name))) {
                "Cannot restore $name; original backup retained at $originalFiles"
            }
        }
        val edit = instrumentation.targetContext.getSharedPreferences("photo-settings", 0).edit().clear()
        for ((key, value) in originalPreferences) when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported original preference $key")
        }
        check(edit.commit()) { "Cannot restore preferences; backup retained at $originalFiles" }
        snapshotReady = false
        check(originalFiles.deleteRecursively())
    }

    private fun finishEditor() {
        val a = editor ?: return
        instrumentation.runOnMainSync { if (!a.isFinishing && !a.isDestroyed) a.finish() }
        instrumentation.waitForIdleSync()
        val deadline = SystemClock.elapsedRealtime() + 30000L
        while (!a.isDestroyed && SystemClock.elapsedRealtime() < deadline) {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(30)
        }
        check(a.isDestroyed) { "Test Activity did not stop; backup retained at $originalFiles" }
        for (name in listOf("worker", "thumbExecutor", "histogramExecutor")) {
            val executor = field(a, name) as ExecutorService
            check(executor.awaitTermination((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)) {
                "Test $name did not stop; backup retained at $originalFiles"
            }
        }
        instrumentation.waitForIdleSync()
    }

    override fun tearDown() {
        try {
            finishEditor()
            restoreOriginalState()
            fixtures.forEach(File::delete)
        } finally { super.tearDown() }
    }

    private fun field(a: MainActivity, name: String): Any? = MainActivity::class.java.getDeclaredField(name).let {
        it.isAccessible = true
        it.get(a)
    }

    private fun find(view: View, tag: String): View? {
        if (view.tag == tag) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i), tag)?.let { return it }
        return null
    }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 60000L
        while (SystemClock.elapsedRealtime() < deadline) {
            instrumentation.waitForIdleSync()
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(40)
        }
        fail("Timeout: $label")
    }

    private fun startEditor(): MainActivity = activity.also { a ->
        editor = a
        waitFor("processor initialized") { field(a, "processor") != null }
    }

    private fun fixture(): Uri {
        val file = File(instrumentation.targetContext.cacheDir, "recovery-fixture-${System.nanoTime()}.png")
        instrumentation.context.assets.open("photo-mosaic.png").use { input -> file.outputStream().use { input.copyTo(it) } }
        fixtures += file
        return Uri.fromFile(file)
    }

    private fun recoveryDialog(a: MainActivity) = field(a, "libraryRecoveryDialog") as AlertDialog

    fun testDamagedLibraryRequiresVisibleRecoveryAndExplicitNewCatalog() {
        val bad = "{broken catalog".toByteArray()
        catalog.writeBytes(bad)
        val a = startEditor()
        waitFor("recovery dialog") { (field(a, "libraryRecoveryDialog") as? AlertDialog)?.isShowing == true }
        assertTrue("Do not replace unreadable data with a silent empty library", catalog.readBytes().contentEquals(bad))
        instrumentation.runOnMainSync { recoveryDialog(a).getButton(AlertDialog.BUTTON_NEGATIVE).performClick() }
        waitFor("persistent read failure header") {
            (find(a.window.decorView, "library_subtitle") as TextView).text.contains("图库读取失败")
        }
        assertTrue(catalog.readBytes().contentEquals(bad))
        assertNotNull(field(a, "libraryLoadFailure"))

        instrumentation.runOnMainSync { find(a.window.decorView, "library_subtitle")!!.performClick() }
        waitFor("reopen recovery") { recoveryDialog(a).isShowing }
        instrumentation.runOnMainSync { recoveryDialog(a).getButton(AlertDialog.BUTTON_NEUTRAL).performClick() }
        waitFor("explicit rebuild confirmation") {
            recoveryDialog(a).isShowing && recoveryDialog(a).getButton(AlertDialog.BUTTON_POSITIVE).text == "新建图库"
        }
        instrumentation.runOnMainSync { recoveryDialog(a).getButton(AlertDialog.BUTTON_POSITIVE).performClick() }
        waitFor("new catalog usable") { field(a, "libraryLoadFailure") == null }
        assertEquals(emptyList<LibraryPhoto>(), PhotoLibraryStore(instrumentation.targetContext).load())
        assertTrue("Keep original damaged bytes after explicit rebuild", catalogFiles().any {
            it.name.startsWith("photo-library-v1.corrupt-") && it.readBytes().contentEquals(bad)
        })

        val source = fixture()
        instrumentation.runOnMainSync { a.loadPhoto(source) }
        waitFor("import after rebuild") { (field(a, "libraryPhotos") as List<*>).size == 1 && field(a, "loading") == false }
        assertEquals(source.toString(), PhotoLibraryStore(instrumentation.targetContext).load().single().uriString)
        assertTrue(File(source.path!!).isFile)
    }

    fun testSaveFailureKeepsRecipeInMemoryAndHeaderCanRetry() {
        val a = startEditor()
        val source = fixture()
        instrumentation.runOnMainSync { a.loadPhoto(source) }
        waitFor("first preview") { find(a.window.decorView, "export_photo")!!.isEnabled }
        assertEquals(100, PhotoLibraryStore(instrumentation.targetContext).load().single().recipe.intensity)
        val obstruction = File(filesDir, "photo-library-v1.json.tmp")
        check(obstruction.mkdir())
        File(obstruction, "block").writeText("force temporary write failure")
        try {
            instrumentation.runOnMainSync {
                (find(a.window.decorView, "intensity_slider") as CatalogGlassSlider).progress = 137
                find(a.window.decorView, "editor_back_library")!!.performClick()
            }
            waitFor("unsaved header") {
                (find(a.window.decorView, "library_subtitle") as TextView).text.contains("尚未保存")
            }
            assertEquals(137, (field(a, "libraryPhotos") as List<LibraryPhoto>).single().recipe.intensity)
            assertEquals("Previous committed recipe survives", 100,
                PhotoLibraryStore(instrumentation.targetContext).load().single().recipe.intensity)
            assertNotNull(field(a, "librarySaveFailure"))
            obstruction.deleteRecursively()
            instrumentation.runOnMainSync { find(a.window.decorView, "library_subtitle")!!.performClick() }
            waitFor("retry saves in-memory recipe") { field(a, "librarySaveFailure") == null }
            assertEquals(137, PhotoLibraryStore(instrumentation.targetContext).load().single().recipe.intensity)
            assertTrue(File(source.path!!).isFile)
        } finally { obstruction.deleteRecursively() }
    }
}
