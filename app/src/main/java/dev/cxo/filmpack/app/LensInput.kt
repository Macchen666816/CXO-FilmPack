package dev.cxo.filmpack.app

import android.net.Uri
import dev.cxo.filmpack.app.post.PostEditingSettings
import java.util.concurrent.Executor

/** Immutable editor snapshot. Access the processor and grain store only on its owner. */
internal class LensInput(
    val worker: Executor, val engine: PhotoProcessor, val uri: Uri, val film: FilmChoice,
    val strength: Int, val post: PostEditingSettings, val grain: () -> PhotoGrainLayer?
)

data class LensRecipe(val profile: String, val aperture: Float, val x: Float, val y: Float) {
    init {
        require(aperture in .95f..8f && x in 0f..1f && y in 0f..1f)
    }
}

internal interface LensRows : AutoCloseable {
    fun read(top: Int, count: Int, dst: ShortArray)
}

internal interface LensBridge {
    fun preview(context: android.content.Context, source: android.graphics.Bitmap, input: LensInput,
                setting: LensRecipe, cancelled: () -> Boolean): android.graphics.Bitmap
    fun rows(context: android.content.Context, bitmap: android.graphics.Bitmap, setting: LensRecipe,
             w: Int, h: Int, exif: Int, rgb: Boolean, read: (Int,Int,ShortArray)->Unit,
             cancelled: () -> Boolean): LensRows
}
