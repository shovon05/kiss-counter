package com.android.kissi.core

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile

/**
 * Pure-JVM file-backed [AudioInputSource] that streams a 16 kHz mono PCM-16 WAV file
 * in contiguous 20 ms (320-sample) normalized float frames.
 *
 * Used for deterministic testing, benchmarking, and offline evaluation/training pipelines.
 */
class WavAudioInputSource(
    private val wavFile: File,
    private val frameDurationMs: Int = AudioFormatSpec.DEFAULT_FRAME_DURATION_MS
) : AudioInputSource {

    override val formatSpec: AudioFormatSpec = run {
        val header = readHeader(wavFile)
        AudioFormatSpec(
            sampleRateHz = header.sampleRateHz,
            channels = header.channels,
            encoding = if (header.bitsPerSample == 16) AudioEncoding.PCM_16BIT else AudioEncoding.PCM_8BIT,
            isLiveMicrophone = false,
            frameDurationMs = frameDurationMs
        )
    }

    @Volatile
    private var frameListener: ((FloatArray) -> Unit)? = null

    @Volatile
    private var errorListener: ((EngineError) -> Unit)? = null

    @Volatile
    private var running = false

    override fun start() {
        running = true
    }

    override fun stop() {
        running = false
    }

    override fun setOnAudioFrameListener(listener: ((FloatArray) -> Unit)?) {
        frameListener = listener
    }

    override fun setOnErrorListener(listener: ((EngineError) -> Unit)?) {
        errorListener = listener
    }

    /**
     * Streams every complete contiguous frame from [wavFile] to the active listener.
     * Returns the number of frames emitted.
     */
    fun streamAllFrames(): Int {
        if (!running) return 0
        val frameSize = formatSpec.frameSizeSamples
        val bytesPerFrame = frameSize * 2
        val byteBuf = ByteArray(bytesPerFrame)
        var emitted = 0

        try {
            BufferedInputStream(FileInputStream(wavFile)).use { input ->
                var skipped = 0L
                while (skipped < WAV_HEADER_SIZE) {
                    val s = input.skip(WAV_HEADER_SIZE - skipped)
                    if (s <= 0L) break
                    skipped += s
                }
                while (running) {
                    val read = readFullyOrEof(input, byteBuf)
                    if (read < bytesPerFrame) break
                    val floatFrame = FloatArray(frameSize) { i ->
                        val lo = byteBuf[i * 2].toInt() and 0xFF
                        val hi = byteBuf[i * 2 + 1].toInt() shl 8
                        ((lo or hi).toShort() / PCM_16_DIVISOR).coerceIn(-1f, 1f)
                    }
                    frameListener?.invoke(floatFrame)
                    emitted++
                }
            }
        } catch (t: Throwable) {
            errorListener?.invoke(
                EngineError(
                    code = ErrorCode.AUDIO_READ_FAILED,
                    message = t.message ?: "Failed reading WAV file ${wavFile.name}.",
                    cause = t
                )
            )
        }
        return emitted
    }

    private fun readFullyOrEof(input: BufferedInputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private data class HeaderInfo(val sampleRateHz: Int, val channels: Int, val bitsPerSample: Int)

    private fun readHeader(file: File): HeaderInfo {
        if (!file.exists() || file.length() < WAV_HEADER_SIZE) {
            return HeaderInfo(0, 0, 0)
        }
        return RandomAccessFile(file, "r").use { raf ->
            val h = ByteArray(WAV_HEADER_SIZE)
            raf.readFully(h)
            val channels = (h[22].toInt() and 0xFF) or ((h[23].toInt() and 0xFF) shl 8)
            val sampleRate = (h[24].toInt() and 0xFF) or
                ((h[25].toInt() and 0xFF) shl 8) or
                ((h[26].toInt() and 0xFF) shl 16) or
                ((h[27].toInt() and 0xFF) shl 24)
            val bits = (h[34].toInt() and 0xFF) or ((h[35].toInt() and 0xFF) shl 8)
            HeaderInfo(sampleRate, channels, bits)
        }
    }

    companion object {
        private const val WAV_HEADER_SIZE = 44
        private const val PCM_16_DIVISOR = 32768f
    }
}
