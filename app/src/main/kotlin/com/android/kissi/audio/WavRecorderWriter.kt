package com.android.kissi.audio

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class FinalizedWav(
    val file: File,
    val durationMs: Long,
    val sizeBytes: Long,
    val framesWritten: Long
)

/**
 * Dedicated background WAV writer using a single [RandomAccessFile] handle and
 * a large bounded FIFO queue (~10 seconds of 48 kHz mono PCM-16) so disk stalls
 * never cause dropped audio frames on the capture thread.
 *
 * Patches the RIFF/data header every ~2 seconds and syncs on pause/finish so an
 * unexpected crash leaves a recoverable, playable recording.
 */
class WavRecorderWriter(
    private val tempFile: File,
    private val finalFile: File,
    val sampleRateHz: Int = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
    val channels: Int = RecordingMetadata.DEFAULT_CHANNELS,
    private val onError: (Throwable) -> Unit
) {
    private sealed class Command {
        class Pcm(val samples: ShortArray, val count: Int) : Command()
        class Flush(val latch: CountDownLatch) : Command()
        object Finish : Command()
    }

    private val queue = ArrayBlockingQueue<Command>(QUEUE_CAPACITY)
    private val started = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private val framesWritten = AtomicLong(0L)

    @Volatile
    private var lastError: Throwable? = null

    private var writerThread: Thread? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        tempFile.parentFile?.mkdirs()
        writerThread = Thread(::runLoop, "KissWavWriter").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
    }

    /**
     * Enqueues a PCM-16 chunk without dropping frames. Blocks briefly only if
     * the ~10-second write queue is completely saturated during severe I/O stalls.
     */
    fun enqueue(samples: ShortArray, count: Int = samples.size): Boolean {
        if (failed.get() || !started.get()) return false
        val copy = samples.copyOf(count.coerceIn(0, samples.size))
        return try {
            val cmd = Command.Pcm(copy, copy.size)
            if (!queue.offer(cmd)) {
                queue.offer(cmd, ENQUEUE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } else {
                true
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    fun elapsedMs(): Long {
        val frames = framesWritten.get()
        return (frames * 1000L) / sampleRateHz.coerceAtLeast(1)
    }

    fun flushAndSyncHeader() {
        if (!started.get() || failed.get()) return
        val latch = CountDownLatch(1)
        try {
            if (queue.offer(Command.Flush(latch), ENQUEUE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                latch.await(FLUSH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    fun finish(): FinalizedWav? {
        if (!started.get()) return null
        try {
            queue.offer(Command.Finish, ENQUEUE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            writerThread?.join(FINISH_JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        val target = if (tempFile.exists() && tempFile.length() > WavFileFormat.HEADER_SIZE_BYTES) {
            val recovered = WavFileFormat.recoverPartialWav(
                partFile = tempFile,
                targetWavFile = finalFile,
                defaultSampleRateHz = sampleRateHz,
                defaultChannels = channels
            )
            if (recovered) finalFile else null
        } else {
            tempFile.delete()
            null
        }

        return target?.let { file ->
            val fmt = WavFileFormat.readFormat(file)
            FinalizedWav(
                file = file,
                durationMs = fmt?.durationMs ?: elapsedMs(),
                sizeBytes = file.length(),
                framesWritten = framesWritten.get()
            )
        }
    }

    private fun runLoop() {
        var raf: RandomAccessFile? = null
        val byteChunk = ByteArray(PCM_BUFFER_BYTES)
        var dataBytesWritten = 0L
        var lastHeaderPatchMs = System.currentTimeMillis()

        fun patchHeaderAndReturnToEnd(handle: RandomAccessFile) {
            handle.seek(0L)
            handle.write(
                WavFileFormat.buildHeader(
                    sampleRateHz = sampleRateHz,
                    channels = channels,
                    bitsPerSample = WavFileFormat.DEFAULT_BITS_PER_SAMPLE,
                    dataSizeBytes = dataBytesWritten
                )
            )
            handle.seek(WavFileFormat.HEADER_SIZE_BYTES + dataBytesWritten)
        }

        try {
            raf = RandomAccessFile(tempFile, "rw")
            raf.setLength(0L)
            raf.write(
                WavFileFormat.buildHeader(
                    sampleRateHz = sampleRateHz,
                    channels = channels,
                    bitsPerSample = WavFileFormat.DEFAULT_BITS_PER_SAMPLE,
                    dataSizeBytes = 0L
                )
            )

            while (true) {
                val cmd = queue.poll(500L, TimeUnit.MILLISECONDS)
                when (cmd) {
                    is Command.Pcm -> {
                        var sampleIdx = 0
                        while (sampleIdx < cmd.count) {
                            var outPos = 0
                            while (sampleIdx < cmd.count && outPos + 1 < byteChunk.size) {
                                val s = cmd.samples[sampleIdx++].toInt()
                                byteChunk[outPos++] = (s and 0xFF).toByte()
                                byteChunk[outPos++] = ((s ushr 8) and 0xFF).toByte()
                            }
                            raf.write(byteChunk, 0, outPos)
                            dataBytesWritten += outPos.toLong()
                        }
                        framesWritten.addAndGet((cmd.count / channels.coerceAtLeast(1)).toLong())

                        val now = System.currentTimeMillis()
                        if (now - lastHeaderPatchMs >= HEADER_PATCH_INTERVAL_MS) {
                            patchHeaderAndReturnToEnd(raf)
                            lastHeaderPatchMs = now
                        }
                    }

                    is Command.Flush -> {
                        patchHeaderAndReturnToEnd(raf)
                        raf.fd.sync()
                        lastHeaderPatchMs = System.currentTimeMillis()
                        cmd.latch.countDown()
                    }

                    Command.Finish -> {
                        patchHeaderAndReturnToEnd(raf)
                        raf.fd.sync()
                        break
                    }

                    null -> {
                        // Keep file header fresh during idle periods (e.g., paused)
                    }
                }
            }
        } catch (t: Throwable) {
            failed.set(true)
            lastError = t
            onError(t)
        } finally {
            try {
                raf?.let { handle ->
                    try {
                        handle.seek(0L)
                        handle.write(
                            WavFileFormat.buildHeader(
                                sampleRateHz = sampleRateHz,
                                channels = channels,
                                bitsPerSample = WavFileFormat.DEFAULT_BITS_PER_SAMPLE,
                                dataSizeBytes = dataBytesWritten
                            )
                        )
                        handle.fd.sync()
                    } catch (_: Throwable) {
                        // Best-effort final header flush
                    }
                    handle.close()
                }
            } catch (_: Throwable) {
                // Best-effort close
            }
        }
    }

    companion object {
        // 512 * 20 ms ~= 10.2 seconds of audio buffering before backpressure
        private const val QUEUE_CAPACITY = 512
        private const val PCM_BUFFER_BYTES = 16_384
        private const val HEADER_PATCH_INTERVAL_MS = 2_000L
        private const val ENQUEUE_TIMEOUT_MS = 4_000L
        private const val FLUSH_TIMEOUT_MS = 4_000L
        private const val FINISH_JOIN_TIMEOUT_MS = 8_000L
    }
}
