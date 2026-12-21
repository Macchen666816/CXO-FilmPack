package dev.cxo.filmpack.app

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.test.InstrumentationTestCase
import android.test.InstrumentationTestRunner
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Opt-in. Each measurement decodes a new carrier, excluding input staging and hashing. */
@Suppress("DEPRECATION")
class RawDecodeBenchmarkTest : InstrumentationTestCase() {
    fun testDecode() {
        val args = (instrumentation as InstrumentationTestRunner).arguments
        val name = args.getString("rawFixture") ?: return
        require(name.matches(Regex("[A-Za-z0-9_-]+[.][A-Za-z0-9]+")))
        val rounds = (args.getString("rawRounds") ?: "3").toInt()
        require(rounds in 1..20)
        val originalOnly = args.getString("rawOriginalCopy") == "true"
        val expectParallel = args.getString("rawOpenMp")?.toBooleanStrict()
        val cache = instrumentation.targetContext.cacheDir
        val input = File(cache, "bench-$name")
        val output = File(cache, "bench.rgb16")
        try {
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("cat /data/local/tmp/$name")
            ).use { src -> input.outputStream().use { src.copyTo(it) } }
            assertTrue("Stage $name in /data/local/tmp", input.length() > 1_000_000)
            var reference: String? = null
            var metadata: String? = null
            for (round in 0..rounds) {
                for (i in 0..3) {
                    val threads = (i + round) % 4 + 1
                    val timings = LongArray(6)
                    val probe = RawCancellationProbe { false }
                    val start = SystemClock.elapsedRealtimeNanos()
                    val originalCopy = originalOnly || reference == null
                    val info = NativeRawBridge.decodeCamera(
                        input.path, output.path, probe, threads, timings, originalCopy
                    )
                    val us = (SystemClock.elapsedRealtimeNanos() - start) / 1000
                    if (expectParallel != null) {
                        assertEquals(if (expectParallel) threads.toLong() else 1L, timings[4])
                    }
                    if (originalCopy) assertEquals(0L, timings[5])
                    assertTrue(output.length() > 0)
                    val hash = MessageDigest.getInstance("SHA-256")
                    output.inputStream().use { stream ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val size = stream.read(buffer)
                            if (size < 0) break
                            hash.update(buffer, 0, size)
                        }
                    }
                    val digest = hash.digest().joinToString("") { "%02x".format(it) }
                    if (reference == null) {
                        reference = digest
                        metadata = info
                    }
                    assertEquals("RGB16 $name threads=$threads", reference, digest)
                    assertEquals("metadata $name threads=$threads", metadata, info)
                    instrumentation.sendStatus(0, Bundle().apply {
                        putString("raw", "$name,$round,$threads,${timings.joinToString(",")},$us,$digest")
                    })
                    assertTrue(output.delete())
                }
            }
            var polls = 0
            try {
                NativeRawBridge.decodeCamera(input.path, output.path, RawCancellationProbe { ++polls >= 6 })
                fail("Expected cancellation during RAW processing")
            } catch (_: CancellationException) {
                assertFalse(output.exists())
            }
        } finally {
            input.delete()
            output.delete()
        }
    }
}
