package dev.cxo.filmpack.app

import android.content.Context
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import kotlin.math.*

internal object LensPort : LensBridge {
    override fun preview(context: Context, source: Bitmap, input: LensInput, setting: LensRecipe,
                         cancelled: () -> Boolean): Bitmap =
        DepthFrame.prepare(context,source,input,cancelled).use {
            it.render(setting.x,setting.y,setting.aperture,Lens.valueOf(setting.profile),false)
        }

    override fun rows(context: Context, bitmap: Bitmap, setting: LensRecipe,
                      w: Int, h: Int, exif: Int, rgb: Boolean, read: (Int,Int,ShortArray)->Unit,
                      cancelled: () -> Boolean): LensRows =
        StripeReader(DepthFrame.infer(context,bitmap,cancelled),setting,w,h,exif,rgb,read,cancelled)
}

internal class StripeReader(
    depth: Triple<FloatArray,Int,Int>, recipe: LensRecipe, val w:Int, val h:Int,
    val exif:Int, val rgb:Boolean, val source:(Int,Int,ShortArray)->Unit, val cancelled:()->Boolean
) : LensRows {
    private val z = depth.first
    private val zw = depth.second
    private val zh = depth.third
    private val focus = Optics.focus(z,zw,zh,recipe.x,recipe.y)
    private val lens = Lens.valueOf(recipe.profile)
    private val radius = Optics.radius(w,h,recipe.aperture)
    // Tangential stretch reaches 1.42x before bilinear sampling.
    private val pad = ceil(radius*1.42f).toInt()+2
    private val rows = min(256, max(32,1_300_000/w))
    private val total = rows+pad*2
    private val bytes = ByteBuffer.allocateDirect(w*total*16).order(ByteOrder.nativeOrder())
    private val floats = bytes.asFloatBuffer()
    private val strip = ShortArray(w*rows*3)
    private val line = ShortArray(w*3)
    private var gpu: LensGpu? = null
    private var start = -rows
    private val decode = if (!rgb) null else FloatArray(256) {
        val s = it/255f
        if (s <= .04045f) s/12.92f else ((s+.055f)/1.055f).pow(2.4f)
    }
    private val encode = if (!rgb) null else ShortArray(65536) {
        val s = it/65535f
        ((if (s<=.0031308f) 12.92f*s else 1.055f*s.pow(1f/2.4f)-.055f)*65535).roundToInt().toShort()
    }
    private fun fill(top:Int) {
        val n=min(rows,h-top)
        floats.clear()
        for (i in 0 until n+2*pad) {
            if (cancelled()) throw CancellationException()
            val y=(top+i-pad).coerceIn(0,h-1)
            source(y,1,line)
            val v=(y+.5f)/h
            val b=if(exif in listOf(3,4,6,7)) 1f-v else v
            for (x in 0 until w) {
                for (c in 0..2) {
                    val code=line[x*3+c].toInt() and 65535
                    floats.put(decode?.get(code/257) ?: (code/65535f))
                }
                val u=(x+.5f)/w
                val a=if(exif==2 || exif==3 || exif==7 || exif==8) 1f-u else u
                floats.put(if(exif>=5) Optics.sample(z,zw,zh,b,a) else Optics.sample(z,zw,zh,a,b))
            }
        }
        val existing=gpu
        val device=existing ?: LensGpu.create(w,total,bytes).also { gpu=it }
        device.render(focus,radius,lens,false,cancelled,top,h,pad,n,if(existing==null) null else bytes,exif) {
            for (i in 0 until w*n) {
                for(c in 0..2) {
                    val code=it.get()
                    strip[i*3+c]=encode?.get(code.toInt() and 65535) ?: code
                }
                it.get()
            }
        }
        start=top
    }
    override fun read(top:Int,count:Int,dst:ShortArray) {
        var y=top
        while(y<top+count) {
            if(y !in start until start+rows) fill(y)
            val n=min(top+count-y,start+rows-y)
            strip.copyInto(dst,(y-top)*w*3,(y-start)*w*3,(y-start+n)*w*3)
            y+=n
        }
    }
    override fun close() { gpu?.close() }
}
