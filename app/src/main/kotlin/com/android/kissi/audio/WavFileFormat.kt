package com.android.kissi.audio

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

data class WavFormat(
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int,
    val dataSizeBytes: Long
) {
    val bytesPerSample: Int get() = bitsPerSample / 8
    val blockAlign: Int get() = channels * bytesPerSample
    val durationMs: Long
        get() {
            val bytesPerSecond = sampleRateHz.toLong() * blockAlign.toLong()
            return if (bytesPerSecond > 0L) (dataSizeBytes * 1000L) / bytesPerSecond else 0L
        }
}

/**
 * Pure JVM helpers for reading, writing, patching, and crash-recovering standard
 * 44-byte RIFF/WAVE PCM files.
 */
object WavFileFormat {
    const val HEADER_SIZE_BYTES = 44
    const val DEFAULT_BITS_PER_SAMPLE = 16

    fun buildHeader(
        sampleRateHz: Int,
        channels: Int,
        bitsPerSample: Int = DEFAULT_BITS_PER_SAMPLE,
        dataSizeBytes: Long
    ): ByteArray {
        val safeDataSize = dataSizeBytes.coerceIn(0L, 0xFFFFFFFFL - 36L)
        val riffChunkSize = safeDataSize + 36L
        val byteRate = sampleRateHz.toLong() * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)

        val header = ByteArray(HEADER_SIZE_BYTES)
        writeAscii(header, 0, "RIFF")
        writeLeInt(header, 4, riffChunkSize.toInt())
        writeAscii(header, 8, "WAVE")
        writeAscii(header, 12, "fmt ")
        writeLeInt(header, 16, 16) // PCM fmt chunk size
        writeLeShort(header, 20, 1) // AudioFormat = PCM
        writeLeShort(header, 22, channels)
        writeLeInt(header, 24, sampleRateHz)
        writeLeInt(header, 28, byteRate.toInt())
        writeLeShort(header, 32, blockAlign)
        writeLeShort(header, 34, bitsPerSample)
        writeAscii(header, 36, "data")
        writeLeInt(header, 40, safeDataSize.toInt())
        return header
    }

    fun writePlaceholderHeader(
        output: OutputStream,
        sampleRateHz: Int,
        channels: Int,
        bitsPerSample: Int = DEFAULT_BITS_PER_SAMPLE
    ) {
        output.write(buildHeader(sampleRateHz, channels, bitsPerSample, dataSizeBytes = 0L))
    }

    /**
     * Patches the RIFF and data chunk sizes in place based on the file's actual length.
     * Returns the finalized PCM data payload size in bytes.
     */
    fun patchHeader(
        file: File,
        sampleRateHz: Int,
        channels: Int,
        bitsPerSample: Int = DEFAULT_BITS_PER_SAMPLE
    ): Long {
        RandomAccessFile(file, "rw").use { raf ->
            val blockAlign = (channels * (bitsPerSample / 8)).coerceAtLeast(1)
            val rawDataBytes = (raf.length() - HEADER_SIZE_BYTES).coerceAtLeast(0L)
            val alignedDataBytes = rawDataBytes - (rawDataBytes % blockAlign)
            if (alignedDataBytes != rawDataBytes) {
                raf.setLength(HEADER_SIZE_BYTES + alignedDataBytes)
            }
            raf.seek(0L)
            raf.write(buildHeader(sampleRateHz, channels, bitsPerSample, alignedDataBytes))
            return alignedDataBytes
        }
    }

    fun readFormat(file: File): WavFormat? {
        if (!file.exists() || file.length() < HEADER_SIZE_BYTES) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(HEADER_SIZE_BYTES)
                raf.readFully(header)
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                val fmt = String(header, 12, 4, Charsets.US_ASCII)
                val audioFormat = readLeShort(header, 20)
                if (riff != "RIFF" || wave != "WAVE" || fmt != "fmt " || audioFormat != 1) {
                    return null
                }
                val channels = readLeShort(header, 22).coerceAtLeast(1)
                val sampleRate = readLeInt(header, 24)
                val bitsPerSample = readLeShort(header, 34).coerceAtLeast(8)
                val declaredDataSize = readLeInt(header, 40).toLong() and 0xFFFFFFFFL
                val actualDataSize = (raf.length() - HEADER_SIZE_BYTES).coerceAtLeast(0L)
                if (sampleRate <= 0) return null
                WavFormat(
                    sampleRateHz = sampleRate,
                    channels = channels,
                    bitsPerSample = bitsPerSample,
                    dataSizeBytes = minOf(declaredDataSize, actualDataSize).let {
                        if (declaredDataSize == 0L) actualDataSize else it
                    }
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Checks whether an existing WAV file's RIFF/data sizes match its actual byte length.
     */
    fun needsHeaderRepair(file: File): Boolean {
        if (!file.exists() || file.length() < HEADER_SIZE_BYTES) return false
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(HEADER_SIZE_BYTES)
                raf.readFully(header)
                val riff = String(header, 0, 4, Charsets.US_ASCII)
                val wave = String(header, 8, 4, Charsets.US_ASCII)
                if (riff != "RIFF" || wave != "WAVE") return true
                val declaredRiff = readLeInt(header, 4).toLong() and 0xFFFFFFFFL
                val declaredData = readLeInt(header, 40).toLong() and 0xFFFFFFFFL
                val actualLength = raf.length()
                val actualData = (actualLength - HEADER_SIZE_BYTES).coerceAtLeast(0L)
                declaredRiff != actualLength - 8L || declaredData != actualData
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Recovers an interrupted `.wav.tmp` (or broken `.wav`) file by truncating any incomplete
     * sample frame, rewriting a valid PCM header, and moving it to [targetWavFile].
     * Returns `true` if a playable non-empty WAV was recovered.
     */
    fun recoverPartialWav(
        partFile: File,
        targetWavFile: File,
        defaultSampleRateHz: Int = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
        defaultChannels: Int = RecordingMetadata.DEFAULT_CHANNELS
    ): Boolean {
        if (!partFile.exists() || partFile.length() <= HEADER_SIZE_BYTES) {
            partFile.delete()
            return false
        }
        val parsed = readFormat(partFile)
        val sampleRate = parsed?.sampleRateHz ?: defaultSampleRateHz
        val channels = parsed?.channels ?: defaultChannels
        val bitsPerSample = parsed?.bitsPerSample ?: DEFAULT_BITS_PER_SAMPLE

        val dataBytes = patchHeader(partFile, sampleRate, channels, bitsPerSample)
        if (dataBytes <= 0L) {
            partFile.delete()
            return false
        }

        if (partFile.absolutePath == targetWavFile.absolutePath) {
            return true
        }
        if (targetWavFile.exists()) {
            targetWavFile.delete()
        }
        return partFile.renameTo(targetWavFile)
    }

    private fun writeAscii(buf: ByteArray, offset: Int, text: String) {
        for (i in text.indices) {
            buf[offset + i] = text[i].code.toByte()
        }
    }

    private fun writeLeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun writeLeInt(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun readLeShort(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

    private fun readLeInt(buf: ByteArray, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
}
