package com.android.kissi.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class Resampler48To16Test {

    @Test
    fun `emits exact 320-sample frames across arbitrary chunk sizes`() {
        val frames = mutableListOf<FloatArray>()
        val resampler = Resampler48To16 { frames.add(it) }

        // 48,000 samples = 1.0 s -> should yield 50 frames of 320 samples (16,000 samples)
        val chunkSizes = listOf(100, 333, 960, 17, 1024)
        var emitted = 0
        var idx = 0
        while (emitted < 48_000) {
            val len = minOf(chunkSizes[idx % chunkSizes.size], 48_000 - emitted)
            resampler.process(ShortArray(len) { 1000 })
            emitted += len
            idx++
        }

        assertEquals(50, frames.size)
        assertTrue(frames.all { it.size == 320 })
    }

    @Test
    fun `preserves low-frequency tone and strongly attenuates Nyquist alias`() {
        val lowFrames = mutableListOf<FloatArray>()
        val lowResampler = Resampler48To16 { lowFrames.add(it) }
        val lowInput = ShortArray(9_600) { i ->
            (sin(2.0 * PI * 1_000.0 * i / 48_000.0) * 16_000.0).toInt().toShort()
        }
        lowResampler.process(lowInput)

        val highFrames = mutableListOf<FloatArray>()
        val highResampler = Resampler48To16 { highFrames.add(it) }
        val highInput = ShortArray(9_600) { i ->
            (sin(2.0 * PI * 16_000.0 * i / 48_000.0) * 16_000.0).toInt().toShort()
        }
        highResampler.process(highInput)

        val lowRms = rms(lowFrames.drop(1).flatMap { it.asList() })
        val highRms = rms(highFrames.drop(1).flatMap { it.asList() })

        assertTrue("Expected 1 kHz tone to pass cleanly, got rms=$lowRms", lowRms > 0.25f)
        assertTrue("Expected 16 kHz alias to be attenuated, got rms=$highRms (low=$lowRms)", highRms < lowRms * 0.1f)
    }

    @Test
    fun `preserves DC level after filter warm-up`() {
        val frames = mutableListOf<FloatArray>()
        val resampler = Resampler48To16 { frames.add(it) }
        resampler.process(ShortArray(2_880) { 16_384 })
        val avg = frames.last().average().toFloat()
        assertEquals(0.5f, avg, 0.01f)
    }

    @Test
    fun `processStereoInterleaved downmixes cleanly and emits exact 320-sample frames`() {
        val frames = mutableListOf<FloatArray>()
        val resampler = Resampler48To16 { frames.add(it) }
        // 4,800 stereo frames = 9,600 interleaved samples -> 5 frames of 320 mono 16 kHz samples
        val stereo = ShortArray(9_600) { i -> if (i % 2 == 0) 20_000 else 12_000 }
        resampler.processStereoInterleaved(stereo)
        assertEquals(5, frames.size)
        assertTrue(frames.all { it.size == 320 })
        // Average of (20000 + 12000) / 2 = 16000 / 32768 ~= 0.488
        val avg = frames.last().average().toFloat()
        assertEquals(16_000f / 32_768f, avg, 0.01f)
    }

    private fun rms(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sumSq = values.sumOf { (it * it).toDouble() }
        return sqrt(sumSq / values.size).toFloat()
    }
}
