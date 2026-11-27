package com.shovon.kisscounter.core

/**
 * Internal operational state machine of [KissDetector].
 *
 * Follows `docs/ENGINE_STATE_MACHINE.md`:
 * - `INITIALIZED -> LISTENING`
 * - `LISTENING -> ANALYZING`
 * - `ANALYZING -> COOLDOWN` (kiss confirmed; counter increments only on this transition)
 * - `ANALYZING -> LISTENING` (candidate rejected)
 * - `COOLDOWN -> LISTENING`
 * - `ANY -> ERROR`
 * - `ERROR -> INITIALIZED` (on explicit reset only)
 */
enum class DetectorState {
    /** Detector created and ready, no audio flowing yet. */
    INITIALIZED,

    /** Actively monitoring audio frames and updating adaptive noise floor. */
    LISTENING,

    /** Candidate acoustic burst detected; aggregating frames to confirm or reject. */
    ANALYZING,

    /** Kiss confirmed; ignoring input briefly to prevent double-counting. */
    COOLDOWN,

    /** Fatal detector or input error encountered; halted until reset. */
    ERROR
}
