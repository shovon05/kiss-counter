package com.android.kissi.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin, fully offline spectral noise reducer (Hann-windowed 512-point FFT
 * overlap-add Wiener filter with gentle floor to avoid harsh artifacts).
 *
 * Always writes to a **separate output file** so the original unprocessed recording
 * is never modified, and kiss detection always reads the unprocessed capture stream.
 */
object NoiseReducer {
    private const val FFT_SIZE = 512
    private const val HOP_SIZE = FFT_SIZE / 2 // 50% overlap
    private const val BINS = FFT_SIZE / 2 + 1
    private const val MIN_GAIN = 0.14f // Keeps room tone warm & natural
    private const val OVER_SUBTRACTION = 1.45f
    private const val GAIN_SMOOTHING = 0.65f
    private const val PCM_SCALE = 32768f

    private val hannWindow = FloatArray(FFT_SIZE) { n ->
        (0.5 * (1.0 - cos(2.0 * PI * n / FFT_SIZE))).toFloat()
    }

    /**
     * Reads a mono PCM-16 WAV file [inputWav] and writes a denoised copy to [outputWav].
     * Returns [outputWav].
     */
    fun reduceNoiseToCopy(inputWav: File, outputWav: File): File {
        val format = WavFileFormat.readFormat(inputWav)
            ?: throw IllegalArgumentException("Invalid WAV file: ${inputWav.name}")
        if (format.bitsPerSample != 16 || format.channels != 1) {
            throw IllegalArgumentException("Noise reduction supports 16-bit mono PCM WAV files.")
        }

        val samples = readAllMonoSamples(inputWav, format.dataSizeBytes)
        if (samples.isEmpty()) {
            throw IllegalArgumentException("Recording contains no audio data.")
        }

        val cleaned = processSamples(samples)

        outputWav.parentFile?.mkdirs()
        val tmp = File(outputWav.parentFile, "${outputWav.name}.tmp")
        BufferedOutputStream(FileOutputStream(tmp)).use { out ->
            out.write(
                WavFileFormat.buildHeader(
                    sampleRateHz = format.sampleRateHz,
                    channels = 1,
                    bitsPerSample = 16,
                    dataSizeBytes = cleaned.size.toLong() * 2L
                )
            )
            val chunk = ByteArray(4096)
            var i = 0
            while (i < cleaned.size) {
                var pos = 0
                while (i < cleaned.size && pos + 1 < chunk.size) {
                    val s = cleaned[i++].toInt()
                    chunk[pos++] = (s and 0xFF).toByte()
                    chunk[pos++] = ((s ushr 8) and 0xFF).toByte()
                }
                out.write(chunk, 0, pos)
            }
            out.flush()
        }
        if (outputWav.exists()) outputWav.delete()
        if (!tmp.renameTo(outputWav)) {
            tmp.copyTo(outputWav, overwrite = true)
            tmp.delete()
        }
        return outputWav
    }

    /**
     * Denoises normalized or PCM-16 mono samples using two-pass quiet-frame noise profiling
     * followed by smoothed Wiener spectral attenuation.
     */
    fun processSamples(input: ShortArray): ShortArray {
        val n = input.size
        if (n < FFT_SIZE) return input.copyOf()

        val noiseMag = estimateNoiseSpectrum(input)
        val output = FloatArray(n)
        val normWeight = FloatArray(n)
        val prevGain = FloatArray(BINS) { 1f }

        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)

        var start = 0
        while (start < n) {
            for (i in 0 until FFT_SIZE) {
                val sample = if (start + i < n) input[start + i] / PCM_SCALE else 0f
                re[i] = sample * hannWindow[i]
                im[i] = 0f
            }

            fft(re, im, inverse = false)

            // Apply smoothed Wiener gain to positive bins + mirror to conjugate bins
            for (k in 0 until BINS) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                val noise = noiseMag[k] * OVER_SUBTRACTION
                val power = mag * mag
                val noisePower = noise * noise
                val targetGain = if (power > 1e-12f) {
                    ((power - noisePower) / power).coerceIn(MIN_GAIN, 1f)
                } else {
                    MIN_GAIN
                }
                val gain = GAIN_SMOOTHING * prevGain[k] + (1f - GAIN_SMOOTHING) * targetGain
                prevGain[k] = gain

                re[k] *= gain
                im[k] *= gain
                if (k in 1 until FFT_SIZE / 2) {
                    val mirror = FFT_SIZE - k
                    re[mirror] *= gain
                    im[mirror] *= gain
                }
            }

            fft(re, im, inverse = true)

            for (i in 0 until FFT_SIZE) {
                val idx = start + i
                if (idx >= n) break
                val w = hannWindow[i]
                output[idx] += re[i] * w
                normWeight[idx] += w * w
            }

            start += HOP_SIZE
        }

        return ShortArray(n) { i ->
            val w = normWeight[i]
            val v = if (w > 1e-4f) output[i] / w else output[i]
            (v * PCM_SCALE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private fun estimateNoiseSpectrum(input: ShortArray): FloatArray {
        val frameEnergies = mutableListOf<Pair<Int, Float>>()
        var start = 0
        while (start + FFT_SIZE <= input.size) {
            var sumSq = 0.0
            for (i in 0 until FFT_SIZE) {
                val s = input[start + i] / PCM_SCALE
                sumSq += (s * s).toDouble()
            }
            frameEnergies.add(start to (sumSq / FFT_SIZE).toFloat())
            start += HOP_SIZE
        }

        if (frameEnergies.isEmpty()) return FloatArray(BINS)

        // Use the quietest 20% of frames (capped at 40 frames) to estimate ambient hiss
        frameEnergies.sortBy { it.second }
        val noiseFrameCount = maxOf(1, minOf(40, (frameEnergies.size * 0.2f).toInt()))
        val noiseMag = FloatArray(BINS)
        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)

        for (idx in 0 until noiseFrameCount) {
            val offset = frameEnergies[idx].first
            for (i in 0 until FFT_SIZE) {
                re[i] = (input[offset + i] / PCM_SCALE) * hannWindow[i]
                im[i] = 0f
            }
            fft(re, im, inverse = false)
            for (k in 0 until BINS) {
                noiseMag[k] += sqrt(re[k] * re[k] + im[k] * im[k])
            }
        }

        val invCount = 1f / noiseFrameCount
        for (k in 0 until BINS) {
            noiseMag[k] *= invCount
        }
        return noiseMag
    }

    private fun readAllMonoSamples(wavFile: File, dataSizeBytes: Long): ShortArray {
        val sampleCount = (dataSizeBytes / 2L).toInt().coerceAtLeast(0)
        val samples = ShortArray(sampleCount)
        BufferedInputStream(FileInputStream(wavFile)).use { input ->
            var skipped = 0L
            while (skipped < WavFileFormat.HEADER_SIZE_BYTES) {
                val s = input.skip(WavFileFormat.HEADER_SIZE_BYTES - skipped)
                if (s <= 0L) break
                skipped += s
            }
            val buf = ByteArray(8192)
            var outIdx = 0
            while (outIdx < sampleCount) {
                val read = input.read(buf)
                if (read <= 0) break
                var j = 0
                while (j + 1 < read && outIdx < sampleCount) {
                    val s = (buf[j].toInt() and 0xFF) or (buf[j + 1].toInt() shl 8)
                    samples[outIdx++] = s.toShort()
                    j += 2
                }
            }
        }
        return samples
    }

    /** In-place iterative radix-2 Cooley-Tukey FFT. */
    private fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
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
        val sign = if (inverse) 2.0 * PI else -2.0 * PI
        while (len <= n) {
            val angle = sign / len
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

        if (inverse) {
            val invN = 1f / n
            for (i in 0 until n) {
                re[i] *= invN
                im[i] *= invN
            }
        }
    }
}
