package dev.cxo.filmpack.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import dev.cxo.filmpack.app.post.PostEditingSettings
import java.io.File

/** Opt-in documentation capture from real RAW files staged by the owner. */
@Suppress("DEPRECATION")
class ReadmeRawCaptureTest : android.test.ActivityInstrumentationTestCase2<MainActivity>(MainActivity::class.java) {
    fun testDepthComparison() {
        val context = instrumentation.targetContext
        val out = File(context.getExternalFilesDir(null), "readme-depth").apply { mkdirs() }
        val source = File.createTempFile("depth-", ".RW2", context.cacheDir)
        try {
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "cat /data/local/tmp/P1176257.RW2"
            )).use { input -> source.outputStream().use { input.copyTo(it) } }
            PhotoProcessor(context).use { engine ->
                val uri = Uri.fromFile(source)
                val base = engine.decodePreview(uri, 1600)
                try {
                    val film = engine.films.single { it.token == "KodakPortra400" }
                    val lens = LensRecipe("SUMMILUX_50", 2.8f, .71f, .54f)
                    val settings = listOf("off" to null, "person" to lens, "car" to lens.copy(x = .18f, y = .7f))
                    for ((label, recipe) in settings) {
                        val frame = engine.render(base, film, {}, { false }, rawUri = uri,
                            post = PostEditingSettings(lens = recipe))
                        try {
                            File(out, "$label.png").outputStream().use {
                                check(frame.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                        } finally { frame.recycle() }
                    }
                } finally { base.recycle() }
            }
        } finally { source.delete() }
    }

    fun testCaptureDocumentationImages() {
        val editor = activity
        val context = instrumentation.targetContext
        val out = File(context.getExternalFilesDir(null), "readme-raw").apply { mkdirs() }
        for (name in listOf("P1176257.RW2", "DSC_3271.NEF", "DSC07319.ARW")) {
            val source = File(context.cacheDir, "readme-input/$name").apply { parentFile!!.mkdirs() }
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(
                "cat /data/local/tmp/$name")).use { input -> source.outputStream().use { input.copyTo(it) } }
            try {
                PhotoProcessor(context).use { engine ->
                    val uri = Uri.fromFile(source)
                    val original = engine.decodePreview(uri, 1600)
                    try {
                        fun save(bitmap: Bitmap, suffix: String) = File(out, "$name-$suffix.png").outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        save(original, "original")
                        for (token in listOf("KodakPortra400", "FujiVelvia50", "KodakTriX400")) {
                            val result = engine.render(original, engine.films.single { it.token == token }, {}, { false }, rawUri = uri)
                            try { save(result, token) } finally { result.recycle() }
                        }
                    } finally { original.recycle() }
                }
                if (name == "P1176257.RW2") {
                    instrumentation.runOnMainSync {
                        // Keep documentation fixtures and recipes out of the regular photo library.
                        val store = PhotoLibraryStore(editor, File(editor.cacheDir, "readme-library"))
                        MainActivity::class.java.getDeclaredField("libraryStore").apply { isAccessible = true }
                            .set(editor, store)
                        @Suppress("UNCHECKED_CAST")
                        val photos = MainActivity::class.java.getDeclaredField("libraryPhotos")
                            .apply { isAccessible = true }.get(editor) as MutableList<LibraryPhoto>
                        photos.clear()
                        val uri = Uri.fromFile(source)
                        photos.add(store.createEntry(uri, PhotoRecipe(filmToken = "KodakPortra400")))
                        editor.loadPhoto(uri)
                    }
                    val deadline = SystemClock.elapsedRealtime() + 120_000
                    var ready = false
                    while (!ready && SystemClock.elapsedRealtime() < deadline) {
                        instrumentation.runOnMainSync {
                            val field = MainActivity::class.java.getDeclaredField("precisePreviewReady").apply { isAccessible = true }
                            ready = field.getBoolean(editor)
                        }
                        if (!ready) SystemClock.sleep(100)
                    }
                    assertTrue("Editor preview must finish before its screenshot", ready)
                    instrumentation.runOnMainSync {
                        MainActivity::class.java.getDeclaredMethod("setEditorDrawerExpanded", Boolean::class.javaPrimitiveType)
                            .apply { isAccessible = true }.invoke(editor, true)
                    }
                    for ((module, label) in listOf(0 to "film", 2 to "post", 3 to "depth", 4 to "portrait", 5 to "crop", 6 to "ai")) {
                        if (module != 0) instrumentation.runOnMainSync {
                            MainActivity::class.java.getDeclaredMethod("onEditorTabClicked", Int::class.javaPrimitiveType)
                                .apply { isAccessible = true }.invoke(editor, module)
                        }
                        SystemClock.sleep(if (module == 0) 2500L else 800L)
                        instrumentation.waitForIdleSync()
                        val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                        try {
                            File(out, "$label.png").outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        } finally { screenshot.recycle() }
                    }
                }
            } finally { source.delete() }
        }
    }
}
