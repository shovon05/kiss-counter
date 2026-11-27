package com.shovon.kisscounter.core

/**
 * Categorized error codes emitted by [KissEngine] via `onError`.
 */
enum class ErrorCode {
    /** Audio stream violates required format constraints (16 kHz, mono, PCM-16, live mic). */
    INVALID_AUDIO_FORMAT,

    /** Audio input source failed to start or initialize (e.g., missing permission or hardware busy). */
    AUDIO_SOURCE_START_FAILED,

    /** Audio input source failed while streaming frames. */
    AUDIO_READ_FAILED,

    /** Invalid engine lifecycle or frame input state. */
    INVALID_STATE,

    /** Unexpected internal exception during audio processing. */
    UNEXPECTED_ERROR
}

/**
 * Structured error payload emitted before the engine halts in [EngineState.ERROR].
 */
data class EngineError(
    val code: ErrorCode,
    val message: String,
    val cause: Throwable? = null
)
