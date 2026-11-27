package com.shovon.kisscounter.android.adapter

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.shovon.kisscounter.core.AudioEncoding
import com.shovon.kisscounter.core.AudioFormatSpec
import com.shovon.kisscounter.core.AudioInputSource
import com.shovon.kisscounter.core.EngineError
import com.shovon.kisscounter.core.ErrorCode
import kotlin.concurrent.thread

/**
 * Android [AudioInputSource] backed by [android.media.AudioRecord].
 *
 * Delivers contiguous 20 ms mono PCM-16 frames (320 samples at 16,000 Hz)
 * normalized into `[-1.0f, 1.0f]`, enforcing `docs/AUDIO_CONSTRAINTS.md`.
 *
 * Thread-safe start/stop lifecycle ensures the capture thread always exits
 * before [AudioRecord.release] is called.
 */
class AndroidAudioInputSource : AudioInputSource {

    override val formatSpec: AudioFormatSpec = AudioFormatSpec(
        sampleRateHz = SAMPLE_RATE_HZ,
        channels = 1,
        encoding = AudioEncoding.PCM_16BIT,
        isLiveMicrophone = true,
        frameDurationMs = FRAME_DURATION_MS
    )

    private val lock = Any()
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var frameListener: ((FloatArray) -> Unit)? = null

    @Volatile
    private var errorListener: ((EngineError) -> Unit)? = null

    @SuppressLint("MissingPermission")
    override fun start() {
        synchronized(lock) {
            if (running) return

            val minBufferBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )

            if (minBufferBytes <= 0) {
                throw IllegalStateException(
                    "AudioRecord.getMinBufferSize failed with code $minBufferBytes"
                )
            }

            val frameBytes = formatSpec.frameSizeSamples * BYTES_PER_SAMPLE
            val hardwareBufferBytes = maxOf(minBufferBytes, frameBytes * 4)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                hardwareBufferBytes
            )

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                throw IllegalStateException("AudioRecord failed to initialize (state=${recorder.state}).")
            }

            try {
                recorder.startRecording()
            } catch (t: Throwable) {
                recorder.release()
                throw t
            }

            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release()
                throw IllegalStateException("AudioRecord did not enter RECORDSTATE_RECORDING.")
            }

            audioRecord = recorder
            running = true

            captureThread = thread(start = true, isDaemon = true, name = "KissAudioCapture") {
                readAudioLoop(recorder)
            }
        }
    }

    override fun stop() {
        val threadToJoin: Thread?
        val recorderToRelease: AudioRecord?

        synchronized(lock) {
            if (!running && audioRecord == null) return
            running = false
            recorderToRelease = audioRecord
            threadToJoin = captureThread
            audioRecord = null
            captureThread = null

            try {
                recorderToRelease?.stop()
            } catch (_: IllegalStateException) {
                // Already stopped or uninitialized
            }
        }

        // Wait for capture thread to exit readAudioLoop before releasing native AudioRecord
        if (threadToJoin != null && Thread.currentThread() !== threadToJoin) {
            try {
                threadToJoin.join(THREAD_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        try {
            recorderToRelease?.release()
        } catch (_: Throwable) {
            // Best-effort release
        }
    }

    override fun setOnAudioFrameListener(listener: ((FloatArray) -> Unit)?) {
        this.frameListener = listener
    }

    override fun setOnErrorListener(listener: ((EngineError) -> Unit)?) {
        this.errorListener = listener
    }

    private fun readAudioLoop(recorder: AudioRecord) {
        val frameSize = formatSpec.frameSizeSamples
        val frameBuffer = ShortArray(frameSize)
        var filled = 0

        while (running) {
            val readCount = try {
                recorder.read(frameBuffer, filled, frameSize - filled)
            } catch (t: Throwable) {
                if (running) {
                    errorListener?.invoke(
                        EngineError(
                            code = ErrorCode.AUDIO_READ_FAILED,
                            message = t.message ?: "AudioRecord read failed.",
                            cause = t
                        )
                    )
                }
                break
            }

            if (readCount < 0) {
                if (running) {
                    errorListener?.invoke(
                        EngineError(
                            code = ErrorCode.AUDIO_READ_FAILED,
                            message = "AudioRecord.read returned error code $readCount."
                        )
                    )
                }
                break
            }

            if (readCount == 0) continue

            filled += readCount
            if (filled == frameSize) {
                val floatFrame = FloatArray(frameSize) { i ->
                    (frameBuffer[i] / PCM_16_DIVISOR).coerceIn(-1f, 1f)
                }
                filled = 0
                frameListener?.invoke(floatFrame)
            }
        }
    }

    companion object {
        private const val SAMPLE_RATE_HZ = AudioFormatSpec.REQUIRED_SAMPLE_RATE_HZ
        private const val FRAME_DURATION_MS = AudioFormatSpec.DEFAULT_FRAME_DURATION_MS
        private const val BYTES_PER_SAMPLE = 2
        private const val PCM_16_DIVISOR = 32768.0f
        private const val THREAD_JOIN_TIMEOUT_MS = 500L
    }
}
