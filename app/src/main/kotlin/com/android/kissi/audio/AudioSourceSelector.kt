package com.android.kissi.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build

data class AudioSourceCandidate(
    val sourceId: Int,
    val displayName: String
)

data class OpenedAudioRecorder(
    val recorder: AudioRecord,
    val sourceId: Int,
    val sourceName: String
)

/**
 * Selects the cleanest available Android microphone source:
 * `UNPROCESSED` (when supported by device) -> `VOICE_RECOGNITION` -> `MIC`.
 */
object AudioSourceSelector {

    /**
     * Shared gentle detector preamp gain so calibration and live recording match 1:1.
     * The original recorded WAV file is never amplified or modified.
     */
    fun detectorGainForSource(sourceName: String): Float = when (sourceName) {
        "UNPROCESSED" -> 2.2f
        "VOICE_RECOGNITION" -> 1.35f
        else -> 1.0f
    }

    fun supportsUnprocessed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        return audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
            ?.equals("true", ignoreCase = true) == true
    }

    fun candidates(context: Context): List<AudioSourceCandidate> = buildList {
        if (supportsUnprocessed(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            add(AudioSourceCandidate(MediaRecorder.AudioSource.UNPROCESSED, "UNPROCESSED"))
        }
        add(AudioSourceCandidate(MediaRecorder.AudioSource.VOICE_RECOGNITION, "VOICE_RECOGNITION"))
        add(AudioSourceCandidate(MediaRecorder.AudioSource.MIC, "MIC"))
    }

    @SuppressLint("MissingPermission")
    fun openBestRecorder(
        context: Context,
        sampleRateHz: Int,
        channelConfig: Int,
        audioFormat: Int,
        bufferSizeBytes: Int
    ): OpenedAudioRecorder {
        var lastError: Throwable? = null
        for (candidate in candidates(context)) {
            var recorder: AudioRecord? = null
            try {
                recorder = AudioRecord(
                    candidate.sourceId,
                    sampleRateHz,
                    channelConfig,
                    audioFormat,
                    bufferSizeBytes
                )
                if (recorder.state == AudioRecord.STATE_INITIALIZED) {
                    return OpenedAudioRecorder(
                        recorder = recorder,
                        sourceId = candidate.sourceId,
                        sourceName = candidate.displayName
                    )
                }
                recorder.release()
            } catch (t: Throwable) {
                lastError = t
                try {
                    recorder?.release()
                } catch (_: Throwable) {
                    // Best-effort cleanup
                }
            }
        }
        throw IllegalStateException(
            "Unable to initialize AudioRecord with any supported audio source.",
            lastError
        )
    }
}
