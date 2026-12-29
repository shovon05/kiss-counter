package com.android.kissi.audio

import java.util.Locale

enum class RecordingMode {
    VOICE_ONLY,
    VOICE_AND_KISS
}

enum class RecordingStatus {
    IDLE,
    RECORDING,
    PAUSED,
    ERROR
}

data class KissMarker(
    val timestampMs: Long,
    val confidence: Float
)

data class RecordingMetadata(
    val id: String,
    val title: String,
    val fileName: String,
    val createdAtMs: Long,
    val durationMs: Long,
    val sampleRateHz: Int = DEFAULT_SAMPLE_RATE_HZ,
    val channels: Int = DEFAULT_CHANNELS,
    val mode: RecordingMode = RecordingMode.VOICE_AND_KISS,
    val kissMarkers: List<KissMarker> = emptyList(),
    val audioSourceName: String = "MIC",
    val sizeBytes: Long = 0L,
    val denoisedFileName: String? = null
) {
    val kissCount: Int get() = kissMarkers.size
    val hasDenoisedCopy: Boolean get() = !denoisedFileName.isNullOrBlank()

    companion object {
        const val DEFAULT_SAMPLE_RATE_HZ = 48_000
        const val DEFAULT_CHANNELS = 1
    }
}

data class LiveRecordingState(
    val status: RecordingStatus = RecordingStatus.IDLE,
    val mode: RecordingMode = RecordingMode.VOICE_AND_KISS,
    val activeRecordingId: String? = null,
    val elapsedMs: Long = 0L,
    val audioLevel: Float = 0f,
    val waveformBars: List<Float> = emptyList(),
    val kissMarkers: List<KissMarker> = emptyList(),
    val lastMatchPercent: Int? = null,
    val burstTrigger: Int = 0,
    val audioSourceName: String = "MIC",
    val sampleRateHz: Int = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
    val channels: Int = RecordingMetadata.DEFAULT_CHANNELS,
    val noticeMessage: String? = null,
    val errorMessage: String? = null,
    val lastFinishedRecordingId: String? = null
)

fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun formatFileSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.0f KB", safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
    }
}

fun sanitizeExportBaseName(rawTitle: String): String {
    val cleaned = rawTitle
        .trim()
        .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}\\s]+"), "_")
        .replace(Regex("_+"), "_")
        .trim('_', '.')
    return cleaned.ifEmpty { "kiss_recording" }.take(64)
}
