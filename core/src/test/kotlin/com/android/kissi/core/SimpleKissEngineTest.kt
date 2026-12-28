package com.android.kissi.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class SimpleKissEngineTest {

    @Test
    fun `lifecycle transitions start stop reset and setInitialCount`() {
        val source = MockAudioInputSource()
        val states = CopyOnWriteArrayList<EngineState>()
        val engine = SimpleKissEngine(source)
        engine.setOnEngineStateChangedListener { states.add(it) }

        assertEquals(EngineState.IDLE, engine.getState())
        assertFalse(engine.isRunning())

        engine.start()
        assertTrue(engine.isRunning())
        assertEquals(EngineState.RUNNING, engine.getState())
        assertTrue(source.isStarted())

        // Idempotent start
        engine.start()
        assertTrue(engine.isRunning())

        engine.setInitialCount(10)
        assertEquals(10, engine.getKissCount())

        engine.stop()
        assertFalse(engine.isRunning())
        assertEquals(EngineState.STOPPED, engine.getState())
        assertFalse(source.isStarted())
        // Count persists across stop/start until resetCount()
        assertEquals(10, engine.getKissCount())

        engine.resetCount()
        assertEquals(0, engine.getKissCount())
        assertEquals(listOf(EngineState.RUNNING, EngineState.STOPPED), states)
    }

    @Test
    fun `rejects invalid audio format constraints before running`() {
        val invalidSpecs = listOf(
            AudioFormatSpec(sampleRateHz = 44_100),
            AudioFormatSpec(channels = 2),
            AudioFormatSpec(encoding = AudioEncoding.PCM_FLOAT),
            AudioFormatSpec(frameDurationMs = 10)
        )

        for (spec in invalidSpecs) {
            val source = MockAudioInputSource(formatSpec = spec)
            val errors = CopyOnWriteArrayList<EngineError>()
            val states = CopyOnWriteArrayList<EngineState>()
            val engine = SimpleKissEngine(source)
            engine.setOnErrorListener { errors.add(it) }
            engine.setOnEngineStateChangedListener { states.add(it) }

            engine.start()

            assertEquals(EngineState.ERROR, engine.getState())
            assertFalse(source.isStarted())
            assertEquals(1, errors.size)
            assertEquals(ErrorCode.INVALID_AUDIO_FORMAT, errors.first().code)
            assertEquals(listOf(EngineState.ERROR), states)

            // Reset recovers from ERROR -> IDLE
            engine.resetCount()
            assertEquals(EngineState.IDLE, engine.getState())
        }

        // Strict live-only mode still rejects non-live sources when requested
        val strictSource = MockAudioInputSource(formatSpec = AudioFormatSpec(isLiveMicrophone = false))
        val strictEngine = SimpleKissEngine(strictSource, allowFileSources = false)
        strictEngine.start()
        assertEquals(EngineState.ERROR, strictEngine.getState())

        // Default Phase 4 mode allows file sources for tests, evaluation, and training
        val fileSource = MockAudioInputSource(formatSpec = AudioFormatSpec(isLiveMicrophone = false))
        val fileEngine = SimpleKissEngine(fileSource)
        fileEngine.start()
        assertEquals(EngineState.RUNNING, fileEngine.getState())
        fileEngine.stop()
    }

    @Test
    fun `audio source start exception emits error before entering ERROR state`() {
        val failingSource = object : AudioInputSource {
            override fun start() {
                throw SecurityException("RECORD_AUDIO permission denied")
            }

            override fun stop() {}
            override fun setOnAudioFrameListener(listener: ((FloatArray) -> Unit)?) {}
        }

        val events = CopyOnWriteArrayList<String>()
        val engine = SimpleKissEngine(failingSource)
        engine.setOnErrorListener { events.add("error:${it.code}") }
        engine.setOnEngineStateChangedListener { events.add("state:$it") }

        engine.start()

        assertEquals(EngineState.ERROR, engine.getState())
        assertEquals(listOf("error:AUDIO_SOURCE_START_FAILED", "state:ERROR"), events)
    }

    @Test
    fun `async audio source error stops engine and emits onError first`() {
        val source = MockAudioInputSource()
        val events = CopyOnWriteArrayList<String>()
        val engine = SimpleKissEngine(source)
        engine.setOnErrorListener { events.add("error:${it.code}") }
        engine.setOnEngineStateChangedListener { events.add("state:$it") }

        engine.start()
        source.emitError(EngineError(ErrorCode.AUDIO_READ_FAILED, "Mic disconnected"))

        assertEquals(EngineState.ERROR, engine.getState())
        assertFalse(source.isStarted())
        assertEquals(listOf("state:RUNNING", "error:AUDIO_READ_FAILED", "state:ERROR"), events)
    }

    @Test
    fun `end to end detection counts valid kisses and rejects speech and clicks`() {
        val source = MockAudioInputSource()
        val fakeClock = AtomicLong(1_000L)
        val emittedEvents = CopyOnWriteArrayList<KissEvent>()
        val audioLevelUpdates = AtomicInteger(0)

        val engine = SimpleKissEngine(
            audioSource = source,
            detector = KissDetector(cooldownMillis = 500L, maxGapMs = 100L),
            clockMillis = { fakeClock.addAndGet(100L) }
        )
        engine.setOnKissDetectedListener { emittedEvents.add(it) }
        engine.setOnAudioLevelListener { level ->
            assertTrue(level in 0f..1f)
            audioLevelUpdates.incrementAndGet()
        }

        engine.start()

        source.emitSilence(frameCount = 5)
        source.emitSpeech(durationMs = 440L)
        source.emitMechanicalClick()

        // Kiss #1
        source.emitKiss()
        // Immediate duplicate during cooldown (ignored)
        source.emitKiss()

        // Wait past 500 ms cooldown
        source.emitSilence(frameCount = 25)

        // Kiss #2
        source.emitKiss()

        engine.flushPendingFramesForTest()
        engine.stop()

        assertEquals(2, engine.getKissCount())
        assertEquals(2, emittedEvents.size)
        assertEquals(1, emittedEvents[0].count)
        assertEquals(2, emittedEvents[1].count)
        assertTrue(emittedEvents[0].confidence >= 0.70f)
        assertTrue(audioLevelUpdates.get() > 0)
    }

    @Test
    fun `bounded FIFO drops oldest frames without blocking when queue overflows`() {
        val source = MockAudioInputSource()
        val engine = SimpleKissEngine(source, queueCapacity = 4)

        engine.start()
        // Burst 50 frames rapidly without sleeping — producer must never block or throw
        repeat(50) {
            source.emitSilence(frameCount = 1)
        }
        engine.flushPendingFramesForTest()
        engine.stop()

        assertEquals(EngineState.STOPPED, engine.getState())
    }
}
