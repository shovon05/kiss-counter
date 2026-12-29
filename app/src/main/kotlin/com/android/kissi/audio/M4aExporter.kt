package com.android.kissi.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream

/**
 * Fully offline on-device WAV (PCM-16) to M4A (AAC-LC) exporter using Android's
 * built-in [MediaCodec] and [MediaMuxer].
 */
object M4aExporter {
    private const val MIME_AAC = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val MONO_BIT_RATE_BPS = 128_000
    private const val STEREO_BIT_RATE_BPS = 192_000
    private const val CODEC_TIMEOUT_US = 10_000L

    fun exportToM4a(wavFile: File, outputFile: File): File {
        val format = WavFileFormat.readFormat(wavFile)
            ?: throw IllegalArgumentException("Invalid or unreadable WAV file: ${wavFile.name}")
        if (format.bitsPerSample != 16) {
            throw IllegalArgumentException("Only 16-bit PCM WAV export is supported.")
        }

        outputFile.parentFile?.mkdirs()
        val tempFile = File(outputFile.parentFile, "${outputFile.name}.tmp")
        if (tempFile.exists()) tempFile.delete()

        val bitRate = if (format.channels >= 2) STEREO_BIT_RATE_BPS else MONO_BIT_RATE_BPS
        val mediaFormat = MediaFormat.createAudioFormat(
            MIME_AAC,
            format.sampleRateHz,
            format.channels
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
        }

        val codec = MediaCodec.createEncoderByType(MIME_AAC)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            codec.configure(mediaFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()
            val bytesPerFrame = format.blockAlign.coerceAtLeast(2)
            val readBuffer = ByteArray(4096)

            var inputDone = false
            var outputDone = false
            var framesFed = 0L
            var lastPtsUs = -1L

            BufferedInputStream(FileInputStream(wavFile)).use { input ->
                // Skip 44-byte WAV header
                var skipped = 0L
                while (skipped < WavFileFormat.HEADER_SIZE_BYTES) {
                    val s = input.skip(WavFileFormat.HEADER_SIZE_BYTES - skipped)
                    if (s <= 0L) break
                    skipped += s
                }

                while (!outputDone) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                val maxBytes = minOf(readBuffer.size, inBuf.remaining())
                                val alignedMax = maxBytes - (maxBytes % bytesPerFrame)
                                val bytesRead = input.read(readBuffer, 0, alignedMax)
                                if (bytesRead <= 0) {
                                    val ptsUs = (framesFed * 1_000_000L) / format.sampleRateHz
                                    codec.queueInputBuffer(
                                        inIdx,
                                        0,
                                        0,
                                        ptsUs,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                    inputDone = true
                                } else {
                                    inBuf.put(readBuffer, 0, bytesRead)
                                    val ptsUs = (framesFed * 1_000_000L) / format.sampleRateHz
                                    framesFed += (bytesRead / bytesPerFrame).toLong()
                                    codec.queueInputBuffer(inIdx, 0, bytesRead, ptsUs, 0)
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, CODEC_TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxerStarted) {
                                throw IllegalStateException("MediaCodec output format changed twice.")
                            }
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }

                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && bufferInfo.size > 0 &&
                                (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                muxerStarted
                            ) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                // Guard against duplicate/non-monotonic PTS from vendor AAC encoders
                                if (bufferInfo.presentationTimeUs <= lastPtsUs) {
                                    bufferInfo.presentationTimeUs = lastPtsUs + 1L
                                }
                                lastPtsUs = bufferInfo.presentationTimeUs
                                muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }

            if (muxerStarted) {
                muxer.stop()
            }
            muxer.release()
            muxer = null

            if (outputFile.exists()) outputFile.delete()
            if (!tempFile.renameTo(outputFile)) {
                tempFile.copyTo(outputFile, overwrite = true)
                tempFile.delete()
            }
            return outputFile
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        } finally {
            try {
                codec.stop()
            } catch (_: Throwable) {
            }
            try {
                codec.release()
            } catch (_: Throwable) {
            }
            try {
                muxer?.release()
            } catch (_: Throwable) {
            }
        }
    }
}
