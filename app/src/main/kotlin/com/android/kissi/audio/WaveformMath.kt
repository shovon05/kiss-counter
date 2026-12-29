package com.android.kissi.audio

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Pure JVM waveform amplitude calculation for live meters and library timelines.
 */
object WaveformMath {
    private const val PCM_16_DIVISOR = 32768f

    /**
     * Computes a responsive, perceptually dB-mapped level in `[0.04f, 1f]` for a PCM-16 chunk.
     * Quiet speech and soft kisses (around -40 to -24 dBFS on UNPROCESSED mics) move bars visibly.
     */
    fun computeBarLevel(samples: ShortArray, count: Int = samples.size): Float {
        val limit = count.coerceIn(0, samples.size)
        if (limit == 0) return 0.04f
        var sumSq = 0.0
        var peak = 0
        for (i in 0 until limit) {
            val s = samples[i].toInt()
            val mag = abs(s)
            if (mag > peak) peak = mag
            val n = s / PCM_16_DIVISOR
            sumSq += (n * n).toDouble()
        }
        val rms = sqrt(sumSq / limit).toFloat().coerceAtLeast(1e-6f)
        val peakNorm = (peak / PCM_16_DIVISOR).coerceAtLeast(1e-6f)
        // Map -54 dBFS.. -6 dBFS onto 0..1 using perceptual loudness curve
        val db = (20.0 * log10(maxOf(rms, peakNorm * 0.55f).toDouble())).toFloat()
        val mapped = ((db - MIN_DB) / (MAX_DB - MIN_DB)).coerceIn(0f, 1f)
        // Slight visual curve so normal voice sits comfortably mid-height while kisses pop
        return (0.04f + mapped * mapped * 0.25f + mapped * 0.71f).coerceIn(0.04f, 1f)
    }

    private const val MIN_DB = -54f
    private const val MAX_DB = -6f

    /**
     * Extracts [barCount] normalized peak bars from a PCM-16 WAV file without loading
     * the whole recording into memory.
     */
    fun extractWaveformBars(file: File, barCount: Int = 72): List<Float> {
        if (barCount <= 0 || !file.exists()) return emptyList()
        val format = WavFileFormat.readFormat(file) ?: return emptyList()
        val blockAlign = format.blockAlign.coerceAtLeast(2)
        val totalFrames = format.dataSizeBytes / blockAlign.toLong()
        if (totalFrames <= 0L) return emptyList()

        val bars = FloatArray(barCount)
        val readBuffer = ByteArray(4096)
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val framesPerBar = maxOf(1L, totalFrames / barCount)
                for (barIdx in 0 until barCount) {
                    val startFrame = barIdx * framesPerBar
                    if (startFrame >= totalFrames) break
                    val remaining = totalFrames - startFrame
                    val windowFrames = minOf(framesPerBar, remaining)
                    // Stride inside long bars so loading 30-min WAV waveforms stays instant
                    val stride = maxOf(1L, windowFrames / 256L)
                    var maxAmp = 0f

                    if (stride == 1L && windowFrames * blockAlign.toLong() <= readBuffer.size) {
                        val byteLen = (windowFrames * blockAlign.toLong()).toInt()
                        raf.seek(WavFileFormat.HEADER_SIZE_BYTES + startFrame * blockAlign.toLong())
                        raf.readFully(readBuffer, 0, byteLen)
                        var j = 0
                        while (j + 1 < byteLen) {
                            val s = (readBuffer[j].toInt() and 0xFF) or
                                (readBuffer[j + 1].toInt() shl 8)
                            val amp = abs(s.toShort().toInt()) / PCM_16_DIVISOR
                            if (amp > maxAmp) maxAmp = amp
                            j += 2
                        }
                    } else {
                        var offset = 0L
                        val frameBytes = ByteArray(blockAlign)
                        while (offset < windowFrames) {
                            raf.seek(WavFileFormat.HEADER_SIZE_BYTES + (startFrame + offset) * blockAlign.toLong())
                            raf.readFully(frameBytes, 0, blockAlign)
                            var j = 0
                            while (j + 1 < blockAlign) {
                                val s = (frameBytes[j].toInt() and 0xFF) or
                                    (frameBytes[j + 1].toInt() shl 8)
                                val amp = abs(s.toShort().toInt()) / PCM_16_DIVISOR
                                if (amp > maxAmp) maxAmp = amp
                                j += 2
                            }
                            offset += stride
                        }
                    }
                    bars[barIdx] = maxAmp.coerceIn(0.05f, 1f)
                }
            }
            bars.toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
