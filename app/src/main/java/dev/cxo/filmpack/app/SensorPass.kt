package dev.cxo.filmpack.app

import dev.cxo.filmpack.core.RawSensorToWorking

internal class SensorPass(private val reference: RawSensorToWorking, enable: Boolean) {
    private val params = if (enable && android.os.Process.is64Bit() &&
        android.os.Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a" && NativeOutputBridge.supported)
        reference.kernelParameters() else null

    fun render(input: ShortArray, output: ShortArray) {
        if (params == null || !convert(input, output, params)) reference.renderQ15(input, output)
    }

    private external fun convert(input: ShortArray, output: ShortArray, parameters: FloatArray): Boolean
}
