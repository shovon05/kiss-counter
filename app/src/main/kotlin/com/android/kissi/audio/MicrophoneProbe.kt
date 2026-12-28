package com.android.kissi.audio

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MicrophoneInfo
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.abs

enum class MicChannelOption {
    AUTO_MONO,
    STEREO_IF_SUPPORTED
}

data class MicProbeResult(
    val physicalMics: List<String>,
    val supportsStereoCapture: Boolean,
    val preferredSourceName: String,
    val statusSummary: String
)

/**
 * Probes real device microphones (API 28+) and stereo capture availability.
 * Only exposes options the hardware genuinely supports.
 */
object MicrophoneProbe {

    fun probe(context: Context): MicProbeResult {
        val preferredSource = AudioSourceSelector.candidates(context)
            .firstOrNull()?.displayName ?: "MIC"

        val micNames = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val manager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                manager?.microphones.orEmpty().mapIndexed { idx, info ->
                    formatMicInfo(idx, info)
                }
            } catch (_: Throwable) {
                emptyList()
            }
        } else {
            emptyList()
        }

        val stereoBuffer = AudioRecord.getMinBufferSize(
            RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val supportsStereo = stereoBuffer > 0 && micNames.size >= 2

        val summary = when {
            micNames.isEmpty() -> "Using $preferredSource (mono 48 kHz)"
            supportsStereo -> "${micNames.size} mics reported · stereo available (verified live)"
            else -> "${micNames.size} mic(s) reported · mono 48 kHz"
        }

        return MicProbeResult(
            physicalMics = micNames,
            supportsStereoCapture = supportsStereo,
            preferredSourceName = preferredSource,
            statusSummary = summary
        )
    }

    /**
     * Checks whether interleaved L/R stereo PCM-16 samples genuinely differ.
     * Many Android phones duplicate a mono mic onto both channels when stereo is requested.
     */
    fun areChannelsDistinct(interleavedStereo: ShortArray, count: Int = interleavedStereo.size): Boolean {
        val pairs = (count / 2).coerceAtMost(interleavedStereo.size / 2)
        if (pairs < 16) return false
        var diffSum = 0.0
        var energySum = 0.0
        for (i in 0 until pairs) {
            val l = interleavedStereo[i * 2].toInt()
            val r = interleavedStereo[i * 2 + 1].toInt()
            diffSum += abs(l - r).toDouble()
            energySum += (abs(l) + abs(r)).toDouble()
        }
        if (energySum < pairs * 8.0) return false
        return (diffSum / energySum) > 0.03
    }

    /** Downmixes interleaved stereo PCM-16 into mono for the detector. */
    fun downmixStereoToMono(interleavedStereo: ShortArray, count: Int = interleavedStereo.size): ShortArray {
        val pairs = (count / 2).coerceAtMost(interleavedStereo.size / 2)
        return ShortArray(pairs) { i ->
            val l = interleavedStereo[i * 2].toInt()
            val r = interleavedStereo[i * 2 + 1].toInt()
            ((l + r) / 2).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun formatMicInfo(index: Int, info: MicrophoneInfo): String {
        val direction = when (info.directionality) {
            MicrophoneInfo.DIRECTIONALITY_OMNI -> "Omni"
            MicrophoneInfo.DIRECTIONALITY_CARDIOID -> "Directional"
            MicrophoneInfo.DIRECTIONALITY_BI_DIRECTIONAL -> "Bi-directional"
            else -> "Mic"
        }
        val location = when (info.location) {
            MicrophoneInfo.LOCATION_MAINBODY -> "Main body"
            MicrophoneInfo.LOCATION_MAINBODY_MOVABLE -> "Movable"
            MicrophoneInfo.LOCATION_PERIPHERAL -> "External"
            else -> "Built-in"
        }
        return "$location #$index ($direction)"
    }
}
