package com.shovon.kisscounter.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Deterministic mock [AudioInputSource] for unit tests, demos, and non-Android environments.
 *
 * Generates 16 kHz mono 20 ms (320-sample) frames matching [AudioFormatSpec] by default,
 * including realistic synthetic kiss lip-smack waveforms, voiced speech-like audio,
 * mechanical clicks, and silence.
 */
class MockAudioInputSource(
    override val formatSpec: AudioFormatSpec = AudioFormatSpec(),
    private val seed: Int = 42
) : AudioInputSource {

    private val random = Random(seed)
    private var listener: ((FloatArray) -> Unit)? = null
    private var errorListener: ((EngineError) -> Unit)? = null
    private var running = false

    override fun start() {
        running = true
    }

    override fun stop() {
        running = false
    }

    override fun setOnAudioFrameListener(listener: ((FloatArray) -> Unit)?) {
        this.listener = listener
    }

    override fun setOnErrorListener(listener: ((EngineError) -> Unit)?) {
        this.errorListener = listener
    }

    /** Returns whether the mock source is currently active. */
    fun isStarted(): Boolean = running

    /** Feeds an arbitrary raw PCM frame while the source is running. */
    fun feedAudio(frame: FloatArray) {
        if (!running) return
        listener?.invoke(frame)
    }

    /** Emits [frameCount] frames of low-level ambient room silence (~0.005 RMS). */
    fun emitSilence(frameCount: Int = 1) {
        if (!running) return
        val size = formatSpec.frameSizeSamples
        repeat(frameCount) {
            val frame = FloatArray(size) {
                (random.nextFloat() * 2f - 1f) * 0.008f
            }
            listener?.invoke(frame)
        }
    }

    /**
     * Emits a realistic synthetic kiss burst (~100 ms broadband lip-smack transient)
     * optionally followed by trailing silence frames so the detector can close the burst window.
     */
    fun emitKiss(
        burstFrames: Int = 5,
        amplitude: Float = 0.45f,
        includeTrailingSilence: Boolean = true
    ) {
        if (!running) return
        val size = formatSpec.frameSizeSamples
        val sampleRate = formatSpec.sampleRateHz.toFloat()

        for (frameIdx in 0 until burstFrames) {
            // Envelope: sharp lip-release attack peaking in frame 1..2 and decaying smoothly
            val progress = frameIdx.toFloat() / burstFrames.coerceAtLeast(1)
            val envelope = amplitude * exp(-2.2f * progress) * (0.65f + 0.5f * sin(PI * progress).toFloat())
            val frame = FloatArray(size) { i ->
                val t = (frameIdx * size + i) / sampleRate
                // Blend broadband lip-smack noise with 2.4 kHz & 3.8 kHz resonant burst
                val tone = 0.55f * sin(2.0 * PI * 2400.0 * t).toFloat() +
                    0.35f * sin(2.0 * PI * 3800.0 * t).toFloat()
                val noise = (random.nextFloat() * 2f - 1f) * 0.45f
                ((tone + noise) * envelope).coerceIn(-1f, 1f)
            }
            listener?.invoke(frame)
        }

        if (includeTrailingSilence) {
            emitSilence(TRAILING_SILENCE_FRAMES)
        }
    }

    /**
     * Emits a sustained low-frequency voiced speech-like signal (220 Hz + 440 Hz harmonics)
     * lasting [durationMs] to verify rejection of speech and continuous audio.
     */
    fun emitSpeech(durationMs: Long = 500L, amplitude: Float = 0.30f) {
        if (!running) return
        val frameMs = formatSpec.frameDurationMs.toLong()
        val frames = (durationMs / frameMs).toInt().coerceAtLeast(1)
        val size = formatSpec.frameSizeSamples
        val sampleRate = formatSpec.sampleRateHz.toFloat()

        for (frameIdx in 0 until frames) {
            val frame = FloatArray(size) { i ->
                val t = (frameIdx * size + i) / sampleRate
                val voiced = 0.7f * sin(2.0 * PI * 210.0 * t).toFloat() +
                    0.3f * sin(2.0 * PI * 420.0 * t).toFloat()
                (voiced * amplitude).coerceIn(-1f, 1f)
            }
            listener?.invoke(frame)
        }
        emitSilence(TRAILING_SILENCE_FRAMES)
    }

    /**
     * Emits a single ultra-short mechanical click (< 20 ms) to verify click rejection.
     */
    fun emitMechanicalClick(amplitude: Float = 0.75f) {
        if (!running) return
        val size = formatSpec.frameSizeSamples
        val frame = FloatArray(size) { i ->
            if (i < 40) amplitude * exp(-0.15f * i) * (if (i % 2 == 0) 1f else -1f) else 0.004f
        }
        listener?.invoke(frame)
        emitSilence(TRAILING_SILENCE_FRAMES)
    }

    /** Simulates an asynchronous hardware/driver failure from the audio source. */
    fun emitError(error: EngineError) {
        errorListener?.invoke(error)
    }

    companion object {
        private const val TRAILING_SILENCE_FRAMES = 7 // 140 ms > 100 ms aggregation gap
    }
}
