package com.android.kissi.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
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
 * @property voicedLowRatio Fraction of spectral energy in `94–906 Hz` (vowels, throat resonance, laughter).
 * @property kissBandRatio Fraction of spectral energy in `1406–4312 Hz` (lip-smack kiss resonance).
 * @property fricativeHighRatio Fraction of spectral energy in `4344–7812 Hz` (`f`, `s`, `sh`, hiss, rustle).
 * @property spectralFlatness Wiener entropy in `[0.0f, 1.0f]`; flat noise/fricatives score high,
 *   peaked resonant kiss bursts score moderate (`0.04–0.32`), while pure whistles/chimes sit near `0.0`.
 * @property peakToneRatio Fraction of kiss-band (`1406–4312 Hz`) energy concentrated in the single
 *   narrowest 3-bin (~94 Hz) peak; separates pure whistles/beeps/clinks (`> 0.80`) from broader
 *   lip-smack resonances (`0.25–0.68`).
 */
data class AcousticFeatures(
    val rms: Float,
    val peak: Float,
    val crestFactor: Float,
    val zeroCrossingRate: Float,
    val highFreqRatio: Float,
    val voicedLowRatio: Float = 0f,
    val kissBandRatio: Float = 0f,
    val fricativeHighRatio: Float = 0f,
    val spectralFlatness: Float = 0f,
    val peakToneRatio: Float = 0f
)

/**
 * Extracts [AcousticFeatures] from raw normalized PCM frames using thread-local FFT
 * scratch buffers so live detection stays allocation-free and thread-safe.
 */
object AcousticFeatureExtractor {

    private const val EPSILON = 1e-6f
    private const val ZCR_DEADZONE = 1e-4f
    private const val FFT_SIZE = 512
    private const val LOW_BIN_START = 3     // ~94 Hz @ 16 kHz / 512
    private const val LOW_BIN_END = 29      // ~906 Hz
    private const val KISS_BIN_START = 45   // ~1406 Hz
    private const val KISS_BIN_END = 138    // ~4312 Hz
    private const val HIGH_BIN_START = 139  // ~4344 Hz
    private const val HIGH_BIN_END = 250    // ~7812 Hz

    private class ScratchBuffers {
        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)
    }

    private val scratchLocal = ThreadLocal.withInitial { ScratchBuffers() }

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

        var voicedLowRatio = 0f
        var kissBandRatio = 0f
        var fricativeHighRatio = 0f
        var spectralFlatness = 0f
        var peakToneRatio = 0f

        if (rms > EPSILON) {
            val scratch = scratchLocal.get()
            val re = scratch.re
            val im = scratch.im
            val copyLen = minOf(n, FFT_SIZE)
            val denom = (copyLen - 1).coerceAtLeast(1)
            for (i in 0 until copyLen) {
                val window = 0.5f * (1f - cos(2.0 * PI * i / denom).toFloat())
                re[i] = frame[i] * window
                im[i] = 0f
            }
            for (i in copyLen until FFT_SIZE) {
                re[i] = 0f
                im[i] = 0f
            }

            fft(re, im)

            var lowEnergy = 0.0
            var kissEnergy = 0.0
            var highEnergy = 0.0
            var totalEnergy = 0.0
            var logSum = 0.0
            var binCount = 0

            val kissBinCount = KISS_BIN_END - KISS_BIN_START + 1
            val kissPowers = DoubleArray(kissBinCount)
            for (k in LOW_BIN_START..HIGH_BIN_END) {
                val p = (re[k] * re[k] + im[k] * im[k]).toDouble()
                totalEnergy += p
                logSum += ln(p + 1e-12)
                binCount++
                when (k) {
                    in LOW_BIN_START..LOW_BIN_END -> lowEnergy += p
                    in KISS_BIN_START..KISS_BIN_END -> {
                        kissEnergy += p
                        kissPowers[k - KISS_BIN_START] = p
                    }
                    in HIGH_BIN_START..HIGH_BIN_END -> highEnergy += p
                }
            }

            if (totalEnergy > 1e-10) {
                voicedLowRatio = (lowEnergy / totalEnergy).toFloat().coerceIn(0f, 1f)
                kissBandRatio = (kissEnergy / totalEnergy).toFloat().coerceIn(0f, 1f)
                fricativeHighRatio = (highEnergy / totalEnergy).toFloat().coerceIn(0f, 1f)
                val arithMean = totalEnergy / binCount
                val geomMean = exp(logSum / binCount)
                spectralFlatness = (geomMean / arithMean).toFloat().coerceIn(0f, 1f)
            }

            if (kissEnergy > 1e-10 && kissBinCount >= 3) {
                var maxCluster = 0.0
                for (i in 0..kissBinCount - 3) {
                    val cluster = kissPowers[i] + kissPowers[i + 1] + kissPowers[i + 2]
                    if (cluster > maxCluster) maxCluster = cluster
                }
                peakToneRatio = (maxCluster / kissEnergy).toFloat().coerceIn(0f, 1f)
            }
        }

        return AcousticFeatures(
            rms = rms,
            peak = peak,
            crestFactor = crestFactor,
            zeroCrossingRate = zcr,
            highFreqRatio = highFreqRatio,
            voicedLowRatio = voicedLowRatio,
            kissBandRatio = kissBandRatio,
            fricativeHighRatio = fricativeHighRatio,
            spectralFlatness = spectralFlatness,
            peakToneRatio = peakToneRatio
        )
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenRe = cos(angle).toFloat()
            val wLenIm = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                val half = len shr 1
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val vIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + half] = uRe - vRe
                    im[i + k + half] = uIm - vIm
                    val nextRe = wRe * wLenRe - wIm * wLenIm
                    wIm = wRe * wLenIm + wIm * wLenRe
                    wRe = nextRe
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun signWithDeadzone(sample: Float): Int = when {
        sample > ZCR_DEADZONE -> 1
        sample < -ZCR_DEADZONE -> -1
        else -> 0
    }
}
