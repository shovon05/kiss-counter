package com.android.kissi.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Path
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class Phase4PipelineTest {

    private val sampleRate = 16_000
    private val frameSize = 320 // 20 ms

    private fun silenceFrame(seed: Int): FloatArray {
        val rnd = Random(seed)
        return FloatArray(frameSize) { (rnd.nextFloat() * 2f - 1f) * 0.005f }
    }

    private fun kissFrame(frameIdx: Int, totalFrames: Int = 4, amplitude: Float = 0.45f): FloatArray {
        val rnd = Random(500 + frameIdx)
        val progress = frameIdx.toFloat() / totalFrames.coerceAtLeast(1)
        val env = amplitude * exp(-1.8f * progress)
        return FloatArray(frameSize) { i ->
            val t = (frameIdx * frameSize + i) / sampleRate.toFloat()
            val tone = 0.55f * sin(2.0 * PI * 2400.0 * t).toFloat() +
                0.35f * sin(2.0 * PI * 3700.0 * t).toFloat()
            val noise = (rnd.nextFloat() * 2f - 1f) * 0.35f
            ((tone + noise) * env).coerceIn(-1f, 1f)
        }
    }

    @Test
    fun `counts 10 rapid kisses spaced 300ms apart while old heuristic undercounts`() {
        val stream = mutableListOf<FloatArray>()
        // Each kiss: 4 frames (80 ms) + 11 silence frames (220 ms) = 300 ms onset-to-onset
        repeat(10) { idx ->
            repeat(4) { f -> stream.add(kissFrame(f, totalFrames = 4)) }
            repeat(11) { s -> stream.add(silenceFrame(idx * 50 + s)) }
        }
        repeat(10) { s -> stream.add(silenceFrame(1000 + s)) }

        val oldHeuristic = KissDetector(
            cooldownMillis = 500L,
            maxGapMs = 100L,
            rejectPeriodic = true
        ).apply { start() }
        val newPipeline = KissDetector(
            classifier = AcousticFallbackClassifier,
            classifierThreshold = 0.55f
        ).apply { start() }

        val oldCount = stream.count { oldHeuristic.analyze(it) }
        val newCount = stream.count { newPipeline.analyze(it) }

        assertTrue(oldCount < 10, "Old heuristic should undercount rapid kisses, got $oldCount")
        assertEquals(10, newCount, "New pipeline must count all 10 kisses 300ms apart")
    }

    @Test
    fun `counts 6 steady-rhythm kisses spaced 450ms apart without periodicity rejection`() {
        val stream = mutableListOf<FloatArray>()
        // 4 kiss frames (80 ms) + 18.5->19 silence frames (380 ms) = 460 ms steady rhythm
        repeat(6) { idx ->
            repeat(4) { f -> stream.add(kissFrame(f, totalFrames = 4)) }
            repeat(19) { s -> stream.add(silenceFrame(idx * 40 + s)) }
        }
        repeat(10) { s -> stream.add(silenceFrame(2000 + s)) }

        val detector = KissDetector().apply { start() }
        assertEquals(6, stream.count { detector.analyze(it) })
    }

    @Test
    fun `LogMelExtractor outputs finite 288-dim vector and highlights kiss band`() {
        val extractor = LogMelExtractor()
        val kissFrames = (0 until 12).map { kissFrame(it % 4) }
        val silenceFrames = (0 until 12).map { silenceFrame(it) }

        val kissMel = extractor.extractPatch(kissFrames)
        val silenceMel = extractor.extractPatch(silenceFrames)

        assertEquals(288, kissMel.size)
        assertTrue(kissMel.all { it.isFinite() })
        assertTrue(kissMel.average() > silenceMel.average() + 1.0)
    }

    @Test
    fun `LogisticKissClassifier scores standardized log-mel vectors accurately`() {
        val weights = FloatArray(4) { 1f }
        val clf = LogisticKissClassifier(
            weights = weights,
            bias = 0f,
            mean = FloatArray(4) { 0f },
            std = FloatArray(4) { 1f }
        )
        val dummy = AcousticFeatures(0.1f, 0.2f, 2f, 0.2f, 0.8f)
        val posProb = clf.predictKissProbability(floatArrayOf(2f, 2f, 2f, 2f), dummy)
        val negProb = clf.predictKissProbability(floatArrayOf(-2f, -2f, -2f, -2f), dummy)
        assertTrue(posProb > 0.99f)
        assertTrue(negProb < 0.01f)
    }

    @Test
    fun `WavAudioInputSource replays 16kHz WAV file through SimpleKissEngine`(@TempDir tempDir: Path) {
        val wavFile = File(tempDir.toFile(), "test_kisses.wav")
        val frames = mutableListOf<FloatArray>()
        repeat(5) { frames.add(silenceFrame(it)) }
        repeat(4) { frames.add(kissFrame(it)) }
        repeat(10) { frames.add(silenceFrame(100 + it)) }
        repeat(4) { frames.add(kissFrame(it)) }
        repeat(10) { frames.add(silenceFrame(200 + it)) }
        writeMono16kWav(wavFile, frames)

        val source = WavAudioInputSource(wavFile)
        val engine = SimpleKissEngine(source, detector = KissDetector())
        engine.start()
        val emitted = source.streamAllFrames()
        engine.flushPendingFramesForTest()
        engine.stop()

        assertEquals(frames.size, emitted)
        assertEquals(2, engine.getKissCount())
    }

    private fun writeMono16kWav(file: File, frames: List<FloatArray>) {
        val totalSamples = frames.sumOf { it.size }
        val dataBytes = totalSamples * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes + 36)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(16_000)
            putInt(32_000)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()

        FileOutputStream(file).use { out ->
            out.write(header)
            val pcm = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
            for (frame in frames) {
                for (s in frame) {
                    pcm.putShort((s * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
            out.write(pcm.array())
        }
    }
}
