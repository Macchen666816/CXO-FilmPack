package dev.cxo.filmpack.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.view.View

/**
 * Lightweight Lightroom-style RGB + Luminance histogram overlay.
 * Computation runs off the UI thread via [compute]; rendering uses anti-aliased paths
 * over a darkroom translucent glass surface with 4 tonal-zone dividers.
 */
internal class HistogramOverlayView(context: Context) : View(context) {
    class Data(
        val r: FloatArray,
        val g: FloatArray,
        val b: FloatArray,
        val luma: FloatArray,
    )

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private var data: Data? = null

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x26D9B780
        strokeWidth = dp(0.75f)
        style = Paint.Style.STROKE
    }
    private val rFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x70E85D55; style = Paint.Style.FILL }
    private val gFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x705EC27B; style = Paint.Style.FILL }
    private val bFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x705E9CE8; style = Paint.Style.FILL }
    private val lumaFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55F2E6D4; style = Paint.Style.FILL }
    private val lumaStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCF2E6D4.toInt()
        strokeWidth = dp(1.0f)
        style = Paint.Style.STROKE
    }
    private val path = Path()

    init {
        background = EditorPalette.rounded(0x88100C0A.toInt(), dp(8f), 0x1FD9B780)
        setPadding(dp(5f).toInt(), dp(5f).toInt(), dp(5f).toInt(), dp(4f).toInt())
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setData(next: Data?) {
        data = next
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingLeft.toFloat()
        val top = paddingTop.toFloat()
        val right = (width - paddingRight).toFloat()
        val bottom = (height - paddingBottom).toFloat()
        val w = right - left
        val h = bottom - top
        if (w <= 2f || h <= 2f) return

        // 4 subtle tonal-zone dividers (Blacks / Shadows / Exposure / Highlights / Whites)
        for (i in 1..4) {
            val x = left + w * (i / 5f)
            canvas.drawLine(x, top, x, bottom, gridPaint)
        }

        val hist = data ?: return
        drawChannel(canvas, hist.b, left, top, w, h, bFill, null)
        drawChannel(canvas, hist.g, left, top, w, h, gFill, null)
        drawChannel(canvas, hist.r, left, top, w, h, rFill, null)
        drawChannel(canvas, hist.luma, left, top, w, h, lumaFill, lumaStroke)
    }

    private fun drawChannel(
        canvas: Canvas,
        bins: FloatArray,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        fill: Paint,
        stroke: Paint?,
    ) {
        val count = bins.size
        if (count < 2) return
        val bottom = top + h
        path.reset()
        path.moveTo(left, bottom)
        val step = w / (count - 1).toFloat()
        for (i in 0 until count) {
            val x = left + i * step
            val y = bottom - bins[i].coerceIn(0f, 1f) * h
            path.lineTo(x, y)
        }
        path.lineTo(left + w, bottom)
        path.close()
        canvas.drawPath(path, fill)
        if (stroke != null) {
            path.reset()
            for (i in 0 until count) {
                val x = left + i * step
                val y = bottom - bins[i].coerceIn(0f, 1f) * h
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, stroke)
        }
    }

    companion object {
        private const val BINS = 64

        /** Fast subsampled 64-bin RGB + Rec.709 luminance histogram (< 2ms on preview bitmaps). */
        fun compute(bitmap: Bitmap): Data? {
            if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
            val w = bitmap.width
            val h = bitmap.height
            val step = maxOf(1, maxOf(w, h) / 240)
            val r = IntArray(BINS)
            val g = IntArray(BINS)
            val b = IntArray(BINS)
            val luma = IntArray(BINS)
            val row = IntArray(w)
            var y = 0
            while (y < h) {
                bitmap.getPixels(row, 0, w, 0, y, w, 1)
                var x = 0
                while (x < w) {
                    val px = row[x]
                    val rv = (px shr 16) and 0xFF
                    val gv = (px shr 8) and 0xFF
                    val bv = px and 0xFF
                    val lv = ((54 * rv + 183 * gv + 19 * bv) shr 8).coerceIn(0, 255)
                    r[rv shr 2]++
                    g[gv shr 2]++
                    b[bv shr 2]++
                    luma[lv shr 2]++
                    x += step
                }
                y += step
            }
            // Ignore extreme 0 and 63 clipping spikes when normalizing so midtone shape stays readable
            var peak = 1
            for (i in 1 until BINS - 1) {
                if (r[i] > peak) peak = r[i]
                if (g[i] > peak) peak = g[i]
                if (b[i] > peak) peak = b[i]
                if (luma[i] > peak) peak = luma[i]
            }
            val inv = 1f / peak.toFloat()
            fun smooth(src: IntArray): FloatArray {
                val out = FloatArray(BINS)
                for (i in 0 until BINS) {
                    val prev = src[(i - 1).coerceAtLeast(0)]
                    val curr = src[i]
                    val next = src[(i + 1).coerceAtMost(BINS - 1)]
                    out[i] = ((prev + 2 * curr + next) * 0.25f * inv).coerceIn(0f, 1f)
                }
                return out
            }
            return Data(smooth(r), smooth(g), smooth(b), smooth(luma))
        }
    }
}
