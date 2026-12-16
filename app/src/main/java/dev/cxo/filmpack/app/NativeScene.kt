package dev.cxo.filmpack.app

import android.os.ParcelFileDescriptor
import dev.cxo.filmpack.core.PostProcessTransform
import dev.cxo.filmpack.core.RawColorIntentEstimator
import java.util.concurrent.CancellationException

internal object NativeScene {
    fun sample(width: Int, height: Int, transform: PostProcessTransform, scale: Double?,
               duplicate: () -> ParcelFileDescriptor, cancelled: () -> Boolean
    ): RawColorIntentEstimator.SampledImage? {
        if (!NativeOutputBridge.supported || !android.os.Process.is64Bit()) return null
        val (w, h) = RawColorIntentEstimator.sampledDimensions(width, height)
        val result = ShortArray(w * h * 3)
        fun checkCancelled() {
            if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException("已取消")
        }
        checkCancelled()
        val tables = transform.sceneTables(scale)
        val xs = RawColorIntentEstimator.windows(width, w)
        val ys = RawColorIntentEstimator.windows(height, h)
        val ok = duplicate().use { file ->
            compute(file.fd, width, height, xs, ys, tables.gains, tables.coordinates, tables.grid,
                result, Runnable { checkCancelled() })
        }
        checkCancelled()
        return if (ok) RawColorIntentEstimator.SampledImage(w, h, result) else null
    }

    private external fun compute(fd: Int, width: Int, height: Int, xs: IntArray, ys: IntArray,
                                 gains: ShortArray, coordinates: FloatArray, grid: FloatArray,
                                 result: ShortArray, check: Runnable): Boolean
}
