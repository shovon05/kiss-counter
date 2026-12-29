package com.android.kissi.audio

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin, fully offline, **constant-memory streaming** spectral noise reducer.
 *
 * Uses a two-pass Hann-windowed 512-point FFT overlap-add Wiener filter with:
 * - Soft floor ([MIN_GAIN]) so room tone stays warm and natural
 * - 3-bin frequency smoothing to eliminate metallic "musical noise" warble
 * - Asymmetric attack/release smoothing to preserve crisp lip-smack transients and consonants
 * - Full mono & stereo 16-bit PCM WAV support without loading the whole file into RAM
 *
 * Always writes to a **separate output file** so the original unprocessed recording
 * is never modified, and kiss detection always reads the unprocessed capture stream.
 */
object NoiseReducer {
    private const val FFT_SIZE = 512
    private const val HOP_SIZE = FFT_SIZE / 2 // 50% overlap
    private const val BINS = FFT_SIZE / 2 + 1
    private const val MIN_GAIN = 0.16f // Keeps room tone warm & natural
    private const val OVER_SUBTRACTION = 1.35f
    private const val ATTACK_SMOOTHING = 0.35f  // Fast rise preserves lip-smack/consonant transients
    private const val RELEASE_SMOOTHING = 0.72f // Gentle decay keeps quiet background calm
    private const val MAX_PROFILE_WINDOWS = 400
    private const val MAX_NOISE_WINDOWS = 40
    private const val PCM_SCALE = 32768f

    private val hannWindow = FloatArray(FFT_SIZE) { n ->
        (0.5 * (1.0 - cos(2.0 * PI * n / FFT_SIZE))).toFloat()
    }

    /**
     * Streams a mono or stereo 16-bit PCM WAV file [inputWav] and writes a denoised copy
     * to [outputWav] using bounded constant memory (< 1 MB even for hour-long recordings).
     * Returns [outputWav].
     */
    fun reduceNoiseToCopy(inputWav: File, outputWav: File): File {
        val format = WavFileFormat.readFormat(inputWav)
            ?: throw IllegalArgumentException("Invalid WAV file: ${inputWav.name}")
        if (format.bitsPerSample != 16 || (format.channels != 1 && format.channels != 2)) {
            throw IllegalArgumentException("Noise reduction supports 16-bit mono or stereo PCM WAV files.")
        }

        val channels = format.channels
        val blockAlign = format.blockAlign.coerceAtLeast(channels * 2)
        val totalFrames = (format.dataSizeBytes / blockAlign.toLong()).coerceAtLeast(0L)
        if (totalFrames <= 0L) {
            throw IllegalArgumentException("Recording contains no audio data.")
        }

        // Pass 1: estimate quiet-frame ambient noise spectrum per channel in constant memory
        val noiseSpecs = estimateNoiseSpectrumStreaming(inputWav, channels, totalFrames, blockAlign)

        outputWav.parentFile?.mkdirs()
        val tmp = File(outputWav.parentFile, "${outputWav.name}.tmp")
        val finalDataBytes = totalFrames * blockAlign.toLong()

        try {
            BufferedInputStream(FileInputStream(inputWav), 16_384).use { input ->
                BufferedOutputStream(FileOutputStream(tmp), 16_384).use { out ->
                    skipWavHeader(input)
                    out.write(
                        WavFileFormat.buildHeader(
                            sampleRateHz = format.sampleRateHz,
                            channels = channels,
                            bitsPerSample = 16,
                            dataSizeBytes = finalDataBytes
                        )
                    )

                    if (totalFrames < FFT_SIZE) {
                        // File shorter than one FFT frame: copy cleanly untouched
                        val buf = ByteArray(4096)
                        var remaining = finalDataBytes
                        while (remaining > 0L) {
                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                            val n = input.read(buf, 0, toRead)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            remaining -= n.toLong()
                        }
                    } else {
                        streamOverlapAdd(input, out, channels, totalFrames, blockAlign, noiseSpecs)
                    }
                    out.flush()
                }
            }
            if (!tmp.renameTo(outputWav)) {
                tmp.copyTo(outputWav, overwrite = true)
                tmp.delete()
            }
            return outputWav
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    /**
     * Denoises an in-memory mono PCM-16 array using the exact same spectral Wiener pipeline.
     * Leaves [input] untouched.
     */
    fun processSamples(input: ShortArray): ShortArray {
        val n = input.size
        if (n < FFT_SIZE) return input.copyOf()

        val noiseMag = estimateNoiseSpectrumInMemory(input)
        val output = FloatArray(n)
        val normWeight = FloatArray(n)
        val state = ChannelDspState(noiseMag)

        var start = 0
        while (start < n) {
            for (i in 0 until FFT_SIZE) {
                state.re[i] = if (start + i < n) input[start + i] / PCM_SCALE else 0f
            }
            state.processFrame()
            for (i in 0 until FFT_SIZE) {
                val idx = start + i
                if (idx >= n) break
                val w = hannWindow[i]
                output[idx] += state.re[i] * w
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

    private fun streamOverlapAdd(
        input: BufferedInputStream,
        out: BufferedOutputStream,
        channels: Int,
        totalFrames: Long,
        blockAlign: Int,
        noiseSpecs: Array<FloatArray>
    ) {
        val states = Array(channels) { ch -> ChannelDspState(noiseSpecs[ch]) }
        val inFrames = Array(channels) { FloatArray(FFT_SIZE) }
        val overlapOut = Array(channels) { FloatArray(HOP_SIZE) }
        val overlapWeight = Array(channels) { FloatArray(HOP_SIZE) }
        val rawHopBytes = ByteArray(HOP_SIZE * blockAlign)
        val outHopBytes = ByteArray(HOP_SIZE * blockAlign)

        // Read initial hop into second half of inFrames (first half is zeroed for frame 0 ramp-in)
        val read0 = readFrames(input, rawHopBytes, inFrames, HOP_SIZE, HOP_SIZE, channels, blockAlign)
        var framesRead = read0.toLong()
        var framesWritten = 0L

        while (framesWritten < totalFrames) {
            // Slide previous second half into [0..HOP_SIZE) and read next hop into [HOP_SIZE..FFT_SIZE)
            for (ch in 0 until channels) {
                System.arraycopy(inFrames[ch], HOP_SIZE, inFrames[ch], 0, HOP_SIZE)
                inFrames[ch].fill(0f, HOP_SIZE, FFT_SIZE)
            }
            if (framesRead < totalFrames) {
                val want = minOf(HOP_SIZE.toLong(), totalFrames - framesRead).toInt()
                val got = readFrames(input, rawHopBytes, inFrames, HOP_SIZE, want, channels, blockAlign)
                framesRead += got.toLong()
            }

            for (ch in 0 until channels) {
                val st = states[ch]
                System.arraycopy(inFrames[ch], 0, st.re, 0, FFT_SIZE)
                st.processFrame()
            }

            val framesToEmit = minOf(HOP_SIZE.toLong(), totalFrames - framesWritten).toInt()
            var outPos = 0
            for (i in 0 until framesToEmit) {
                for (ch in 0 until channels) {
                    val w = hannWindow[i]
                    val acc = overlapOut[ch][i] + states[ch].re[i] * w
                    val wAcc = overlapWeight[ch][i] + w * w
                    val v = if (wAcc > 1e-4f) acc / wAcc else acc
                    val pcm = (v * PCM_SCALE).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    outHopBytes[outPos++] = (pcm and 0xFF).toByte()
                    outHopBytes[outPos++] = ((pcm ushr 8) and 0xFF).toByte()
                }
            }
            out.write(outHopBytes, 0, outPos)
            framesWritten += framesToEmit.toLong()

            // Carry trailing half of current FFT frame into overlap buffers for next hop
            for (ch in 0 until channels) {
                val st = states[ch]
                for (i in 0 until HOP_SIZE) {
                    val w = hannWindow[HOP_SIZE + i]
                    overlapOut[ch][i] = st.re[HOP_SIZE + i] * w
                    overlapWeight[ch][i] = w * w
                }
            }
        }
    }

    private fun readFrames(
        input: BufferedInputStream,
        byteBuf: ByteArray,
        dest: Array<FloatArray>,
        destOffset: Int,
        maxFrames: Int,
        channels: Int,
        blockAlign: Int
    ): Int {
        val wantBytes = maxFrames * blockAlign
        var filled = 0
        while (filled < wantBytes) {
            val n = input.read(byteBuf, filled, wantBytes - filled)
            if (n <= 0) break
            filled += n
        }
        val framesRead = filled / blockAlign
        var pos = 0
        for (i in 0 until framesRead) {
            for (ch in 0 until channels) {
                val s = (byteBuf[pos].toInt() and 0xFF) or (byteBuf[pos + 1].toInt() shl 8)
                dest[ch][destOffset + i] = s.toShort() / PCM_SCALE
                pos += 2
            }
        }
        return framesRead
    }

    private fun estimateNoiseSpectrumStreaming(
        wavFile: File,
        channels: Int,
        totalFrames: Long,
        blockAlign: Int
    ): Array<FloatArray> {
        if (totalFrames < FFT_SIZE) return Array(channels) { FloatArray(BINS) }

        val maxStartFrame = totalFrames - FFT_SIZE
        val hopStep = maxOf(HOP_SIZE.toLong(), maxStartFrame / MAX_PROFILE_WINDOWS.toLong())
        val energies = ArrayList<Pair<Long, Double>>(MAX_PROFILE_WINDOWS + 2)
        val byteBuf = ByteArray(FFT_SIZE * blockAlign)
        val chBufs = Array(channels) { FloatArray(FFT_SIZE) }
        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)

        RandomAccessFile(wavFile, "r").use { raf ->
            var startFrame = 0L
            while (startFrame <= maxStartFrame && energies.size < MAX_PROFILE_WINDOWS) {
                raf.seek(WavFileFormat.HEADER_SIZE_BYTES + startFrame * blockAlign.toLong())
                raf.readFully(byteBuf)
                var sumSq = 0.0
                var pos = 0
                for (i in 0 until FFT_SIZE) {
                    for (ch in 0 until channels) {
                        val s = (byteBuf[pos].toInt() and 0xFF) or (byteBuf[pos + 1].toInt() shl 8)
                        val v = s.toShort() / PCM_SCALE
                        sumSq += (v * v).toDouble()
                        pos += 2
                    }
                }
                energies.add(startFrame to sumSq / (FFT_SIZE * channels))
                startFrame += hopStep
            }

            if (energies.isEmpty()) return Array(channels) { FloatArray(BINS) }

            energies.sortBy { it.second }
            val noiseCount = maxOf(1, minOf(MAX_NOISE_WINDOWS, (energies.size * 0.2f).toInt()))
            val noiseMags = Array(channels) { FloatArray(BINS) }

            for (idx in 0 until noiseCount) {
                raf.seek(WavFileFormat.HEADER_SIZE_BYTES + energies[idx].first * blockAlign.toLong())
                raf.readFully(byteBuf)
                var pos = 0
                for (i in 0 until FFT_SIZE) {
                    for (ch in 0 until channels) {
                        val s = (byteBuf[pos].toInt() and 0xFF) or (byteBuf[pos + 1].toInt() shl 8)
                        chBufs[ch][i] = (s.toShort() / PCM_SCALE) * hannWindow[i]
                        pos += 2
                    }
                }
                for (ch in 0 until channels) {
                    System.arraycopy(chBufs[ch], 0, re, 0, FFT_SIZE)
                    im.fill(0f)
                    fft(re, im, inverse = false)
                    for (k in 0 until BINS) {
                        noiseMags[ch][k] += sqrt(re[k] * re[k] + im[k] * im[k])
                    }
                }
            }

            val invCount = 1f / noiseCount
            for (ch in 0 until channels) {
                for (k in 0 until BINS) {
                    noiseMags[ch][k] *= invCount
                }
            }
            return noiseMags
        }
    }

    private fun estimateNoiseSpectrumInMemory(input: ShortArray): FloatArray {
        val frameEnergies = ArrayList<Pair<Int, Float>>()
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

        frameEnergies.sortBy { it.second }
        val noiseFrameCount = maxOf(1, minOf(MAX_NOISE_WINDOWS, (frameEnergies.size * 0.2f).toInt()))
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
        for (k in 0 until BINS) noiseMag[k] *= invCount
        return noiseMag
    }

    private fun skipWavHeader(input: BufferedInputStream) {
        var skipped = 0L
        while (skipped < WavFileFormat.HEADER_SIZE_BYTES) {
            val s = input.skip(WavFileFormat.HEADER_SIZE_BYTES - skipped)
            if (s <= 0L) break
            skipped += s
        }
    }

    private class ChannelDspState(private val noiseMag: FloatArray) {
        val re = FloatArray(FFT_SIZE)
        private val im = FloatArray(FFT_SIZE)
        private val rawGain = FloatArray(BINS)
        private val prevGain = FloatArray(BINS) { 1f }

        fun processFrame() {
            for (i in 0 until FFT_SIZE) {
                re[i] *= hannWindow[i]
                im[i] = 0f
            }
            fft(re, im, inverse = false)

            // Compute raw Wiener gains
            for (k in 0 until BINS) {
                val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                val noise = noiseMag[k] * OVER_SUBTRACTION
                val power = mag * mag
                val noisePower = noise * noise
                rawGain[k] = if (power > 1e-12f) {
                    ((power - noisePower) / power).coerceIn(MIN_GAIN, 1f)
                } else {
                    MIN_GAIN
                }
            }

            // 3-bin frequency smoothing + asymmetric attack/release temporal smoothing
            for (k in 0 until BINS) {
                val prevBin = rawGain[(k - 1).coerceAtLeast(0)]
                val currBin = rawGain[k]
                val nextBin = rawGain[(k + 1).coerceAtMost(BINS - 1)]
                val freqSmoothed = 0.2f * prevBin + 0.6f * currBin + 0.2f * nextBin

                val prev = prevGain[k]
                val alpha = if (freqSmoothed > prev) ATTACK_SMOOTHING else RELEASE_SMOOTHING
                val gain = alpha * prev + (1f - alpha) * freqSmoothed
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
        }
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
