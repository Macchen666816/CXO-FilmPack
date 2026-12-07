package dev.cxo.filmpack.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import dev.cxo.filmpack.app.LibraryPhoto

/** Square grid cell styled for the warm darkroom palette with RAW / Edited badges and multi-select ring. */
internal class LibraryPhotoTile(context: Context) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private fun dp(n: Int) = (n * d + .5f).toInt()

    val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(0xFF1A1410.toInt())
    }
    private val selectionOverlay = View(context).apply {
        setBackgroundColor(0x40000000)
        visibility = GONE
    }
    private val rawBadge = TextView(context).apply {
        text = "RAW"
        textSize = 9f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(EditorPalette.accent)
        background = EditorPalette.rounded(0xCC241B16.toInt(), dp(6).toFloat(), 0x55D9B780)
        setPadding(dp(5), dp(2), dp(5), dp(2))
        visibility = GONE
    }
    private val editedBadge = TextView(context).apply {
        textSize = 9f
        setTextColor(EditorPalette.text)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        background = EditorPalette.rounded(0xCC241B16.toInt(), dp(6).toFloat(), 0x44D9B780)
        setPadding(dp(5), dp(2), dp(5), dp(2))
        visibility = GONE
    }
    private val checkCircle = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        visibility = GONE
    }
    private val borderFrame = View(context).apply {
        visibility = GONE
    }

    init {
        background = EditorPalette.rounded(0xFF1A1410.toInt(), dp(10).toFloat())
        clipToOutline = true
        addView(image, LayoutParams(-1, -1))
        addView(selectionOverlay, LayoutParams(-1, -1))
        addView(rawBadge, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(6), dp(6), dp(6), dp(6))
        })
        addView(editedBadge, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(6), dp(6), dp(6), dp(6))
        })
        addView(checkCircle, LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply {
            setMargins(dp(6), dp(6), dp(6), dp(6))
        })
        addView(borderFrame, LayoutParams(-1, -1))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Keep every tile a crisp 1:1 square like Lightroom Mobile's grid.
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }

    fun bind(
        photo: LibraryPhoto,
        thumb: Bitmap?,
        filmShortName: String?,
        multiSelect: Boolean,
        selected: Boolean,
    ) {
        tag = "library_tile_${photo.id}"
        contentDescription = photo.displayName
        image.setImageBitmap(thumb)
        rawBadge.visibility = if (photo.isRaw) VISIBLE else GONE
        if (photo.edited) {
            editedBadge.text = "● ${filmShortName ?: "已调色"}"
            editedBadge.visibility = VISIBLE
        } else {
            editedBadge.visibility = GONE
        }
        if (multiSelect) {
            checkCircle.visibility = VISIBLE
            if (selected) {
                checkCircle.text = "✓"
                checkCircle.setTextColor(EditorPalette.background)
                checkCircle.background = EditorPalette.rounded(EditorPalette.accent, dp(12).toFloat())
                selectionOverlay.visibility = VISIBLE
                borderFrame.background = EditorPalette.rounded(Color.TRANSPARENT, dp(10).toFloat(), EditorPalette.accent).apply {
                    setStroke(dp(2), EditorPalette.accent)
                }
                borderFrame.visibility = VISIBLE
            } else {
                checkCircle.text = ""
                checkCircle.background = EditorPalette.rounded(0x66000000, dp(12).toFloat(), 0xCCF2E6D4.toInt()).apply {
                    setStroke(dp(1), 0xCCF2E6D4.toInt())
                }
                selectionOverlay.visibility = GONE
                borderFrame.visibility = GONE
            }
        } else {
            checkCircle.visibility = GONE
            selectionOverlay.visibility = GONE
            borderFrame.visibility = GONE
        }
    }
}

/** Adapter for Lightroom-style square photo grid. */
internal class LibraryGridAdapter(
    private val context: Context,
    private val photosProvider: () -> List<LibraryPhoto>,
    private val thumbProvider: (LibraryPhoto) -> Bitmap?,
    private val filmNameProvider: (String) -> String?,
    private val multiSelectProvider: () -> Boolean,
    private val selectedIdsProvider: () -> Set<String>,
) : BaseAdapter() {
    override fun getCount(): Int = photosProvider().size
    override fun getItem(position: Int): LibraryPhoto = photosProvider()[position]
    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val tile = (convertView as? LibraryPhotoTile) ?: LibraryPhotoTile(context)
        val photo = photosProvider()[position]
        val thumb = thumbProvider(photo)
        val filmName = filmNameProvider(photo.recipe.filmToken)
        tile.bind(
            photo = photo,
            thumb = thumb,
            filmShortName = filmName,
            multiSelect = multiSelectProvider(),
            selected = photo.id in selectedIdsProvider(),
        )
        return tile
    }
}

/** Compact filmstrip cell shown in the Editor when multiple photos exist in the library. */
internal class EditorFilmstripTile(context: Context) : FrameLayout(context) {
    private val d = resources.displayMetrics.density
    private fun dp(n: Int) = (n * d + .5f).toInt()

    val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(0xFF1A1410.toInt())
    }
    private val editedDot = View(context).apply {
        background = EditorPalette.rounded(EditorPalette.accent, dp(3).toFloat())
        visibility = GONE
    }
    private val border = View(context)

    init {
        background = EditorPalette.rounded(0xFF1A1410.toInt(), dp(7).toFloat())
        clipToOutline = true
        addView(image, LayoutParams(-1, -1))
        addView(editedDot, LayoutParams(dp(5), dp(5), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(dp(3), dp(3), dp(3), dp(3))
        })
        addView(border, LayoutParams(-1, -1))
    }

    fun bind(photo: LibraryPhoto, thumb: Bitmap?, active: Boolean) {
        tag = "filmstrip_tile_${photo.id}"
        contentDescription = photo.displayName
        image.setImageBitmap(thumb)
        editedDot.visibility = if (photo.edited) VISIBLE else GONE
        border.background = if (active) {
            EditorPalette.rounded(Color.TRANSPARENT, dp(7).toFloat(), EditorPalette.accent).apply {
                setStroke(dp(2), EditorPalette.accent)
            }
        } else null
        alpha = if (active) 1f else 0.72f
    }
}
