package dev.cxo.filmpack.app

import android.app.AlertDialog
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.Spinner
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** Checks actual clipped button bounds against the navigation/IME area, not just isShown. */
@Suppress("DEPRECATION")
class SheetSafetyTest : ForegroundEditorTest() {
    private lateinit var backup: File
    private var originalNames = emptyList<String>()
    private var preferences: Map<String, *> = emptyMap<String, Any>()
    private var snapshotReady = false
    private var editor: MainActivity? = null
    private val context get() = instrumentation.targetContext

    private fun catalogFiles() = context.filesDir.listFiles().orEmpty().filter {
        it.name.startsWith("photo-library-v1") || it.name == "library-thumbs"
    }
    private fun clearCatalog() = catalogFiles().forEach { check(it.deleteRecursively()) }
    private fun restore() {
        if (!snapshotReady) return
        clearCatalog()
        for (name in originalNames) check(File(backup, name).copyRecursively(File(context.filesDir, name)))
        val edit = context.getSharedPreferences("photo-settings", 0).edit().clear()
        for ((key, value) in preferences) when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported preference $key")
        }
        check(edit.commit())
        snapshotReady = false
        check(backup.deleteRecursively())
    }
    override fun setUp() {
        super.setUp()
        backup = File(context.cacheDir, "sheet-safety-original-${System.nanoTime()}")
        check(backup.mkdirs())
        val files = catalogFiles()
        originalNames = files.map { it.name }
        for (file in files) check(file.copyRecursively(File(backup, file.name)))
        preferences = context.getSharedPreferences("photo-settings", 0).all.mapValues {
            (_, value) -> if (value is Set<*>) value.toSet() else value
        }
        snapshotReady = true
        try {
            clearCatalog()
            check(context.getSharedPreferences("photo-settings", 0).edit().clear().commit())
        } catch (failure: Throwable) {
            runCatching { restore() }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }
    override fun tearDown() {
        try {
            editor?.let { a ->
                ui {
                    val ime = a.getSystemService(InputMethodManager::class.java)
                    (field(a, "exportSettingsDialog") as? AlertDialog)?.window?.decorView?.let {
                        ime.hideSoftInputFromWindow(it.windowToken, 0)
                    }
                    if (!a.isFinishing && !a.isDestroyed) a.finish()
                }
                val end = SystemClock.elapsedRealtime() + 30000
                while (!a.isDestroyed && SystemClock.elapsedRealtime() < end) {
                    instrumentation.waitForIdleSync(); SystemClock.sleep(30)
                }
                check(a.isDestroyed) { "Fixture did not stop; backup retained at $backup" }
                for (name in listOf("worker", "thumbExecutor", "histogramExecutor")) {
                    check((field(a, name) as ExecutorService).awaitTermination(
                        (end - SystemClock.elapsedRealtime()).coerceAtLeast(0), TimeUnit.MILLISECONDS)) {
                        "Fixture $name still active; backup retained at $backup"
                    }
                }
            }
            restore()
        } finally { super.tearDown() }
    }
    private fun ui(block: () -> Unit) {
        var error: Throwable? = null
        instrumentation.runOnMainSync { try { block() } catch (failure: Throwable) { error = failure } }
        error?.let { throw it }
    }
    private fun field(a: MainActivity, name: String): Any? = MainActivity::class.java.getDeclaredField(name).let {
        it.isAccessible = true; it.get(a)
    }
    private fun find(view: View, tag: String): View? {
        if (view.tag == tag) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i), tag)?.let { return it }
        return null
    }
    private fun waitFor(label: String, predicate: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 90000
        while (SystemClock.elapsedRealtime() < end) {
            instrumentation.waitForIdleSync()
            var done = false
            ui { done = predicate() }
            if (done) return
            SystemClock.sleep(60)
        }
        fail("Timeout: $label")
    }
    private fun prepared(): MainActivity = activity.also { a ->
        editor = a
        waitFor("initialization") { find(a.window.decorView, "library_import")?.isEnabled == true }
        ui { a.loadPhoto(Uri.parse("content://dev.cxo.filmpack.app.test.photos/photo-mosaic.png")) }
        waitFor("render") { find(a.window.decorView, "export_photo")?.isEnabled == true }
    }
    private fun dialog(a: MainActivity, name: String) = field(a, name) as? AlertDialog

    private fun assertSafeButton(a: MainActivity, sheet: AlertDialog, tag: String) {
        val decor = sheet.window!!.decorView
        val button = requireNotNull(find(decor, tag)) { "Missing $tag" }
        ui { button.requestRectangleOnScreen(Rect(0, 0, button.width, button.height), true) }
        instrumentation.waitForIdleSync()
        ui {
            val visible = Rect()
            assertTrue("$tag has no visible rectangle", button.getGlobalVisibleRect(visible))
            // getGlobalVisibleRect is in root-view coordinates; dialogs have a screen offset.
            val rootOffset = IntArray(2)
            button.rootView.getLocationOnScreen(rootOffset)
            visible.offset(rootOffset[0], rootOffset[1])
            val position = IntArray(2)
            button.getLocationOnScreen(position)
            val expected = Rect(position[0], position[1], position[0] + button.width, position[1] + button.height)
            assertEquals("$tag is clipped by its sheet/scroll container", expected, visible)
            val metrics = android.util.DisplayMetrics()
            a.windowManager.defaultDisplay.getRealMetrics(metrics)
            val insets = requireNotNull(decor.rootWindowInsets) { "No window insets for $tag" }
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                maxOf(insets.getInsets(WindowInsets.Type.navigationBars()).bottom,
                    insets.getInsets(WindowInsets.Type.ime()).bottom)
            } else insets.systemWindowInsetBottom
            assertTrue("$tag overlaps system navigation/keyboard: $visible bottomInset=$bottom screen=${metrics.heightPixels}",
                visible.bottom <= metrics.heightPixels - bottom)
            assertTrue("$tag is above the visible screen", visible.top >= 0)
            assertTrue("$tag is not actionable", button.isEnabled && button.isClickable && visible.height() > 0)
        }
    }

    fun testRecipeCancelCanScrollAboveNavigationBar() {
        val a = prepared()
        ui { find(a.window.decorView, "editor_recipe_menu")!!.performClick() }
        waitFor("recipe sheet") { dialog(a, "recipeMenuDialog")?.isShowing == true }
        val sheet = requireNotNull(dialog(a, "recipeMenuDialog"))
        assertSafeButton(a, sheet, "recipe_close")
        ui { find(sheet.window!!.decorView, "recipe_close")!!.performClick() }
        waitFor("recipe closed") { dialog(a, "recipeMenuDialog") == null }
    }

    fun testExportConfirmAndCancelStayReachableWithCustomSizeKeyboard() {
        val a = prepared()
        ui { find(a.window.decorView, "export_photo")!!.performClick() }
        waitFor("export sheet") { dialog(a, "exportSettingsDialog")?.isShowing == true }
        val sheet = requireNotNull(dialog(a, "exportSettingsDialog"))
        val decor = sheet.window!!.decorView
        ui { (find(decor, "export_resolution") as Spinner).setSelection(7) }
        waitFor("custom size") { find(decor, "export_custom_edge")?.visibility == View.VISIBLE }
        ui {
            val input = find(decor, "export_custom_edge") as EditText
            input.requestFocus()
            input.setText("257")
            a.getSystemService(InputMethodManager::class.java).showSoftInput(input, InputMethodManager.SHOW_FORCED)
        }
        waitFor("actual software keyboard") {
            val insets = decor.rootWindowInsets
            if (Build.VERSION.SDK_INT >= 30) insets?.isVisible(WindowInsets.Type.ime()) == true
            else {
                val frame = Rect(); decor.getWindowVisibleDisplayFrame(frame)
                val metrics = android.util.DisplayMetrics(); a.windowManager.defaultDisplay.getRealMetrics(metrics)
                frame.bottom < metrics.heightPixels * .8
            }
        }
        assertSafeButton(a, sheet, "export_confirm")
        assertSafeButton(a, sheet, "export_cancel")
        ui { find(decor, "export_cancel")!!.performClick() }
        waitFor("cancel unlocked editor") { dialog(a, "exportSettingsDialog") == null && find(a.window.decorView, "export_photo")!!.isEnabled }
    }
}
