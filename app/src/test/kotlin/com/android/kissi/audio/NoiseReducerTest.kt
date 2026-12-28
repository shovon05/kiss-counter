package com.android.kissi.audio

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class NoiseReducerTest {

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
