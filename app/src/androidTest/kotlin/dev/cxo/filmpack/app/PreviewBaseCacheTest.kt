package dev.cxo.filmpack.app

import android.graphics.Bitmap
import android.test.AndroidTestCase
import dev.cxo.filmpack.app.post.*
import dev.cxo.filmpack.core.PostProcessSettings
import java.util.concurrent.CancellationException

class PreviewBaseCacheTest : AndroidTestCase() {
    fun testDevelopmentInvalidatesFilmAndUnchangedSettingsReuseIt() {
        val source=Bitmap.createBitmap(1200,800,Bitmap.Config.ARGB_8888).apply {eraseColor(0xff987654.toInt())}
        val cache=PreviewBaseCache();var calls=0
        fun frame(interactive:Boolean,brightness:Int):Bitmap {
            val development=PostProcessSettings(brightness=brightness)
            // Mirror the product key boundary: development belongs to the film
            // base, while changing output decoration can keep that base.
            return cache.frame(Triple("photo-film",100,development),source,interactive,false,{false},
                { input -> calls++; input.copy(Bitmap.Config.ARGB_8888,true).apply {
                    eraseColor(0xff000000.toInt() or ((brightness+100)*0x010101))
                } },{it})
        }
        try {
            frame(false,0).recycle();assertEquals(1,calls)
            frame(true,0).recycle();assertEquals("Same settings reuse the finished film base",1,calls)
            val values=listOf(-60,-30,10,30,60)
            for(value in values) {
                val before=calls
                val small=frame(true,value)
                try {assertEquals(640,small.width);assertEquals(before+1,calls)} finally {small.recycle()}
            }
            val before=calls
            val final=frame(false,23)
            try {
                assertEquals(before+1,calls);assertEquals(1200,final.width)
                assertEquals(0xff7b7b7b.toInt(),final.getPixel(500,500))
            } finally {final.recycle()}
            frame(false,23).recycle();assertEquals(before+1,calls)
            val unchanged=frame(false,0)
            try {assertEquals(0xff646464.toInt(),unchanged.getPixel(500,500))} finally {unchanged.recycle()}
        } finally {cache.close();source.recycle()}
    }

    fun testBaseKeyInvalidationAndGrainGridPreserved() {
        val source=Bitmap.createBitmap(1200,800,Bitmap.Config.ARGB_8888)
        val cache=PreviewBaseCache();val dimensions=mutableListOf<Int>()
        val base:(Bitmap)->Bitmap={input -> dimensions+=input.width;input.copy(Bitmap.Config.ARGB_8888,true)}
        try {
            cache.frame(1,source,true,false,{false},base,{it}).recycle()
            assertEquals(listOf(640),dimensions)
            cache.frame(2,source,true,true,{false},base,{it}).recycle()
            assertEquals(listOf(640,1200),dimensions)
            cache.frame(2,source,false,true,{false},base,{it}).recycle()
            assertEquals(listOf(640,1200,1200),dimensions)
            cache.frame(2,source,true,true,{false},base,{it}).recycle()
            assertEquals(3,dimensions.size)
        } finally {cache.close();source.recycle()}
    }

    fun testReducedInputReusedOnlyForUnchangedSourceDuringGesture() {
        val source = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        val other = Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888)
        val cache = PreviewBaseCache()
        val inputs = mutableListOf<Bitmap>()
        fun frame(key: Int, photo: Bitmap, interactive: Boolean = true) {
            cache.frame(key, photo, interactive, false, { false }, { input ->
                inputs.add(input)
                input.copy(Bitmap.Config.ARGB_8888, true)
            }, { it }).recycle()
        }
        try {
            frame(1, source)
            frame(2, source)
            assertSame(inputs[0], inputs[1])
            source.eraseColor(android.graphics.Color.RED)
            frame(3, source)
            assertTrue(inputs[0].isRecycled)
            assertEquals(android.graphics.Color.RED, inputs[2].getPixel(0, 0))
            frame(4, other)
            assertTrue(inputs[2].isRecycled)
            frame(4, other, false)
            assertTrue(inputs[3].isRecycled)
            assertSame(other, inputs[4])
        } finally {
            cache.close()
            source.recycle()
            other.recycle()
        }
    }

    fun testCancelledComputationCannotPoisonCache() {
        val source=Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888)
        val cache=PreviewBaseCache();var cancel=false;var calls=0
        try {
            try {
                cache.frame(1,source,false,false,{cancel},{input -> calls++;cancel=true;input.copy(Bitmap.Config.ARGB_8888,true)},{it})
                fail("Cancellation required")
            } catch(expected:CancellationException) { }
            cancel=false
            cache.frame(1,source,false,false,{cancel},{input -> calls++;input.copy(Bitmap.Config.ARGB_8888,true)},{it}).recycle()
            assertEquals(2,calls)
        } finally {cache.close();source.recycle()}
    }
}
