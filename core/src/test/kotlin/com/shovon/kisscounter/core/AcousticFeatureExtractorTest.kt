package com.shovon.kisscounter.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class AcousticFeatureExtractorTest {

    private val sampleRate = 16_000
    private val frameSize = 320 // 20 ms

    @Test
    fun `empty frame throws IllegalArgumentException`() {
        assertThrows(IllegalArgumentException::class.java) {
            AcousticFeatureExtractor.extract(FloatArray(0))
        }
    }

    @Test
    fun `non-finite sample throws IllegalArgumentException`() {
        val frameWithNaN = FloatArray(frameSize) { 0f }.apply { this[10] = Float.NaN }
        assertThrows(IllegalArgumentException::class.java) {
            AcousticFeatureExtractor.extract(frameWithNaN)
        }

        val frameWithInf = FloatArray(frameSize) { 0f }.apply { this[5] = Float.POSITIVE_INFINITY }
        assertThrows(IllegalArgumentException::class.java) {
            AcousticFeatureExtractor.extract(frameWithInf)
        }
    }

    @Test
    fun `zero frame produces zero energy and zero crossings`() {
        val features = AcousticFeatureExtractor.extract(FloatArray(frameSize))
        assertEquals(0f, features.rms, 1e-6f)
        assertEquals(0f, features.peak, 1e-6f)
        assertEquals(0f, features.crestFactor, 1e-6f)
        assertEquals(0f, features.zeroCrossingRate, 1e-6f)
        assertEquals(0f, features.highFreqRatio, 1e-6f)
    }

    @Test
    fun `constant DC offset has zero high-frequency ratio and zero crossings`() {
        val dcFrame = FloatArray(frameSize) { 0.8f }
        val features = AcousticFeatureExtractor.extract(dcFrame)
        assertEquals(0.8f, features.rms, 1e-5f)
        assertEquals(0f, features.zeroCrossingRate, 1e-5f)
        assertEquals(0f, features.highFreqRatio, 1e-5f)
    }

    @Test
    fun `low-frequency voiced tone has lower highFreqRatio and ZCR than kiss-band tone`() {
        val lowFreq = FloatArray(frameSize) { i ->
            0.4f * sin(2.0 * PI * 200.0 * i / sampleRate).toFloat()
        }
        val highFreq = FloatArray(frameSize) { i ->
            0.4f * sin(2.0 * PI * 2800.0 * i / sampleRate).toFloat()
        }

        val lowFeatures = AcousticFeatureExtractor.extract(lowFreq)
        val highFeatures = AcousticFeatureExtractor.extract(highFreq)

        assertTrue(lowFeatures.highFreqRatio < 0.2f, "Expected low hfRatio, got ${lowFeatures.highFreqRatio}")
        assertTrue(highFeatures.highFreqRatio > 0.8f, "Expected high hfRatio, got ${highFeatures.highFreqRatio}")
        assertTrue(highFeatures.zeroCrossingRate > lowFeatures.zeroCrossingRate * 4f)
    }

    @Test
    fun `impulsive burst has higher crest factor than steady sine wave`() {
        val steadySine = FloatArray(frameSize) { i ->
            0.5f * sin(2.0 * PI * 2000.0 * i / sampleRate).toFloat()
        }
        val impulsiveBurst = FloatArray(frameSize) { i ->
            val env = exp(-0.04f * i)
            0.8f * env * sin(2.0 * PI * 2500.0 * i / sampleRate).toFloat()
        }

        val steadyFeatures = AcousticFeatureExtractor.extract(steadySine)
        val burstFeatures = AcousticFeatureExtractor.extract(impulsiveBurst)

        assertTrue(
            burstFeatures.crestFactor > steadyFeatures.crestFactor,
            "Expected burst crest (${burstFeatures.crestFactor}) > steady crest (${steadyFeatures.crestFactor})"
        )
    }
}
