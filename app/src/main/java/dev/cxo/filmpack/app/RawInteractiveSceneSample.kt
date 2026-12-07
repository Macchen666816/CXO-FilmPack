package dev.cxo.filmpack.app

import dev.cxo.filmpack.core.RawColorIntentEstimator
import java.util.concurrent.CancellationException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Interaction-only scene proxy. Retain four original 16-bit RGB pixels from
 * each native mean window, not an 8-bit preview or an already averaged/clipped
 * image. Development precedes averaging, just as in the precise estimator.
 * Four stratified samples approximate each window; final/export never use it.
 * At most 320 * 320 * 4 pixels (2.35 MiB of RGB16) are retained per decode.
 */
internal class RawInteractiveSceneSample private constructor(
    private val width: Int,
    private val height: Int,
    private val source: ShortArray,
) {
    fun develop(adjust: (ShortArray, ShortArray) -> Unit,
                cancelled: () -> Boolean): RawColorIntentEstimator.SampledImage {
        checkCancelled(cancelled)
        val developed = ShortArray(source.size)
        adjust(source, developed)
        val result = ShortArray(width * height * 3)
        for (pixel in 0 until width * height) {
            if (pixel % 1024 == 0) checkCancelled(cancelled)
            val from = pixel * 12
            for (c in 0..2) {
                result[pixel * 3 + c] = ((developed[from + c].toInt() + developed[from + 3 + c] +
                    developed[from + 6 + c] + developed[from + 9 + c]) / 4).toShort()
            }
        }
        checkCancelled(cancelled)
        return RawColorIntentEstimator.SampledImage(width, height, result)
    }

    companion object {
        fun capture(width: Int, height: Int, readRow: (Int, ShortArray) -> Unit,
                    cancelled: () -> Boolean): RawInteractiveSceneSample {
            val (ow, oh) = RawColorIntentEstimator.sampledDimensions(width, height)
            val xs = windows(width, ow)
            val ys = windows(height, oh)
            val row = ShortArray(width * 3)
            val pixels = ShortArray(ow * oh * 12)
            for (y in 0 until oh) {
                for (dy in 0..1) {
                    checkCancelled(cancelled)
                    readRow(stratum(ys[y * 2], ys[y * 2 + 1], dy), row)
                    for (x in 0 until ow) for (dx in 0..1) {
                        val from = stratum(xs[x * 2], xs[x * 2 + 1], dx) * 3
                        val to = ((y * ow + x) * 4 + dy * 2 + dx) * 3
                        row.copyInto(pixels, to, from, from + 3)
                    }
                }
            }
            checkCancelled(cancelled)
            return RawInteractiveSceneSample(ow, oh, pixels)
        }

        private fun stratum(start: Int, end: Int, half: Int): Int =
            (start + (end - start) * (half * 2 + 1) / 4).coerceAtMost(end - 1)

        // Same window geometry as the precise estimator. Keeping each cell's
        // spatial coverage avoids replacing its mean by one arbitrary point.
        private fun windows(source: Int, output: Int): IntArray {
            val ratio = source.toFloat() / output
            val span = ceil(ratio.toDouble()).toInt()
            val offset = (ratio * .5f).toInt() - span / 2
            return IntArray(output * 2).also { bounds ->
                for (i in 0 until output) {
                    val start = max(0, (ratio * i + .5f).toInt() + offset)
                    bounds[i * 2] = start
                    bounds[i * 2 + 1] = min(source, start + span)
                }
            }
        }

        private fun checkCancelled(cancelled: () -> Boolean) {
            if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException("RAW preview statistics cancelled")
        }
    }
}
