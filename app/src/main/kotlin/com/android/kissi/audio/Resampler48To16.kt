package com.android.kissi.audio

import com.android.kissi.core.AudioFormatSpec
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Stateful anti-aliased 3:1 FIR resampler converting 48 kHz mono PCM-16 samples
 * into contiguous 20 ms 16 kHz normalized float frames (320 samples each).
 *
 * Designed for continuous chunk-by-chunk fan-out without phase glitches or frame loss.
 */
class Resampler48To16(
    private val outputFrameSize: Int = AudioFormatSpec.REQUIRED_SAMPLE_RATE_HZ *
        AudioFormatSpec.DEFAULT_FRAME_DURATION_MS / 1000,
    private val onFrame: (FloatArray) -> Unit
) {
    private val taps: FloatArray = buildHammingSincLowPass(
        tapCount = FILTER_TAPS,
        cutoffRatio = CUTOFF_HZ / INPUT_SAMPLE_RATE_HZ
    )
    private val history = FloatArray(FILTER_TAPS)
    private var historyWriteIndex = 0
    private var decimationCounter = 0

    private var outBuffer = FloatArray(outputFrameSize)
    private var outFilled = 0

    /** Processes a chunk of 48 kHz mono PCM-16 samples and emits complete 16 kHz frames. */
    fun process(pcm48: ShortArray, count: Int = pcm48.size) {
        val limit = count.coerceIn(0, pcm48.size)
        for (i in 0 until limit) {
            val sample = (pcm48[i] / PCM_16_DIVISOR).coerceIn(-1f, 1f)
            pushSample(sample)
        }
    }

    /** Processes interleaved 48 kHz stereo PCM-16 samples, downmixing cleanly to mono 16 kHz frames. */
    fun processStereoInterleaved(pcm48Stereo: ShortArray, sampleCount: Int = pcm48Stereo.size) {
        val limit = sampleCount.coerceIn(0, pcm48Stereo.size)
        var i = 0
        while (i + 1 < limit) {
            val mono = ((pcm48Stereo[i].toInt() + pcm48Stereo[i + 1].toInt()) * 0.5f / PCM_16_DIVISOR)
                .coerceIn(-1f, 1f)
            pushSample(mono)
            i += 2
        }
    }

    /** Processes a chunk of 48 kHz mono normalized float samples. */
    fun processFloats(samples48: FloatArray, count: Int = samples48.size) {
        val limit = count.coerceIn(0, samples48.size)
        for (i in 0 until limit) {
            pushSample(samples48[i].coerceIn(-1f, 1f))
        }
    }

    fun reset() {
        history.fill(0f)
        historyWriteIndex = 0
        decimationCounter = 0
        outBuffer.fill(0f)
        outFilled = 0
    }

    private fun pushSample(sample: Float) {
        history[historyWriteIndex] = sample
        if (decimationCounter == 0) {
            var acc = 0f
            var readIdx = historyWriteIndex
            for (k in 0 until FILTER_TAPS) {
                acc += taps[k] * history[readIdx]
                readIdx--
                if (readIdx < 0) readIdx = FILTER_TAPS - 1
            }
            outBuffer[outFilled++] = acc.coerceIn(-1f, 1f)
            if (outFilled == outputFrameSize) {
                val frame = outBuffer
                outBuffer = FloatArray(outputFrameSize)
                outFilled = 0
                onFrame(frame)
            }
        }
        historyWriteIndex++
        if (historyWriteIndex == FILTER_TAPS) historyWriteIndex = 0
        decimationCounter++
        if (decimationCounter == DECIMATION_FACTOR) decimationCounter = 0
    }

    companion object {
        const val INPUT_SAMPLE_RATE_HZ = 48_000f
        const val DECIMATION_FACTOR = 3
        private const val FILTER_TAPS = 63
        private const val CUTOFF_HZ = 6_600f
        private const val PCM_16_DIVISOR = 32768.0f

        private fun buildHammingSincLowPass(tapCount: Int, cutoffRatio: Float): FloatArray {
            val mid = (tapCount - 1) / 2.0
            val coeffs = FloatArray(tapCount)
            var sum = 0.0
            for (n in 0 until tapCount) {
                val x = n - mid
                val sinc = if (x == 0.0) {
                    2.0 * cutoffRatio
                } else {
                    sin(2.0 * PI * cutoffRatio * x) / (PI * x)
                }
                // Blackman window for deeper stopband attenuation above 8 kHz Nyquist
                val ratio = n.toDouble() / (tapCount - 1)
                val window = 0.42 - 0.5 * cos(2.0 * PI * ratio) + 0.08 * cos(4.0 * PI * ratio)
                val v = sinc * window
                coeffs[n] = v.toFloat()
                sum += v
            }
            // Normalize DC gain to 1.0
            val invSum = if (sum != 0.0) (1.0 / sum).toFloat() else 1f
            for (n in 0 until tapCount) {
                coeffs[n] *= invSum
            }
            return coeffs
        }
    }
}
