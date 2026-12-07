package dev.cxo.filmpack.app

import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** Feedback must remain actually visible after a task stops being busy. */
class FrontendFeedbackTest : ForegroundEditorTest() {
    private lateinit var catalogBackup: File
    private var savedPreferences: Map<String, *> = emptyMap<String, Any>()
    private var originalCatalogNames = emptyList<String>()
    private var snapshotReady = false
    private var launchedEditor: MainActivity? = null

    private fun catalogFiles(): List<File> = instrumentation.targetContext.filesDir.listFiles().orEmpty()
        .filter { it.name.startsWith("photo-library-v1") || it.name == "library-thumbs" }

    private fun clearCatalog() {
        catalogFiles().forEach { check(it.deleteRecursively()) { "Cannot clear fixture catalog ${it.name}" } }
    }

    /** Save the user's files before installing an empty test catalog. The whole prefix
     * includes committed, last-good, tmp and quarantined files from recovery tests. */
    private fun snapshotCatalogAndPreferences() {
        catalogBackup = File(instrumentation.targetContext.cacheDir, "batch-ui-original-${System.nanoTime()}")
        check(catalogBackup.mkdirs())
        val originals = catalogFiles()
        originalCatalogNames = originals.map { it.name }
        for (source in originals) {
            check(source.copyRecursively(File(catalogBackup, source.name))) { "Cannot back up ${source.name}" }
        }
        savedPreferences = instrumentation.targetContext.getSharedPreferences("photo-settings", 0).all
            .mapValues { (_, value) -> if (value is Set<*>) value.toSet() else value }
        snapshotReady = true
    }

    private fun restoreCatalogAndPreferences() {
        if (!snapshotReady) return
        clearCatalog()
        val dir = instrumentation.targetContext.filesDir
        for (name in originalCatalogNames) {
            check(File(catalogBackup, name).copyRecursively(File(dir, name))) { "Cannot restore $name; backup: $catalogBackup" }
        }
        val edit = instrumentation.targetContext.getSharedPreferences("photo-settings", 0).edit().clear()
        for ((key, value) in savedPreferences) when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported saved preference type for $key")
        }
        check(edit.commit()) { "Cannot restore photo-settings; catalog backup retained: $catalogBackup" }
        snapshotReady = false
        check(catalogBackup.deleteRecursively())
    }

    private fun finishEditorAndAwaitWorkers() {
        val a = launchedEditor ?: return
        main { if (!a.isFinishing && !a.isDestroyed) a.finish() }
        instrumentation.waitForIdleSync()
        // onPause persists recipes and onDestroy cancels and closes worker resources.
        // Do not restore the user's catalog while a fixture Activity can still save it.
        val deadline = SystemClock.elapsedRealtime() + 30000L
        while (!a.isDestroyed && SystemClock.elapsedRealtime() < deadline) {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(30)
        }
        check(a.isDestroyed) { "Fixture Activity did not stop; original backup retained at $catalogBackup" }
        for (name in listOf("worker", "thumbExecutor", "histogramExecutor")) {
            val executor = field(a, name) as ExecutorService
            val remaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            check(executor.awaitTermination(remaining, TimeUnit.MILLISECONDS)) {
                "Fixture $name did not stop; original backup retained at $catalogBackup"
            }
        }
        instrumentation.waitForIdleSync()
    }

    override fun setUp() {
        super.setUp()
        snapshotCatalogAndPreferences()
        try {
            clearCatalog()
            check(instrumentation.targetContext.getSharedPreferences("photo-settings", 0).edit().clear().commit())
        } catch (failure: Throwable) {
            runCatching { restoreCatalogAndPreferences() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    override fun tearDown() {
        try {
            finishEditorAndAwaitWorkers()
            restoreCatalogAndPreferences()
        } finally {
            super.tearDown()
        }
    }

    /** Assertion failures belong to the test thread, not Android's main looper. */
    private fun main(block: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync {
            try { block() } catch (error: Throwable) { failure = error }
        }
        failure?.let { throw it }
    }

    private fun ready(): MainActivity = activity.also { a ->
        launchedEditor = a
        waitFor("initialization") { find(a.window.decorView, "choose_film")?.isEnabled == true }
    }

    private fun prepared(): MainActivity = ready().also { a ->
        main { a.loadPhoto(Uri.parse("content://dev.cxo.filmpack.app.test.photos/photo-mosaic.png")) }
        waitFor("precise preview ready") { find(a.window.decorView, "export_photo")?.isEnabled == true }
    }

    private fun field(a: MainActivity, name: String): Any? = MainActivity::class.java.getDeclaredField(name).let {
        it.isAccessible = true; it.get(a)
    }

    private fun find(view: View, tag: String): View? {
        if (view.tag == tag) return view
        if (view is ViewGroup) for (i in 0 until view.childCount)
            find(view.getChildAt(i), tag)?.let { return it }
        return null
    }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 90_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            main { ready = condition() }
            if (ready) return
            SystemClock.sleep(25)
        }
        fail(label)
    }

    private fun status(activity: MainActivity) = MainActivity::class.java.getDeclaredField("status").let {
        it.isAccessible = true
        it.get(activity) as TextView
    }

    fun testFailedImportReasonRemainsVisibleWhenIdle() {
        val activity = activity.also { launchedEditor = it }
        val root = activity.window.decorView
        waitFor("initialization") { find(root, "choose_film")?.isEnabled == true }
        val missing = File(instrumentation.targetContext.cacheDir, "feedback-missing-${System.nanoTime()}.png")
        assertFalse(missing.exists())
        main { activity.loadPhoto(Uri.fromFile(missing)) }
        waitFor("failure feedback") { status(activity).text.startsWith("无法读取照片：") }
        main {
            assertTrue("Import failure reason is hidden when loading ends", status(activity).isShown)
            assertTrue("Feedback pill hidden", requireNotNull(find(root, "editor_panel_status")).isShown)
            assertFalse("Failed import must not allow export", requireNotNull(find(root, "export_photo")).isEnabled)
        }
    }

    fun testPrecisePreviewElapsedFeedbackRemainsVisibleWhenReady() {
        val activity = activity.also { launchedEditor = it }
        val root = activity.window.decorView
        waitFor("initialization") { find(root, "choose_film")?.isEnabled == true }
        main {
            activity.loadPhoto(Uri.parse("content://dev.cxo.filmpack.app.test.photos/photo-mosaic.png"))
        }
        waitFor("precise preview ready") { find(root, "export_photo")?.isEnabled == true }
        main {
            assertTrue(status(activity).text.startsWith("预览已就绪 · "))
            assertTrue("Elapsed preview feedback is hidden when rendering ends", status(activity).isShown)
            assertTrue(requireNotNull(find(root, "editor_panel_status")).isShown)
        }
    }

    fun testStartupFailureCanBeInspectedFromLibrary() {
        val a = ready()
        val reason = "测试资源读取失败，fixture-startup-error"
        val subtitle = field(a, "librarySubtitle") as TextView
        main {
            MainActivity::class.java.getDeclaredField("startupFailure").apply { isAccessible = true }.set(a, reason)
            MainActivity::class.java.getDeclaredMethod("refreshLibraryUi").apply { isAccessible = true }.invoke(a)
            assertTrue("Startup failure entry hidden on library", subtitle.isShown)
            assertTrue(subtitle.text.contains("资源准备失败"))
            assertTrue(subtitle.performClick())
        }
        waitFor("startup failure detail dialog") {
            instrumentation.uiAutomation.rootInActiveWindow
                ?.findAccessibilityNodeInfosByText("fixture-startup-error")?.isNotEmpty() == true
        }
        val root = requireNotNull(instrumentation.uiAutomation.rootInActiveWindow)
        assertTrue(root.findAccessibilityNodeInfosByText(reason).isNotEmpty())
        assertTrue("Failure detail must offer reload", root.findAccessibilityNodeInfosByText("重新加载").isNotEmpty())
        val cancel = root.findAccessibilityNodeInfosByText("取消").firstOrNull()
        assertNotNull("Failure detail must allow dismissal", cancel)
        assertTrue(requireNotNull(cancel).performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    fun testHistogramAndIdleFeedbackDoNotOverlap() {
        val a = prepared()
        main { requireNotNull(find(a.window.decorView, "module_post")).performClick() }
        val histogram = requireNotNull(find(a.window.decorView, "editor_histogram"))
        val feedback = requireNotNull(find(a.window.decorView, "editor_panel_status"))
        waitFor("histogram and status laid out") {
            histogram.isShown && feedback.isShown && histogram.isLaidOut && feedback.isLaidOut
        }
        instrumentation.waitForIdleSync()
        main {
            val histogramRect = Rect()
            val feedbackRect = Rect()
            assertTrue("Histogram not visible within preview", histogram.getGlobalVisibleRect(histogramRect))
            assertTrue("Feedback not visible within preview", feedback.getGlobalVisibleRect(feedbackRect))
            assertFalse("Feedback obscures histogram: $feedbackRect / $histogramRect",
                Rect.intersects(histogramRect, feedbackRect))
        }
    }

    fun testFailedExportReasonRemainsVisibleAndCanRetry() {
        val a = prepared()
        val missingDirectory = File(instrumentation.targetContext.cacheDir, "missing-export-parent-${System.nanoTime()}")
        val destination = Uri.fromFile(File(missingDirectory, "cannot-create.jpg"))
        assertFalse(missingDirectory.exists())
        main {
            val export = MainActivity::class.java.declaredMethods.single { it.name == "exportPhoto" }
            export.isAccessible = true
            export.invoke(a, destination, field(a, "selectedFilm") as FilmChoice, 100, GrainSettings(), null)
        }
        waitFor("failed export reason") {
            field(a, "exporting") == false && status(a).text.startsWith("保存失败：")
        }
        main {
            assertTrue("Export failure hidden after task ends", status(a).isShown)
            assertTrue(requireNotNull(find(a.window.decorView, "editor_panel_status")).isShown)
            assertTrue("Failed export must allow retry", requireNotNull(find(a.window.decorView, "export_photo")).isEnabled)
        }
        assertFalse("Failed destination unexpectedly created", File(requireNotNull(destination.path)).exists())
    }

}
