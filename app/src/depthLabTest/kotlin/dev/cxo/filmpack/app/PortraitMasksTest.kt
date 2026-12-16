package dev.cxo.filmpack.app
class PortraitMasksTest : junit.framework.TestCase() {
    fun testMasks() {
        fun u8Array(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        fun assertInvalidArgument(block: () -> Unit) {
            var threw = false
            try {
                block()
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            check(threw) { "Expected IllegalArgumentException" }
        }

        // Resample identity & defensive copy with unsigned values > 127
        val identitySrc = u8Array(0, 127, 128, 255)
        val identityOut = PortraitMasks.resample(identitySrc, 2, 2, 2, 2)
        check(identityOut.contentEquals(identitySrc))
        check(identityOut !== identitySrc)

        // Resample half-away-from-zero rounding and unsigned values
        check(
            PortraitMasks.resample(u8Array(0, 1), 2, 1, 3, 1).contentEquals(u8Array(0, 1, 1))
        )
        check(
            PortraitMasks.resample(u8Array(2, 3), 2, 1, 3, 1).contentEquals(u8Array(2, 3, 3))
        )
        check(
            PortraitMasks.resample(u8Array(200, 255), 2, 1, 3, 1).contentEquals(u8Array(200, 228, 255))
        )
        check(
            PortraitMasks.resample(u8Array(254, 255), 2, 1, 3, 1).contentEquals(u8Array(254, 255, 255))
        )

        // Resample 2D bilinear upsampling & downsampling & 1x1 boundaries
        check(
            PortraitMasks.resample(u8Array(0, 255, 255, 0), 2, 2, 3, 3)
                .contentEquals(u8Array(0, 128, 255, 128, 128, 128, 255, 128, 0))
        )
        check(
            PortraitMasks.resample(u8Array(200), 1, 1, 2, 2)
                .contentEquals(u8Array(200, 200, 200, 200))
        )
        check(
            PortraitMasks.resample(u8Array(180, 190, 200, 210), 2, 2, 1, 1)
                .contentEquals(u8Array(180))
        )
        check(
            PortraitMasks.resample(u8Array(10, 20, 30, 40, 50, 60, 70, 80, 90), 3, 3, 2, 2)
                .contentEquals(u8Array(10, 30, 70, 90))
        )

        // Blur no-op guards (r < 1, w <= 1, h <= 1) & defensive copy
        val noopSrc = u8Array(128, 200, 255, 0)
        val noopOut = PortraitMasks.blur(noopSrc, 2, 2, 0)
        check(noopOut.contentEquals(noopSrc))
        check(noopOut !== noopSrc)
        check(PortraitMasks.blur(noopSrc, 2, 2, -2).contentEquals(noopSrc))
        check(PortraitMasks.blur(u8Array(200, 100), 1, 2, 2).contentEquals(u8Array(200, 100)))
        check(PortraitMasks.blur(u8Array(200, 100), 2, 1, 2).contentEquals(u8Array(200, 100)))

        // Blur constant high-byte plane remains constant
        val const255 = ByteArray(9) { 255.toByte() }
        check(PortraitMasks.blur(const255, 3, 3, 1).contentEquals(const255))
        val const200 = ByteArray(9) { 200.toByte() }
        check(PortraitMasks.blur(const200, 3, 3, 2).contentEquals(const200))

        // Blur 2-pass impulse with edge clamping and integer truncation
        val impulse = u8Array(255, 0, 0, 0, 0, 0, 0, 0, 0)
        check(
            PortraitMasks.blur(impulse, 3, 3, 1)
                .contentEquals(u8Array(113, 56, 0, 56, 28, 0, 0, 0, 0))
        )

        // Blur with radius larger than dimensions
        check(
            PortraitMasks.blur(u8Array(200, 100, 100, 200), 2, 2, 3)
                .contentEquals(u8Array(150, 148, 148, 150))
        )

        // Size validation
        assertInvalidArgument { PortraitMasks.resample(ByteArray(3), 2, 2, 2, 2) }
        assertInvalidArgument { PortraitMasks.resample(ByteArray(5), 2, 2, 2, 2) }
        assertInvalidArgument { PortraitMasks.resample(ByteArray(0), 0, 2, 2, 2) }
        assertInvalidArgument { PortraitMasks.resample(ByteArray(0), 2, 0, 2, 2) }
        assertInvalidArgument { PortraitMasks.resample(ByteArray(4), 2, 2, 0, 2) }
        assertInvalidArgument { PortraitMasks.resample(ByteArray(4), 2, 2, 2, 0) }
        assertInvalidArgument { PortraitMasks.resample(ByteArray(4), 2, 2, 65536, 65536) }
        assertInvalidArgument { PortraitMasks.blur(ByteArray(3), 2, 2, 1) }
        assertInvalidArgument { PortraitMasks.blur(ByteArray(5), 2, 2, 1) }
        assertInvalidArgument { PortraitMasks.blur(ByteArray(0), 0, 2, 1) }
        assertInvalidArgument { PortraitMasks.blur(ByteArray(0), 2, -1, 1) }
    }
}
