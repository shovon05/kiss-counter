package com.shovon.kisscounter.core

/**
 * Platform-specific audio input provider.
 *
 * Implementations capture raw microphone audio and deliver contiguous
 * normalized mono PCM frames (`[-1.0f, 1.0f]`) matching [formatSpec].
 * No detection or UI logic belongs here.
 */
interface AudioInputSource {

    /** Audio stream configuration advertised by this source. */
    val formatSpec: AudioFormatSpec
        get() = AudioFormatSpec()

    /** Start capturing and delivering audio frames. */
    fun start()

    /** Stop capturing audio and release underlying resources. */
    fun stop()

    /**
     * Register a callback invoked on the capture thread for each audio frame.
     * Pass `null` to clear the listener on shutdown.
     */
    fun setOnAudioFrameListener(listener: ((audioFrame: FloatArray) -> Unit)?)

    /**
     * Register an optional callback invoked when the audio source encounters a fatal error.
     */
    fun setOnErrorListener(listener: ((EngineError) -> Unit)?) {}
}
