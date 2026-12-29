package com.android.kissi.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class NoiseReducerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `reduces steady background hiss while keeping original array intact`() {
        val rnd = Random(42)
        val n = 48_000 / 2 // 0.5 s @ 48 kHz
        val noisy = ShortArray(n) { i ->
            val hiss = (rnd.nextFloat() * 2f - 1f) * 1800f
            val burst = if (i in 10_000..16_000) {
                (sin(2.0 * PI * 1200.0 * i / 48_000.0) * 12_000.0).toFloat()
            } else {
                0f
            }
            (hiss + burst).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        val originalCopy = noisy.copyOf()

        val cleaned = NoiseReducer.processSamples(noisy)

        // Original buffer untouched
        assertTrue(noisy.contentEquals(originalCopy))

        // Quiet hiss region should be noticeably quieter
        val hissBefore = rms(noisy, 0, 8_000)
        val hissAfter = rms(cleaned, 0, 8_000)
        assertTrue("Expected hiss reduction: before=$hissBefore after=$hissAfter", hissAfter < hissBefore * 0.55f)

        // Signal burst should remain strongly preserved
        val burstBefore = rms(noisy, 10_500, 15_500)
        val burstAfter = rms(cleaned, 10_500, 15_500)
        assertTrue("Expected tone preserved: before=$burstBefore after=$burstAfter", burstAfter > burstBefore * 0.7f)
    }

    @Test
    fun `streaming reduceNoiseToCopy handles stereo wav files and preserves format`() {
        val rnd = Random(7)
        val frames = 12_000
        val sampleRate = 48_000
        val channels = 2
        val inWav = tempFolder.newFile("stereo_in.wav")
        val outWav = tempFolder.newFile("stereo_out.wav")
        outWav.delete()

        FileOutputStream(inWav).use { out ->
            out.write(
                WavFileFormat.buildHeader(
                    sampleRateHz = sampleRate,
                    channels = channels,
                    bitsPerSample = 16,
                    dataSizeBytes = frames.toLong() * channels * 2L
                )
            )
            val bytes = ByteArray(frames * channels * 2)
            var pos = 0
            for (i in 0 until frames) {
                val hissL = (rnd.nextFloat() * 2f - 1f) * 1600f
                val hissR = (rnd.nextFloat() * 2f - 1f) * 1600f
                val tone = if (i in 5_000..8_000) {
                    (sin(2.0 * PI * 1400.0 * i / sampleRate) * 10_000.0).toFloat()
                } else {
                    0f
                }
                val l = (hissL + tone).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val r = (hissR - tone * 0.8f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                bytes[pos++] = (l and 0xFF).toByte()
                bytes[pos++] = ((l ushr 8) and 0xFF).toByte()
                bytes[pos++] = (r and 0xFF).toByte()
                bytes[pos++] = ((r ushr 8) and 0xFF).toByte()
            }
            out.write(bytes)
        }

        NoiseReducer.reduceNoiseToCopy(inWav, outWav)
        val outFmt = WavFileFormat.readFormat(outWav)!!
        assertEquals(sampleRate, outFmt.sampleRateHz)
        assertEquals(channels, outFmt.channels)
        assertEquals(frames.toLong() * channels * 2L, outFmt.dataSizeBytes)
        assertTrue(outWav.length() == inWav.length())
    }

    private fun rms(samples: ShortArray, start: Int, end: Int): Float {
        var sum = 0.0
        val count = (end - start).coerceAtLeast(1)
        for (i in start until end) {
            val v = samples[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / count).toFloat()
    }
}
