package com.android.kissi.core

/**
 * Supported PCM sample encodings for audio frames delivered to [KissEngine].
 */
enum class AudioEncoding {
    PCM_16BIT,
    PCM_8BIT,
    PCM_FLOAT
}

/**
 * Describes the audio stream format provided by an [AudioInputSource].
 *
 * Enforces the contract defined in `docs/AUDIO_CONSTRAINTS.md`:
 * - Sample rate: 16,000 Hz
 * - Channels: Mono (1)
 * - Encoding: PCM 16-bit signed little-endian (normalized to [-1.0, 1.0] floats)
 * - Source: Live microphone in production, or file-backed sources for tests/training/eval
 * - Frame duration: 20–30 ms (320–480 samples at 16 kHz)
 */
data class AudioFormatSpec(
    val sampleRateHz: Int = REQUIRED_SAMPLE_RATE_HZ,
    val channels: Int = REQUIRED_CHANNELS,
    val encoding: AudioEncoding = AudioEncoding.PCM_16BIT,
    val isLiveMicrophone: Boolean = true,
    val frameDurationMs: Int = DEFAULT_FRAME_DURATION_MS
) {
    /** Expected number of samples per contiguous audio frame. */
    val frameSizeSamples: Int
        get() = (sampleRateHz * frameDurationMs) / 1000

    /**
     * Validates this specification against `docs/AUDIO_CONSTRAINTS.md`.
     *
     * @param allowFileSource When `true`, accepts non-live sources (e.g., WAV files) for
     *   automated testing, evaluation, and training pipelines.
     * @return an [EngineError] describing the first violated constraint, or `null` if valid.
     */
    fun validate(allowFileSource: Boolean = true): EngineError? {
        if (sampleRateHz != REQUIRED_SAMPLE_RATE_HZ) {
            return EngineError(
                code = ErrorCode.INVALID_AUDIO_FORMAT,
                message = "Unsupported sample rate $sampleRateHz Hz; expected $REQUIRED_SAMPLE_RATE_HZ Hz."
            )
        }
        if (channels != REQUIRED_CHANNELS) {
            return EngineError(
                code = ErrorCode.INVALID_AUDIO_FORMAT,
                message = "Unsupported channel count $channels; expected mono ($REQUIRED_CHANNELS)."
            )
        }
        if (encoding != AudioEncoding.PCM_16BIT) {
            return EngineError(
                code = ErrorCode.INVALID_AUDIO_FORMAT,
                message = "Unsupported audio encoding $encoding; expected PCM_16BIT."
            )
        }
        if (!allowFileSource && !isLiveMicrophone) {
            return EngineError(
                code = ErrorCode.INVALID_AUDIO_FORMAT,
                message = "Audio source must be a live microphone."
            )
        }
        if (frameDurationMs !in MIN_FRAME_DURATION_MS..MAX_FRAME_DURATION_MS) {
            return EngineError(
                code = ErrorCode.INVALID_AUDIO_FORMAT,
                message = "Unsupported frame duration ${frameDurationMs}ms; expected ${MIN_FRAME_DURATION_MS}-${MAX_FRAME_DURATION_MS}ms."
            )
        }
        return null
    }

    companion object {
        const val REQUIRED_SAMPLE_RATE_HZ = 16_000
        const val REQUIRED_CHANNELS = 1
        const val MIN_FRAME_DURATION_MS = 20
        const val MAX_FRAME_DURATION_MS = 30
        const val DEFAULT_FRAME_DURATION_MS = 20
    }
}
