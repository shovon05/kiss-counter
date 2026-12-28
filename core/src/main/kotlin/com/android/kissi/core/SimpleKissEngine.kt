package com.android.kissi.core

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Default thread-safe [KissEngine] implementation using a producer-consumer pipeline.
 *
 * Implements the architecture defined in `docs/DATA_FLOW.md`, `docs/ENGINE_LIFECYCLE.md`,
 * and `docs/AUDIO_CONSTRAINTS.md`:
 * - Audio Thread pushes incoming frames into a bounded FIFO queue (dropping oldest on overflow).
 * - Processing Thread drains frames, runs [KissDetector], and updates the kiss count exclusively.
 * - Invalid audio formats or source failures emit `onError`, clean up resources, and enter [EngineState.ERROR].
 */
class SimpleKissEngine(
    private val audioSource: AudioInputSource,
    private val detector: KissDetector = KissDetector(),
    private val queueCapacity: Int = DEFAULT_QUEUE_CAPACITY,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val allowFileSources: Boolean = true
) : KissEngine {

    private val state = AtomicReference(EngineState.IDLE)
    private val kissCount = AtomicInteger(0)
    private val lifecycleLock = Any()

    // Bounded FIFO queue decoupling audio capture from DSP analysis
    private val frameQueue = ArrayBlockingQueue<FloatArray>(queueCapacity)

    @Volatile
    private var processingThread: Thread? = null

    @Volatile
    private var processingActive = false

    @Volatile
    private var kissListener: ((KissEvent) -> Unit)? = null

    @Volatile
    private var stateListener: ((EngineState) -> Unit)? = null

    @Volatile
    private var errorListener: ((EngineError) -> Unit)? = null

    @Volatile
    private var audioLevelListener: ((Float) -> Unit)? = null

    override fun start() {
        synchronized(lifecycleLock) {
            val current = state.get()
            if (current != EngineState.IDLE && current != EngineState.STOPPED) {
                return
            }

            // Enforce AUDIO_CONSTRAINTS.md before starting capture
            val formatError = audioSource.formatSpec.validate(allowFileSource = allowFileSources)
            if (formatError != null) {
                emitErrorAndHaltLocked(formatError)
                return
            }

            frameQueue.clear()
            detector.start()
            processingActive = true

            val worker = Thread({ runProcessingLoop() }, "KissEngine-Processor").apply {
                isDaemon = true
            }
            processingThread = worker
            worker.start()

            audioSource.setOnAudioFrameListener { frame ->
                enqueueFrame(frame)
            }
            audioSource.setOnErrorListener { error ->
                handleSourceError(error)
            }

            try {
                audioSource.start()
                transitionState(EngineState.RUNNING)
            } catch (t: Throwable) {
                val startError = EngineError(
                    code = ErrorCode.AUDIO_SOURCE_START_FAILED,
                    message = t.message ?: "Failed to start audio input source.",
                    cause = t
                )
                emitErrorAndHaltLocked(startError)
            }
        }
    }

    override fun stop() {
        val threadToJoin: Thread?
        synchronized(lifecycleLock) {
            if (state.get() != EngineState.RUNNING) {
                return
            }

            // Follow DATA_FLOW.md shutdown sequence:
            // audio stops -> queue cleared -> processing finishes -> cleanup before state change
            safeStopAudioSource()
            frameQueue.clear()
            processingActive = false
            threadToJoin = processingThread
            processingThread = null
            threadToJoin?.interrupt()
        }

        // Join outside lock if called from another thread to prevent deadlocks with error callbacks
        if (threadToJoin != null && Thread.currentThread() !== threadToJoin) {
            try {
                threadToJoin.join(STOP_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        synchronized(lifecycleLock) {
            if (state.get() == EngineState.RUNNING) {
                detector.reset()
                transitionState(EngineState.STOPPED)
            }
        }
    }

    override fun resetCount() {
        synchronized(lifecycleLock) {
            kissCount.set(0)
            if (state.get() == EngineState.ERROR) {
                detector.reset()
                transitionState(EngineState.IDLE)
            }
        }
    }

    override fun setInitialCount(count: Int) {
        kissCount.set(count.coerceAtLeast(0))
    }

    override fun isRunning(): Boolean = state.get() == EngineState.RUNNING

    override fun getKissCount(): Int = kissCount.get()

    override fun getState(): EngineState = state.get()

    override fun setSensitivity(sensitivity: Float) {
        detector.setSensitivity(sensitivity)
    }

    override fun setOnKissDetectedListener(listener: ((KissEvent) -> Unit)?) {
        this.kissListener = listener
    }

    override fun setOnEngineStateChangedListener(listener: ((EngineState) -> Unit)?) {
        this.stateListener = listener
    }

    override fun setOnErrorListener(listener: ((EngineError) -> Unit)?) {
        this.errorListener = listener
    }

    override fun setOnAudioLevelListener(listener: ((Float) -> Unit)?) {
        this.audioLevelListener = listener
    }

    /**
     * Drains all currently queued frames synchronously. Useful for deterministic testing.
     */
    internal fun flushPendingFramesForTest(timeoutMs: Long = 1000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (frameQueue.isNotEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
        }
    }

    private fun enqueueFrame(frame: FloatArray) {
        if (!processingActive) return
        // Copy defensive array or store directly; drop oldest if bounded queue is full
        while (!frameQueue.offer(frame)) {
            frameQueue.poll()
        }
    }

    private fun runProcessingLoop() {
        while (processingActive) {
            val frame = try {
                frameQueue.take()
            } catch (_: InterruptedException) {
                if (!processingActive) break
                continue
            }

            if (!processingActive) break
            processSingleFrame(frame)
        }
    }

    private fun processSingleFrame(frame: FloatArray) {
        if (state.get() != EngineState.RUNNING) return

        try {
            val result = detector.analyzeFrame(frame)
            // Normalize RMS slightly for smooth UI visualization in [0.0f, 1.0f]
            audioLevelListener?.invoke(min(1f, result.features.rms * 3.5f))

            if (result.detected) {
                val updatedCount = kissCount.incrementAndGet()
                val event = KissEvent(
                    timestampMillis = clockMillis(),
                    confidence = result.confidence,
                    count = updatedCount,
                    durationMillis = result.durationMillis
                )
                kissListener?.invoke(event)
            }
        } catch (t: Throwable) {
            val error = EngineError(
                code = ErrorCode.INVALID_STATE,
                message = t.message ?: "Failed to analyze audio frame.",
                cause = t
            )
            handleSourceError(error)
        }
    }

    private fun handleSourceError(error: EngineError) {
        synchronized(lifecycleLock) {
            if (state.get() == EngineState.ERROR) return
            emitErrorAndHaltLocked(error)
        }
    }

    private fun emitErrorAndHaltLocked(error: EngineError) {
        // Emit error BEFORE shutdown per AUDIO_CONSTRAINTS.md & ENGINE_LIFECYCLE.md
        errorListener?.invoke(error)
        safeStopAudioSource()
        frameQueue.clear()
        processingActive = false
        processingThread?.interrupt()
        processingThread = null
        detector.fail()
        transitionState(EngineState.ERROR)
    }

    private fun safeStopAudioSource() {
        try {
            audioSource.setOnAudioFrameListener(null)
            audioSource.setOnErrorListener(null)
            audioSource.stop()
        } catch (_: Throwable) {
            // Best-effort cleanup during shutdown
        }
    }

    private fun transitionState(newState: EngineState) {
        val previous = state.getAndSet(newState)
        if (previous != newState) {
            stateListener?.invoke(newState)
        }
    }

    companion object {
        const val DEFAULT_QUEUE_CAPACITY = 64
        private const val STOP_JOIN_TIMEOUT_MS = 500L
    }
}
