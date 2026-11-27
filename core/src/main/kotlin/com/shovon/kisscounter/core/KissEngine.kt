package com.shovon.kisscounter.core

/**
 * Immutable event emitted when a kiss acoustic event is confirmed.
 *
 * @property timestampMillis Epoch timestamp in milliseconds when the event was confirmed.
 * @property confidence Aggregated detector confidence in `[0.0f, 1.0f]`.
 * @property count Updated cumulative kiss count after incrementing for this event.
 * @property durationMillis Estimated duration of the detected kiss burst in milliseconds.
 */
data class KissEvent(
    val timestampMillis: Long,
    val confidence: Float,
    val count: Int = 0,
    val durationMillis: Long = 0L
)

/**
 * Platform-agnostic public interface for the Kiss Counter engine.
 *
 * Exposes lifecycle controls, counter state, sensitivity tuning, and event callbacks
 * as specified in `docs/ENGINE_API.md`.
 */
interface KissEngine {

    /** Starts audio capture and real-time kiss detection. */
    fun start()

    /** Stops audio capture, clears queued frames, and releases resources. */
    fun stop()

    /** Resets the internal kiss counter to zero (and recovers from [EngineState.ERROR] to [EngineState.IDLE]). */
    fun resetCount()

    /** Sets the initial count (e.g., when restoring persisted count on app startup). */
    fun setInitialCount(count: Int)

    /** Returns `true` if the engine is currently in [EngineState.RUNNING]. */
    fun isRunning(): Boolean

    /** Returns the current cumulative count of confirmed kiss events. */
    fun getKissCount(): Int

    /** Returns the current [EngineState] of the engine. */
    fun getState(): EngineState

    /**
     * Adjusts detection sensitivity in `[0.0f, 1.0f]`.
     * `0.0f` = strictest (fewer false positives), `0.5f` = balanced default, `1.0f` = most sensitive.
     */
    fun setSensitivity(sensitivity: Float)

    /** Registers a callback invoked when a kiss event is confirmed. */
    fun setOnKissDetectedListener(listener: ((KissEvent) -> Unit)?)

    /** Registers a callback invoked whenever [EngineState] transitions. */
    fun setOnEngineStateChangedListener(listener: ((EngineState) -> Unit)?)

    /** Registers a callback invoked when a fatal or recoverable [EngineError] occurs. */
    fun setOnErrorListener(listener: ((EngineError) -> Unit)?)

    /** Registers an optional callback receiving normalized RMS microphone levels in `[0.0f, 1.0f]`. */
    fun setOnAudioLevelListener(listener: ((Float) -> Unit)?) {}
}
