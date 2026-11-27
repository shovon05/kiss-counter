package com.shovon.kisscounter.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Lightweight, zero-allocation acoustic features extracted from a single PCM audio frame.
 *
 * Designed for 16 kHz mono audio frames of 20–30 ms (320–480 samples).
 *
 * @property rms Root-mean-square amplitude in `[0.0f, 1.0f]`.
 * @property peak Maximum absolute sample amplitude in `[0.0f, 1.0f]`.
 * @property crestFactor Ratio of [peak] to [rms]; higher values indicate impulsive transients.
 * @property zeroCrossingRate Normalized sign-change rate in `[0.0f, 1.0f]`.
 * @property highFreqRatio Ratio of first-difference RMS to signal RMS; separates lip-smack
 *   transients (`0.45–1.65`) from low-frequency thumps, DC offsets, and voiced vowels (`< 0.35`).
 */
data class AcousticFeatures(
    val rms: Float,
    val peak: Float,
    val crestFactor: Float,
    val zeroCrossingRate: Float,
    val highFreqRatio: Float
)

/**
 * Extracts [AcousticFeatures] from raw normalized PCM frames without heap allocations.
 */
object AcousticFeatureExtractor {

    private const val EPSILON = 1e-6f
    private const val ZCR_DEADZONE = 1e-4f

    /**
     * Computes acoustic features for [frame].
     *
     * @throws IllegalArgumentException if [frame] is empty or contains non-finite samples.
     */
    fun extract(frame: FloatArray): AcousticFeatures {
        require(frame.isNotEmpty()) { "Audio frame must not be empty." }

        val n = frame.size
        var sumSq = 0.0
        var diffSumSq = 0.0
        var peak = 0f
        var zeroCrossings = 0

        var prev = frame[0]
        require(prev.isFinite()) { "Audio frame contains non-finite sample at index 0." }
        var prevSign = signWithDeadzone(prev)
        sumSq += prev * prev
        peak = abs(prev)

        for (i in 1 until n) {
            val sample = frame[i]
            require(sample.isFinite()) { "Audio frame contains non-finite sample at index $i." }

            sumSq += sample * sample
            val absSample = abs(sample)
            if (absSample > peak) {
                peak = absSample
            }

            val diff = sample - prev
            diffSumSq += diff * diff

            val sign = signWithDeadzone(sample)
            if (sign != 0 && prevSign != 0 && sign != prevSign) {
                zeroCrossings++
            }
            if (sign != 0) {
                prevSign = sign
            }
            prev = sample
        }

        val rms = sqrt(sumSq / n).toFloat()
        val crestFactor = if (rms > EPSILON) peak / rms else 0f
        val zcr = if (n > 1) zeroCrossings.toFloat() / (n - 1) else 0f
        val diffRms = if (n > 1) sqrt(diffSumSq / (n - 1)).toFloat() else 0f
        val highFreqRatio = if (rms > EPSILON) diffRms / rms else 0f

        return AcousticFeatures(
            rms = rms,
            peak = peak,
            crestFactor = crestFactor,
            zeroCrossingRate = zcr,
            highFreqRatio = highFreqRatio
        )
    }

    private fun signWithDeadzone(sample: Float): Int = when {
        sample > ZCR_DEADZONE -> 1
        sample < -ZCR_DEADZONE -> -1
        else -> 0
    }
}
