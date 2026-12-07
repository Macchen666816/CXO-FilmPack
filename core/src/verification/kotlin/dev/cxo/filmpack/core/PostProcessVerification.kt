package dev.cxo.filmpack.core

import kotlin.math.*
import java.util.Random

/** Properties and independent analytic checks of CXO edits; no native parity claim. */
fun main() {
    val random=Random(20261105L)
    val source=IntArray(12000) {random.nextInt()}
    val unchanged=source.copyOf()
    PostProcessTransform(PostProcessSettings()).applyArgbInPlace(unchanged)
    check(source.contentEquals(unchanged)) {"Default settings must be bit exact"}
    fun one(settings:PostProcessSettings,pixel:Int):Int = intArrayOf(pixel).also {PostProcessTransform(settings).applyArgbInPlace(it)}[0]
    fun red(pixel:Int)=pixel ushr 16 and 255
    fun green(pixel:Int)=pixel ushr 8 and 255
    fun blue(pixel:Int)=pixel and 255
    fun referenceExposure(code:Int,ev:Double):Int {
        val srgb=code/255.0
        val linear=if(srgb<=.04045) srgb/12.92 else ((srgb+.055)/1.055).pow(2.4)
        val value=(linear*2.0.pow(ev)).coerceIn(0.0,1.0)
        return ((if(value<=.0031308) value*12.92 else 1.055*value.pow(1.0/2.4)-.055)*255.0).roundToInt()
    }
    for(ev in listOf(-3f,-1f,.5f,1f,3f)) {
        val transform=PostProcessTransform(PostProcessSettings(exposureEv=ev))
        val grey=IntArray(256) {0xff000000.toInt() or (it*0x010101)}
        transform.applyArgbInPlace(grey)
        for(code in 0..255) {
            // Baked-LUT interpolation, especially at highlight clipping, is
            // deliberately bounded rather than called a direct formula match.
            check(abs(red(grey[code])-referenceExposure(code,ev.toDouble()))<=5)
            check(red(grey[code])==green(grey[code]) && green(grey[code])==blue(grey[code]))
            if(code>0) check(red(grey[code])>=red(grey[code-1]))
        }
    }
    check(one(PostProcessSettings(hue=120),0xffff0000.toInt())==0xff00ff00.toInt())
    check(one(PostProcessSettings(hue=-120),0xffff0000.toInt())==0xff0000ff.toInt())
    val grey=one(PostProcessSettings(saturation=-100),0xffff0000.toInt())
    check(abs(red(grey)-128)<=1 && red(grey)==green(grey) && green(grey)==blue(grey))
    val warm=one(PostProcessSettings(temperature=100),0xff808080.toInt())
    check(red(warm)>blue(warm))
    check(red(one(PostProcessSettings(brightness=80),0xff808080.toInt()))>128)
    check(red(one(PostProcessSettings(brightness=-80),0xff808080.toInt()))<128)
    val positiveContrast=PostProcessSettings(contrast=80)
    check(red(one(positiveContrast,0xff404040.toInt()))<64)
    check(red(one(positiveContrast,0xffc0c0c0.toInt()))>192)
    for(settings in listOf(PostProcessSettings(contrast=100),PostProcessSettings(contrast=-100)) +
        ToneCurvePreset.entries.map { PostProcessSettings(curve=it) }) {
        val ramp=IntArray(256) {0xff000000.toInt() or it*0x010101}
        PostProcessTransform(settings).applyArgbInPlace(ramp)
        for(i in 1..255) check(red(ramp[i])>=red(ramp[i-1])) {"Contrast/curve reversed the neutral ramp"}
    }
    val variants=listOf(
        PostProcessSettings(exposureEv=3f,brightness=100,contrast=100,temperature=-100,tint=100,hue=180,saturation=100,vibrance=100,highlights=100,shadows=-100,whites=-100,blacks=100,curve=ToneCurvePreset.MATTE),
        PostProcessSettings(exposureEv=-3f,brightness=-100,contrast=-100,temperature=100,tint=-100,hue=-180,saturation=-100,vibrance=-100,highlights=-100,shadows=100,whites=100,blacks=-100,curve=ToneCurvePreset.STRONG_CONTRAST),
        PostProcessSettings(curve=ToneCurvePreset.SOFT_CONTRAST),
    )
    for(settings in variants) {
        val transform=PostProcessTransform(settings);val whole=source.copyOf()
        transform.applyArgbInPlace(whole)
        for(i in source.indices) check((whole[i] ushr 24)==(source[i] ushr 24))
        val split=source.copyOfRange(0,147);transform.applyArgbInPlace(split)
        check(split.contentEquals(whole.copyOfRange(0,147))) {"Row/chunk processing changed the result"}
        val partial=source.copyOf();transform.applyArgbInPlace(partial,147)
        check(partial.copyOfRange(147,partial.size).contentEquals(source.copyOfRange(147,source.size)))
        check(partial.copyOfRange(0,147).contentEquals(split))
    }
    // The film input APIs must preserve their native carrier precision. A hidden
    // ARGB intermediate collapses these ramps to far fewer distinct codes.
    val rgb16=ShortArray(6000) {random.nextInt(65536).toShort()}
    val linear15=ShortArray(6000) {random.nextInt(32768).toShort()}
    val identity=PostProcessTransform(PostProcessSettings())
    val rgbIdentity=rgb16.copyOf();identity.applyRgb16InPlace(rgbIdentity)
    val rawIdentity=linear15.copyOf();identity.applyLinearQ15InPlace(rawIdentity)
    check(rgb16.contentEquals(rgbIdentity)) {"RGB16 identity changed unsigned carrier bits"}
    check(linear15.contentEquals(rawIdentity)) {"Linear Q15 identity changed RAW values"}
    val negativeExposure=PostProcessTransform(PostProcessSettings(exposureEv=-2f))
    val highRamp=ShortArray(2048*3) {(25000+it/3).toShort()}
    negativeExposure.applyLinearQ15InPlace(highRamp)
    check(highRamp.toList().distinct().size>400) {"RAW edit lost precision through an 8-bit intermediate"}
    for(i in highRamp.indices step 3) {
        check(abs(highRamp[i].toInt()-(25000+i/3)/4.0)<25) {"Linear RAW exposure must precede film encoding"}
        check(highRamp[i]==highRamp[i+1] && highRamp[i+1]==highRamp[i+2])
    }
    // A deliberately clipping synthetic film makes the node-order regression
    // observable without relying on recovered film assets or its own renderer.
    // Both paths start with identical, still-distinct RAW highlight samples.
    fun clippingFilm(input:ShortArray):ShortArray = ShortArray(input.size) {i ->
        (input[i].toInt()*2).coerceIn(0,32767).toShort()
    }
    val highlights=ShortArray(2048*3) {(25000+it/3).toShort()}
    val filmThenExposure=clippingFilm(highlights)
    negativeExposure.applyLinearQ15InPlace(filmThenExposure)
    val exposureThenFilm=highlights.copyOf()
    negativeExposure.applyLinearQ15InPlace(exposureThenFilm)
    val preserved=clippingFilm(exposureThenFilm)
    check(filmThenExposure.toList().distinct().size==1) {"Counterexample must clip away highlight differences first"}
    check(preserved.toList().distinct().size>400) {"Pre-film negative exposure must preserve available RAW highlight gradation"}
    check(!preserved.contentEquals(filmThenExposure)) {"Development was incorrectly treated as interchangeable with film"}
    val rgbRamp=ShortArray(2048*3) {(30000+it/3).toShort()}
    negativeExposure.applyRgb16InPlace(rgbRamp)
    check(rgbRamp.map {it.toInt() and 65535}.distinct().size>400) {"RGB16 edit was quantized to ARGB"}
    // Independent sRGB exposure formula at values on both sides of the toe.
    for(code in listOf(0,100,1000,3000,12000,32768,60000,65535)) {
        val v=ShortArray(3) {code.toShort()};negativeExposure.applyRgb16InPlace(v)
        val x=code/65535.0
        val lin=if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4)
        val adjusted=lin/4.0
        val encoded=if(adjusted<=.0031308)adjusted*12.92 else 1.055*adjusted.pow(1.0/2.4)-.055
        check(abs((v[0].toInt() and 65535)-encoded*65535)<64) {"RGB16 exposure did not use encoded sRGB input"}
    }
    for(settings in variants) {
        val t=PostProcessTransform(settings)
        fun verifyChunks(input:ShortArray, apply:(ShortArray)->Unit) {
            val whole=input.copyOf();apply(whole)
            val head=input.copyOfRange(0,147);val tail=input.copyOfRange(147,input.size)
            apply(head);apply(tail)
            check((head+tail).contentEquals(whole)) {"16-bit editing depends on chunk boundaries"}
        }
        verifyChunks(rgb16,t::applyRgb16InPlace)
        verifyChunks(linear15,t::applyLinearQ15InPlace)
    }
    // Decode carriers can represent scene-linear units above one. Restore the
    // scale and apply exposure before Q15 clipping; no bounded intermediate.
    fun scaledReference(input:ShortArray,scale:Double,settings:PostProcessSettings):ShortArray {
        val warmth=settings.temperature/100.0;val tint=settings.tint/100.0
        val wb=doubleArrayOf(2.0.pow(.45*warmth+.15*tint),2.0.pow(-.30*tint),2.0.pow(-.45*warmth+.15*tint))
        val norm=.2126*wb[0]+.7152*wb[1]+.0722*wb[2]
        return ShortArray(input.size) {i ->
            val linear=(input[i].toInt() and 65535)*scale*2.0.pow(settings.exposureEv.toDouble())*wb[i%3]/norm
            Math.rint(linear.coerceIn(0.0,1.0)*32767.0).toInt().toShort()
        }
    }
    // Frozen pre-lookup scalar implementation, including its multiplication
    // association and ties-to-even rounding. Unlike the analytic check above,
    // this must match bit-for-bit even at rounding and floating-point extremes.
    fun scalarScaledReference(input:ShortArray,scale:Double,settings:PostProcessSettings):ShortArray {
        val warmth=settings.temperature/100.0;val tint=settings.tint/100.0
        val wb=doubleArrayOf(2.0.pow(.45*warmth+.15*tint),2.0.pow(-.30*tint),2.0.pow(-.45*warmth+.15*tint))
        val norm=.2126*wb[0]+.7152*wb[1]+.0722*wb[2]
        val gains=DoubleArray(3) {2.0.pow(settings.exposureEv.toDouble())*wb[it]/norm}
        val q15Scale=scale*32767.0
        return ShortArray(input.size) { i ->
            val value=(input[i].toInt() and 65535)*q15Scale*gains[i%3]
            Math.rint(value.coerceIn(0.0,32767.0)).toInt().toShort()
        }
    }
    val allCarriers=ShortArray(65536*3) {(it/3).toShort()}
    val lookupScales=listOf(Double.MIN_VALUE,1e-300,1.0/65535.0,3.25/65535.0,
        .5/32767.0,1e-3,1.0,Double.MAX_VALUE)
    val lookupSettings=listOf(PostProcessSettings(),
        PostProcessSettings(exposureEv=-3f,temperature=-100,tint=100),
        PostProcessSettings(exposureEv=3f,temperature=100,tint=-100),
        PostProcessSettings(exposureEv=-.37f,temperature=17,tint=-46))
    for(settings in lookupSettings) {
        val transform=PostProcessTransform.cached(settings)
        for(scale in lookupScales+lookupScales.reversed()) {
            val expected=scalarScaledReference(allCarriers,scale,settings)
            val actual=ShortArray(allCarriers.size)
            transform.applyScaledLinearRgb16ToQ15(allCarriers,actual,scale)
            check(expected.contentEquals(actual)) {"RAW lookup differs from scalar for settings=$settings scale=$scale"}
            val inPlace=allCarriers.copyOf()
            transform.applyScaledLinearRgb16ToQ15(inPlace,inPlace,scale)
            check(expected.contentEquals(inPlace)) {"RAW lookup fails all-code in-place conversion"}
        }
    }
    val carrier=ShortArray(6000) {random.nextInt(65536).toShort()}
    val sourceCopy=carrier.copyOf()
    val sourceScale=3.25/65535.0
    for(settings in listOf(PostProcessSettings(),PostProcessSettings(exposureEv=-2f),
        PostProcessSettings(exposureEv=-1.3f,temperature=47,tint=-23))) {
        val transform=PostProcessTransform(settings)
        val expected=scaledReference(carrier,sourceScale,settings)
        val actual=ShortArray(carrier.size)
        transform.applyScaledLinearRgb16ToQ15(carrier,actual,sourceScale)
        check(expected.contentEquals(actual)) {"Scaled RAW EV/WB formula was applied twice or after clipping"}
        check(carrier.contentEquals(sourceCopy)) {"Scaled RAW conversion mutated the decoded cache"}
        val inPlace=carrier.copyOf();transform.applyScaledLinearRgb16ToQ15(inPlace,inPlace,sourceScale)
        check(inPlace.contentEquals(actual)) {"Scaled RAW conversion fails in-place"}
        val head=carrier.copyOfRange(0,147);val tail=carrier.copyOfRange(147,carrier.size)
        val first=ShortArray(head.size);val second=ShortArray(tail.size)
        transform.applyScaledLinearRgb16ToQ15(head,first,sourceScale)
        transform.applyScaledLinearRgb16ToQ15(tail,second,sourceScale)
        check((first+second).contentEquals(actual)) {"Scaled RAW conversion depends on chunk boundaries"}
    }
    // The complete upper half of this unsigned carrier is >1.0 before EV.
    val overWhite=ShortArray(4096*3) {(40000+it/3).toShort()}
    val retained=ShortArray(overWhite.size)
    negativeExposure.applyScaledLinearRgb16ToQ15(overWhite,retained,2.0/65535.0)
    check(retained.toList().distinct().size>1000) {"Negative EV discarded decoder headroom before processing"}
    val clipped=ShortArray(overWhite.size) {32767}
    negativeExposure.applyLinearQ15InPlace(clipped)
    check(clipped.toList().distinct().size==1)
    check(!clipped.contentEquals(retained)) {"Headroom conversion collapsed to clip-then-edit"}
    // Residual controls execute once after direct EV/WB, never through a second
    // EV/WB-bearing LUT. Compare to an explicit stage composition.
    val combined=PostProcessSettings(exposureEv=-1.1f,temperature=20,tint=-15,contrast=25,hue=12,saturation=-10)
    val expectedCombined=scaledReference(carrier,sourceScale,combined)
    PostProcessTransform(combined.copy(exposureEv=0f,temperature=0,tint=0)).applyLinearQ15InPlace(expectedCombined)
    val actualCombined=ShortArray(carrier.size)
    PostProcessTransform(combined).applyScaledLinearRgb16ToQ15(carrier,actualCombined,sourceScale)
    check(expectedCombined.contentEquals(actualCombined)) {"Residual tone/color stage doubled exposure or relative WB"}
    // Retained transforms may be used by statistics, preview and export at the
    // same time. Cache churn and independent source buffers must not affect the
    // numerical result, or share writable per-call scratch between callers.
    val cachedSettings = listOf(combined, combined.copy(exposureEv = -2f),
        combined.copy(temperature = -31), combined.copy(tint = 42),
        combined.copy(brightness = 37), combined.copy(hue = -76))
    val pool = java.util.concurrent.Executors.newFixedThreadPool(3)
    try {
        val gainSettings=lookupSettings.last()
        val sharedGains=PostProcessTransform.cached(gainSettings)
        val mixedScales=lookupScales.map { scale ->
            val expected=scalarScaledReference(allCarriers,scale,gainSettings)
            pool.submit<Boolean> {
                val actual=ShortArray(allCarriers.size)
                repeat(2) { sharedGains.applyScaledLinearRgb16ToQ15(allCarriers,actual,scale) }
                actual.contentEquals(expected)
            }
        }
        check(mixedScales.all { it.get() }) {"Concurrent RAW sources shared another source's gain table"}
        val jobs = cachedSettings.map { settings ->
            val expectedLinear = linear15.copyOf().also { PostProcessTransform(settings).applyLinearQ15InPlace(it) }
            val expectedScaled = scaledReference(carrier, sourceScale, settings)
            PostProcessTransform(settings.copy(exposureEv=0f,temperature=0,tint=0)).applyLinearQ15InPlace(expectedScaled)
            val shared = PostProcessTransform.cached(settings)
            (0..2).map {
                pool.submit<Boolean> {
                    val actualLinear = linear15.copyOf()
                    shared.applyLinearQ15InPlace(actualLinear)
                    val actualScaled = ShortArray(carrier.size)
                    shared.applyScaledLinearRgb16ToQ15(carrier, actualScaled, sourceScale)
                    actualLinear.contentEquals(expectedLinear) && actualScaled.contentEquals(expectedScaled)
                }
            }
        }.flatten()
        check(jobs.all { it.get() }) {"Shared development transform changed pixels after cache churn or concurrent use"}
    } finally { pool.shutdownNow() }
    val normalizationSource=ShortArray(6000) {random.nextInt(65536).toShort()}
    val legacyNormalized=ShortArray(normalizationSource.size)
    val fusedNormalized=ShortArray(normalizationSource.size)
    for((maximum,bits) in listOf(3823 to 12,15383 to 14,65535 to 16)) {
        RawCameraNormalization.render(normalizationSource,legacyNormalized,maximum,bits)
        identity.applyScaledLinearRgb16ToQ15(normalizationSource,fusedNormalized,RawCameraNormalization.scale(maximum,bits))
        check(legacyNormalized.contentEquals(fusedNormalized)) {"Neutral legacy normalization changed without decoder headroom"}
    }
    check(runCatching {identity.applyScaledLinearRgb16ToQ15(ShortArray(3),ShortArray(3),Double.NaN)}.isFailure)
    check(runCatching {identity.applyScaledLinearRgb16ToQ15(ShortArray(3),ShortArray(3),0.0)}.isFailure)
    check(runCatching {PostProcessSettings(exposureEv=Float.NaN)}.isFailure)
    check(runCatching {PostProcessSettings(saturation=101)}.isFailure)
    check(runCatching {PostProcessTransform(PostProcessSettings()).applyArgbInPlace(IntArray(1),2)}.isFailure)
    println("CXO postprocess verification passed: identity, independent exposure, hue, saturation, direction, alpha, native RGB16/Q15 precision, chunk consistency, bounds")
}
