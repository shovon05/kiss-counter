package com.android.kissi.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * Pure-Kotlin log-mel spectrogram patch extractor shared by:
 * - Phase 4 generic on-device classifier (`tools/train_classifier.py` matches these exact params)
 * - Phase 5 personalized on-device classifier
 *
 * Default layout: `12` frames × `24` mel bands = `288` features over a `240 ms` window @ 16 kHz.
 */
class LogMelExtractor(
    val sampleRateHz: Int = AudioFormatSpec.REQUIRED_SAMPLE_RATE_HZ,
    val numFrames: Int = DEFAULT_NUM_FRAMES,
    val numMels: Int = DEFAULT_NUM_MELS,
    val fftSize: Int = DEFAULT_FFT_SIZE,
    val minFreqHz: Float = DEFAULT_MIN_FREQ_HZ,
    val maxFreqHz: Float = DEFAULT_MAX_FREQ_HZ
) {
    val featureCount: Int get() = numFrames * numMels

    private val numBins = fftSize / 2 + 1
    private val filterbank: Array<FloatArray> = buildMelFilterbank()

    /**
     * Converts a list of contiguous 20 ms normalized PCM frames into a flattened
     * row-major `[numFrames x numMels]` log-mel feature vector.
     */
    fun extractPatch(frames: List<FloatArray>): FloatArray {
        val output = FloatArray(featureCount)
        val re = FloatArray(fftSize)
        val im = FloatArray(fftSize)
        val powerSpec = FloatArray(numBins)

        // Right-align / center-pad with silence if fewer than numFrames provided
        val padFront = (numFrames - frames.size).coerceAtLeast(0)
        val takeStart = (frames.size - numFrames).coerceAtLeast(0)

        for (t in 0 until numFrames) {
            val frame = if (t < padFront) {
                null
            } else {
                frames.getOrNull(takeStart + (t - padFront))
            }

            if (frame == null || frame.isEmpty()) {
                for (m in 0 until numMels) {
                    output[t * numMels + m] = MIN_LOG_ENERGY
                }
                continue
            }

            val copyLen = minOf(frame.size, fftSize)
            val denom = (copyLen - 1).coerceAtLeast(1)
            for (i in 0 until copyLen) {
                val window = 0.5f * (1f - cos(2.0 * PI * i / denom).toFloat())
                re[i] = frame[i] * window
                im[i] = 0f
            }
            for (i in copyLen until fftSize) {
                re[i] = 0f
                im[i] = 0f
            }

            fft(re, im)

            for (k in 0 until numBins) {
                powerSpec[k] = re[k] * re[k] + im[k] * im[k]
            }

            val rowOffset = t * numMels
            for (m in 0 until numMels) {
                val weights = filterbank[m]
                var melEnergy = 0f
                for (k in 0 until numBins) {
                    melEnergy += weights[k] * powerSpec[k]
                }
                output[rowOffset + m] = ln((melEnergy + LOG_EPS).toDouble()).toFloat()
            }
        }

        return output
    }

    /**
     * Extracts a `numFrames`-wide patch centered on the highest-energy frame inside [frames].
     * Uses mild pre-emphasis (`0.35 * s^2 + 0.65 * (s - prev)^2`) so lip-smack transients
     * win over low-frequency thumps or room rumble, ensuring training (auto + manual tap)
     * and live inference align identically in time.
     */
    fun extractPeakCenteredPatch(frames: List<FloatArray>, searchStartIndex: Int = 0): FloatArray {
        if (frames.isEmpty()) return extractPatch(emptyList())
        val safeStart = searchStartIndex.coerceIn(0, frames.lastIndex)
        var peakIdx = safeStart
        var bestScore = -1f
        for (i in safeStart until frames.size) {
            val f = frames[i]
            var score = 0f
            var prev = if (f.isNotEmpty()) f[0] else 0f
            for (j in f.indices) {
                val s = f[j]
                val d = s - prev
                score += 0.35f * (s * s) + 0.65f * (d * d)
                prev = s
            }
            if (score > bestScore) {
                bestScore = score
                peakIdx = i
            }
        }
        val half = numFrames / 2
        val start = (peakIdx - half).coerceIn(0, (frames.size - numFrames).coerceAtLeast(0))
        val end = minOf(frames.size, start + numFrames)
        return extractPatch(frames.subList(start, end))
    }

    /**
     * Shifts a flattened `[numFrames x numMels]` log-mel patch in time by [deltaFrames]
     * (clamping edge rows). Used for lightweight alignment augmentation during training.
     */
    fun shiftPatchFrames(patch: FloatArray, deltaFrames: Int): FloatArray {
        if (deltaFrames == 0 || patch.size != featureCount) return patch.copyOf()
        val shifted = FloatArray(featureCount)
        for (t in 0 until numFrames) {
            val srcT = (t - deltaFrames).coerceIn(0, numFrames - 1)
            val dstOff = t * numMels
            val srcOff = srcT * numMels
            for (m in 0 until numMels) {
                shifted[dstOff + m] = patch[srcOff + m]
            }
        }
        return shifted
    }

    /**
     * Applies per-patch mean and variance normalization (CMVN) so quiet distant kisses
     * and louder close kisses share the same spectral-temporal shape distribution.
     */
    fun normalizeDistance(patch: FloatArray): FloatArray {
        if (patch.isEmpty()) return patch
        var sum = 0.0
        for (v in patch) sum += v
        val mean = sum / patch.size
        var varSum = 0.0
        for (v in patch) {
            val d = v - mean
            varSum += d * d
        }
        val std = kotlin.math.sqrt(varSum / patch.size).let { if (it > 1e-4) it else 1.0 }
        return FloatArray(patch.size) { i -> ((patch[i] - mean) / std).toFloat() }
    }

    private fun buildMelFilterbank(): Array<FloatArray> {
        val lowMel = hzToMel(minFreqHz)
        val highMel = hzToMel(maxFreqHz)
        val melPoints = FloatArray(numMels + 2) { i ->
            lowMel + (highMel - lowMel) * i / (numMels + 1)
        }
        val binIndices = IntArray(numMels + 2) { i ->
            val hz = melToHz(melPoints[i])
            ((fftSize + 1) * hz / sampleRateHz).toInt().coerceIn(0, numBins - 1)
        }

        return Array(numMels) { m ->
            val weights = FloatArray(numBins)
            val left = binIndices[m]
            val center = binIndices[m + 1]
            val right = binIndices[m + 2]

            if (center > left) {
                for (k in left until center) {
                    weights[k] = (k - left).toFloat() / (center - left)
                }
            }
            if (right > center) {
                for (k in center..right) {
                    weights[k] = (right - k).toFloat() / (right - center)
                }
            }
            weights
        }
    }

    private fun hzToMel(hz: Float): Float = (2595.0 * log10(1.0 + hz / 700.0)).toFloat()
    private fun melToHz(mel: Float): Float = (700.0 * (10.0.pow(mel / 2595.0) - 1.0)).toFloat()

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

    companion object {
        const val DEFAULT_NUM_FRAMES = 12
        const val DEFAULT_NUM_MELS = 24
        const val DEFAULT_FFT_SIZE = 512
        const val DEFAULT_MIN_FREQ_HZ = 80f
        const val DEFAULT_MAX_FREQ_HZ = 7800f
        private const val LOG_EPS = 1e-6f
        private const val MIN_LOG_ENERGY = -13.815511f // ln(1e-6)
    }
}
