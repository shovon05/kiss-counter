package com.android.kissi.audio

import com.android.kissi.core.AudioEncoding
import com.android.kissi.core.AudioFormatSpec
import com.android.kissi.core.AudioInputSource
import com.android.kissi.core.EngineError

/**
 * Adapter [AudioInputSource] fed directly by the single 48 kHz capture fan-out loop
 * after anti-aliased resampling to 16 kHz mono PCM-16 float frames.
 *
 * Keeps `:core` untouched while ensuring only one physical microphone capture stream runs.
 */
class CallbackAudioInputSource : AudioInputSource {

    override val formatSpec: AudioFormatSpec = AudioFormatSpec(
        sampleRateHz = AudioFormatSpec.REQUIRED_SAMPLE_RATE_HZ,
        channels = 1,
        encoding = AudioEncoding.PCM_16BIT,
        isLiveMicrophone = true,
        frameDurationMs = AudioFormatSpec.DEFAULT_FRAME_DURATION_MS
    )

    @Volatile
    private var active = false

    @Volatile
    private var frameListener: ((FloatArray) -> Unit)? = null

    @Volatile
    private var errorListener: ((EngineError) -> Unit)? = null

    override fun start() {
        active = true
    }

    override fun stop() {
        active = false
    }

    override fun setOnAudioFrameListener(listener: ((FloatArray) -> Unit)?) {
        frameListener = listener
    }

    override fun setOnErrorListener(listener: ((EngineError) -> Unit)?) {
        errorListener = listener
    }

    fun pushFrame(frame: FloatArray) {
        if (!active) return
        if (frame.size != formatSpec.frameSizeSamples) return
        frameListener?.invoke(frame)
    }

    fun reportError(error: EngineError) {
        if (!active) return
        errorListener?.invoke(error)
    }
}
