package com.shovon.kisscounter.core

/**
 * Public lifecycle state of [KissEngine].
 *
 * Transitions are explicit and deterministic as defined in `docs/ENGINE_LIFECYCLE.md`.
 */
enum class EngineState {
    /** Engine is initialized (or reset from error) and ready to start. */
    IDLE,

    /** Engine is actively capturing and analyzing microphone audio. */
    RUNNING,

    /** Engine was explicitly stopped by the caller. */
    STOPPED,

    /** Engine encountered an unrecoverable error and halted safely. */
    ERROR
}
