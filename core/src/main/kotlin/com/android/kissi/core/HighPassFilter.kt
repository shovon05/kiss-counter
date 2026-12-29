package com.android.kissi.core

import kotlin.math.PI

/**
 * Lightweight single-pole IIR high-pass filter (DC & low-frequency rumble blocker).
 *
 * Used strictly on the detector's 16 kHz analysis copy so table bumps, wind,
 * handling thumps, and 50/60 Hz hum never steal kiss energy peaks or raise the
 * noise floor. Original recorded WAV files are never filtered.
 */
class HighPassFilter(
    sampleRateHz: Float = AudioFormatSpec.REQUIRED_SAMPLE_RATE_HZ.toFloat(),
    cutoffHz: Float = DEFAULT_CUTOFF_HZ
) {
    private val alpha: Float = run {
        val rc = 1.0 / (2.0 * PI * cutoffHz.coerceAtLeast(1f))
        val dt = 1.0 / sampleRateHz.coerceAtLeast(1f)
        (rc / (rc + dt)).toFloat().coerceIn(0.5f, 0.999f)
    }

    private var prevInput = 0f
    private var prevOutput = 0f

    /** Filters [frame] in place and returns it. */
    fun processInPlace(frame: FloatArray): FloatArray {
        var xPrev = prevInput
        var yPrev = prevOutput
        val a = alpha
        for (i in frame.indices) {
            val x = frame[i]
            val y = (a * (yPrev + x - xPrev)).coerceIn(-1f, 1f)
            frame[i] = y
            xPrev = x
            yPrev = y
        }
        prevInput = xPrev
        prevOutput = yPrev
        return frame
    }

    fun reset() {
        prevInput = 0f
        prevOutput = 0f
    }

    companion object {
        const val DEFAULT_CUTOFF_HZ = 75f
    }
}
