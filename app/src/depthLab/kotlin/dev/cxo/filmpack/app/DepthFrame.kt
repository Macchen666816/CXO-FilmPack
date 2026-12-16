package dev.cxo.filmpack.app

import ai.onnxruntime.*
import android.content.Context
import android.graphics.Bitmap
import java.nio.FloatBuffer
import java.security.MessageDigest
import kotlin.math.*

/** Depth inference and the GPU upload are reused for all lens adjustments. */
internal class DepthFrame private constructor(
    private val w: Int, private val h: Int, private val z: FloatArray,
    private val scene: LensScene, private val gpu: LensGpu, private val cancelled: () -> Boolean
) : AutoCloseable {
    fun render(x: Float, y: Float, aperture: Float, lens: Lens, quick: Boolean): Bitmap {
        val focus = Optics.focus(z,w,h,x,y)
        val radius = Optics.radius(scene.width,scene.height,aperture)
        var result: Bitmap? = null
        gpu.render(focus,radius,lens,quick,cancelled) { result = scene.develop(it) }
        return requireNotNull(result)
    }

    override fun close() = gpu.close()

    companion object {
        fun prepare(context: Context, original: Bitmap, inputRecipe: LensInput, cancelled: () -> Boolean): DepthFrame {
            val (z,w,h) = infer(context,original,cancelled)
            val scene = LensScene(context,inputRecipe,original,cancelled)
            return DepthFrame(w,h,z,scene,scene.upload(z,w,h),cancelled)
        }
        // One full and one interactive map. A changed or recycled bitmap cannot hit the cache.
        private class Entry(bitmap: Bitmap, val map: Triple<FloatArray,Int,Int>) {
            val source = java.lang.ref.WeakReference(bitmap)
            val generation = bitmap.generationId
        }
        private val maps = arrayOfNulls<Entry>(2)
        fun infer(context: Context, original: Bitmap, cancelled: () -> Boolean): Triple<FloatArray,Int,Int> {
            if (cancelled()) throw java.util.concurrent.CancellationException()
            val slot = if (max(original.width,original.height) <= 640) 0 else 1
            synchronized(maps) {
                maps[slot]?.let {
                    if (it.source.get() === original && original.generationId == it.generation) return it.map
                }
            }
            val map = compute(context,original,cancelled)
            synchronized(maps) { maps[slot] = Entry(original,map) }
            return map
        }

        private fun compute(context: Context, original: Bitmap, cancelled: () -> Boolean): Triple<FloatArray,Int,Int> {
            val model = context.assets.open("proxy.onnx").use { it.readBytes() }
            val hash = MessageDigest.getInstance("SHA-256").digest(model).joinToString("") { "%02x".format(it) }
            check(hash == "fcf51f1b230362b28690bb9d1809bf0431f29cad20534e3f589bd7285547f20d")
            val scale = 46f / max(original.width, original.height)
            val w = max(1,(original.width*scale).roundToInt()) * 14
            val h = max(1,(original.height*scale).roundToInt()) * 14
            val n = w*h
            fun pixels(source: Bitmap): IntArray {
                val image = Bitmap.createScaledBitmap(source,w,h,true)
                val data = IntArray(n)
                image.getPixels(data,0,w,0,0,w,h)
                if (image !== source) image.recycle()
                return data
            }
            val base = pixels(original)
            val mean = floatArrayOf(.485f,.456f,.406f)
            val std = floatArrayOf(.229f,.224f,.225f)
            val input = FloatArray(3*n)
            for (i in base.indices) for (c in 0..2) {
                val shift = 16-8*c
                input[c*n+i] = (((base[i] ushr shift) and 255)/255f-mean[c])/std[c]
            }
            val z = FloatArray(n)
            val env = OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(4)
                env.createSession(model, options).use { session ->
                    OnnxTensor.createTensor(env,FloatBuffer.wrap(input),longArrayOf(1,3,h.toLong(),w.toLong())).use { tensor ->
                        session.run(mapOf("pixel_values" to tensor)).use { output ->
                            val depth = output[0] as OnnxTensor
                            check(depth.info.shape.contentEquals(longArrayOf(1,h.toLong(),w.toLong())))
                            depth.floatBuffer.get(z)
                        }
                    }
                }
            }
            check(z.all { it.isFinite() })
            val sorted = z.sortedArray()
            val low = sorted[n/50]
            val high = sorted[n-1-n/50]
            check(high > low)
            for (i in z.indices) z[i] = ((z[i]-low)/(high-low)).coerceIn(0f,1f)
            if (cancelled()) throw java.util.concurrent.CancellationException()
            return Triple(z,w,h)
        }
    }
}
