package com.android.kissi.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class KissDetectorTest {

    private val sampleRate = 16_000
    private val frameSize = 320 // 20 ms

    private fun silenceFrame(amplitude: Float = 0.005f, seed: Int = 1): FloatArray {
        val rnd = Random(seed)
        return FloatArray(frameSize) { (rnd.nextFloat() * 2f - 1f) * amplitude }
    }

    private fun kissFrame(frameIdx: Int, totalFrames: Int = 5, amplitude: Float = 0.45f): FloatArray {
        val rnd = Random(100 + frameIdx)
        val progress = frameIdx.toFloat() / totalFrames.coerceAtLeast(1)
        val env = amplitude * exp(-1.8f * progress)
        return FloatArray(frameSize) { i ->
            val t = (frameIdx * frameSize + i) / sampleRate.toFloat()
            val tone = 0.55f * sin(2.0 * PI * 2400.0 * t).toFloat() +
                0.35f * sin(2.0 * PI * 3700.0 * t).toFloat()
            val noise = (rnd.nextFloat() * 2f - 1f) * 0.4f
            ((tone + noise) * env).coerceIn(-1f, 1f)
        }
    }

    private fun feedFrames(detector: KissDetector, frames: List<FloatArray>): List<DetectionResult> =
        frames.map { detector.analyzeFrame(it) }

    @Test
    fun `initial state transitions cleanly across lifecycle`() {
        val detector = KissDetector()
        assertEquals(DetectorState.INITIALIZED, detector.getState())

        detector.start()
        assertEquals(DetectorState.LISTENING, detector.getState())

        detector.fail()
        assertEquals(DetectorState.ERROR, detector.getState())

        detector.reset()
        assertEquals(DetectorState.INITIALIZED, detector.getState())
    }

    @Test
    fun `rejects silence and constant DC frames`() {
        val detector = KissDetector()
        detector.start()

        repeat(20) { idx ->
            assertFalse(detector.analyze(silenceFrame(seed = idx)))
        }
        assertEquals(DetectorState.LISTENING, detector.getState())

        repeat(15) {
            assertFalse(detector.analyze(FloatArray(frameSize) { 0.8f }))
        }
        assertEquals(DetectorState.LISTENING, detector.getState())
    }

    @Test
    fun `detects valid kiss burst and enforces 500ms cooldown when configured`() {
        val detector = KissDetector(cooldownMillis = 500L, maxGapMs = 100L)
        detector.start()

        // First kiss: 5 frames (100 ms) + 7 trailing silence frames (140 ms > 100 ms gap)
        val firstKissFrames = (0 until 5).map { kissFrame(it) } + (0 until 7).map { silenceFrame(seed = it) }
        val firstResults = feedFrames(detector, firstKissFrames)
        val detections1 = firstResults.filter { it.detected }

        assertEquals(1, detections1.size)
        assertTrue(detections1.first().confidence >= 0.70f)
        assertEquals(100L, detections1.first().durationMillis)
        assertEquals(DetectorState.COOLDOWN, firstResults.last().state)

        // Second kiss immediately during 500ms cooldown should be ignored
        val duringCooldownFrames = (0 until 5).map { kissFrame(it) } + (0 until 7).map { silenceFrame(seed = 20 + it) }
        val duringCooldownDetections = feedFrames(detector, duringCooldownFrames).count { it.detected }
        assertEquals(0, duringCooldownDetections)

        // Advance past cooldown (another 20 frames = 400 ms, total > 500 ms)
        repeat(20) { detector.analyze(silenceFrame(seed = 50 + it)) }
        assertEquals(DetectorState.LISTENING, detector.getState())

        // Third kiss after cooldown must be detected
        val afterCooldownFrames = (0 until 5).map { kissFrame(it) } + (0 until 7).map { silenceFrame(seed = 80 + it) }
        val afterCooldownDetections = feedFrames(detector, afterCooldownFrames).count { it.detected }
        assertEquals(1, afterCooldownDetections)
    }

    @Test
    fun `rejects ultra-short mechanical click under 40ms`() {
        val detector = KissDetector()
        detector.start()

        // Single 20 ms burst frame + trailing silence -> duration 20 ms < 40 ms minimum
        val frames = listOf(kissFrame(0, totalFrames = 1, amplitude = 0.6f)) +
            (0 until 8).map { silenceFrame(seed = it) }

        val detections = feedFrames(detector, frames).count { it.detected }
        assertEquals(0, detections)
        assertEquals(DetectorState.LISTENING, detector.getState())
    }

    @Test
    fun `rejects continuous long audio over 300ms and suppresses tail`() {
        val detector = KissDetector()
        detector.start()

        // 22 frames = 440 ms of sustained kiss-band energy (> 300 ms maxDurationMs) + trailing silence
        val longFrames = (0 until 22).map { kissFrame(it % 5, totalFrames = 5, amplitude = 0.4f) } +
            (0 until 10).map { silenceFrame(seed = it) }

        val detections = feedFrames(detector, longFrames).count { it.detected }
        assertEquals(0, detections)
        assertEquals(DetectorState.LISTENING, detector.getState())
    }

    @Test
    fun `rejects low-frequency voiced speech and still detects kiss immediately after`() {
        val detector = KissDetector()
        detector.start()

        val speechFrames = (0 until 25).map { frameIdx ->
            FloatArray(frameSize) { i ->
                val t = (frameIdx * frameSize + i) / sampleRate.toFloat()
                (0.30f * sin(2.0 * PI * 210.0 * t) + 0.12f * sin(2.0 * PI * 420.0 * t)).toFloat()
            }
        } + (0 until 7).map { silenceFrame(seed = it) }

        val speechDetections = feedFrames(detector, speechFrames).count { it.detected }
        assertEquals(0, speechDetections)

        val kissAfterSpeech = (0 until 5).map { kissFrame(it) } + (0 until 7).map { silenceFrame(seed = 30 + it) }
        val kissDetections = feedFrames(detector, kissAfterSpeech).count { it.detected }
        assertEquals(1, kissDetections)
    }

    @Test
    fun `rejects robotic periodic bursts at fixed intervals when enabled`() {
        val detector = KissDetector(rejectPeriodic = true)
        detector.start()

        var detectedCount = 0
        // 4 identical bursts spaced exactly 800 ms apart (5 kiss + 35 silence = 40 frames = 800 ms)
        repeat(4) { cycle ->
            val burst = (0 until 5).map { kissFrame(it) }
            val gap = (0 until 35).map { silenceFrame(seed = cycle * 100 + it) }
            detectedCount += feedFrames(detector, burst + gap).count { it.detected }
        }

        // First 3 establish periodicity; 4th robotic interval is rejected
        assertEquals(3, detectedCount)
    }

    @Test
    fun `merges brief gap under 100ms within single kiss event when configured`() {
        val detector = KissDetector(maxGapMs = 100L)
        detector.start()

        // 2 kiss frames (40 ms) + 2 silence frames (40 ms <= 100 ms gap) + 2 kiss frames (40 ms) + trailing silence
        val splitKiss = listOf(kissFrame(0), kissFrame(1)) +
            listOf(silenceFrame(seed = 1), silenceFrame(seed = 2)) +
            listOf(kissFrame(2), kissFrame(3)) +
            (0 until 8).map { silenceFrame(seed = 10 + it) }

        val detections = feedFrames(detector, splitKiss).filter { it.detected }
        assertEquals(1, detections.size)
        assertEquals(120L, detections.first().durationMillis)
    }

    @Test
    fun `higher sensitivity detects softer kisses`() {
        val strictDetector = KissDetector(initialSensitivity = 0.0f).apply { start() }
        val sensitiveDetector = KissDetector(initialSensitivity = 1.0f).apply { start() }

        val softKiss = (0 until 4).map { kissFrame(it, totalFrames = 4, amplitude = 0.055f) } +
            (0 until 8).map { silenceFrame(seed = it) }

        val strictCount = feedFrames(strictDetector, softKiss).count { it.detected }
        val sensitiveCount = feedFrames(sensitiveDetector, softKiss).count { it.detected }

        assertEquals(0, strictCount)
        assertEquals(1, sensitiveCount)
    }

    @Test
    fun `rejects fricative breath noise like f or sh`() {
        val detector = KissDetector(initialSensitivity = 0.8f).apply { start() }
        val rnd = Random(77)

        // Broadband high-frequency hiss (difference-filtered white noise -> ~4-8 kHz)
        var prev = 0f
        val fricativeFrames = (0 until 6).map {
            FloatArray(frameSize) {
                val n = (rnd.nextFloat() * 2f - 1f) * 0.25f
                val hp = n - prev
                prev = n
                hp.coerceIn(-1f, 1f)
            }
        } + (0 until 10).map { silenceFrame(seed = it) }

        assertEquals(0, feedFrames(detector, fricativeFrames).count { it.detected })
    }

    @Test
    fun `rejects spoken fuk word with fricative vowel and plosive`() {
        val detector = KissDetector(initialSensitivity = 0.8f).apply { start() }
        val rnd = Random(99)

        // "f" (broadband fricative, 80 ms)
        var prev = 0f
        val fFrames = (0 until 4).map {
            FloatArray(frameSize) {
                val n = (rnd.nextFloat() * 2f - 1f) * 0.22f
                val hp = n - prev
                prev = n
                hp.coerceIn(-1f, 1f)
            }
        }
        // "u" (voiced vowel 250 Hz + 500 Hz, 140 ms)
        val uFrames = (0 until 7).map { frameIdx ->
            FloatArray(frameSize) { i ->
                val t = (frameIdx * frameSize + i) / sampleRate.toFloat()
                (0.28f * sin(2.0 * PI * 250.0 * t) + 0.14f * sin(2.0 * PI * 500.0 * t)).toFloat()
            }
        }
        // "k" (sharp kiss-band plosive right after vowel, 60 ms)
        val kFrames = (0 until 3).map { kissFrame(it, totalFrames = 3, amplitude = 0.35f) }
        val trail = (0 until 10).map { silenceFrame(seed = 200 + it) }

        val detections = feedFrames(detector, fFrames + uFrames + kFrames + trail).count { it.detected }
        assertEquals(0, detections)
    }

    @Test
    fun `rejects laughter bursts containing voiced harmonics and breath`() {
        val detector = KissDetector(initialSensitivity = 0.8f).apply { start() }
        val rnd = Random(123)

        val laughFrames = mutableListOf<FloatArray>()
        repeat(3) { laughIdx ->
            // Each "ha" combines strong voiced harmonics + aspirative breath noise
            repeat(5) { f ->
                laughFrames.add(
                    FloatArray(frameSize) { i ->
                        val t = ((laughIdx * 12 + f) * frameSize + i) / sampleRate.toFloat()
                        val voice = 0.26f * sin(2.0 * PI * 280.0 * t).toFloat() +
                            0.14f * sin(2.0 * PI * 560.0 * t).toFloat()
                        val breath = (rnd.nextFloat() * 2f - 1f) * 0.12f
                        (voice + breath).coerceIn(-1f, 1f)
                    }
                )
            }
            repeat(6) { s -> laughFrames.add(silenceFrame(seed = laughIdx * 30 + s)) }
        }
        repeat(10) { s -> laughFrames.add(silenceFrame(seed = 300 + s)) }

        assertEquals(0, feedFrames(detector, laughFrames).count { it.detected })
    }

    @Test
    fun `HighPassFilter removes DC and attenuates 40 Hz rumble while preserving 2400 Hz kiss`() {
        val hp = HighPassFilter(sampleRateHz = 16_000f, cutoffHz = 75f)
        // Feed DC + 40 Hz rumble for 160 ms
        var rumbleOutSq = 0.0
        repeat(8) { f ->
            val frame = FloatArray(frameSize) { i ->
                val t = (f * frameSize + i) / 16_000.0
                (0.3f + 0.4f * sin(2.0 * PI * 40.0 * t)).toFloat()
            }
            hp.processInPlace(frame)
            if (f >= 4) {
                for (s in frame) rumbleOutSq += s * s
            }
        }
        val rumbleRms = kotlin.math.sqrt(rumbleOutSq / (4 * frameSize))
        assertTrue(rumbleRms < 0.22, "Expected DC/40Hz attenuation, got rms=$rumbleRms")

        hp.reset()
        val kiss = FloatArray(frameSize) { i ->
            0.4f * sin(2.0 * PI * 2400.0 * i / 16_000.0).toFloat()
        }
        hp.processInPlace(kiss)
        val kissRms = kotlin.math.sqrt(kiss.sumOf { (it * it).toDouble() } / kiss.size)
        assertTrue(kissRms > 0.26, "Expected 2.4 kHz kiss preserved, got rms=$kissRms")
    }

    @Test
    fun `personalized classifier threshold responds to sensitivity slider`() {
        val dummyClf = LogisticKissClassifier(
            weights = FloatArray(LogMelExtractor().featureCount) { 0f },
            bias = 0f,
            modelName = "personalized-v1"
        )
        val detector = KissDetector(
            classifier = dummyClf,
            classifierThreshold = 0.55f,
            initialSensitivity = 0.0f
        )
        val strictThreshold = detector.effectiveClassifierThreshold()
        detector.setSensitivity(0.5f)
        val balancedThreshold = detector.effectiveClassifierThreshold()
        detector.setSensitivity(1.0f)
        val sensitiveThreshold = detector.effectiveClassifierThreshold()

        assertTrue(strictThreshold > balancedThreshold, "Strict ($strictThreshold) must exceed Balanced ($balancedThreshold)")
        assertTrue(balancedThreshold > sensitiveThreshold, "Balanced ($balancedThreshold) must exceed Sensitive ($sensitiveThreshold)")
    }

    @Test
    fun `rejects high-pitched whistles chimes squeals and clinks in generic and personalized modes`() {
        val alwaysYesPersonal = object : KissClassifier {
            override val modelName: String = "personalized-v1"
            override fun predictKissProbability(logMelPatch: FloatArray, features: AcousticFeatures): Float = 0.99f
        }
        val detectors = listOf(
            "generic" to KissDetector(initialSensitivity = 0.85f).apply { start() },
            "fallback" to KissDetector(classifier = AcousticFallbackClassifier, initialSensitivity = 0.85f).apply { start() },
            "personalized" to KissDetector(classifier = alwaysYesPersonal, initialSensitivity = 0.85f).apply { start() }
        )

        val trail = (0 until 10).map { silenceFrame(seed = 500 + it) }
        val whistle2400 = (0 until 5).map { f ->
            FloatArray(frameSize) { i ->
                0.28f * sin(2.0 * PI * 2400.0 * (f * frameSize + i) / sampleRate).toFloat()
            }
        } + trail
        val rnd = Random(303)
        val notifChime = (0 until 6).map { f ->
            FloatArray(frameSize) { i ->
                val sampleIdx = f * frameSize + i
                val t = sampleIdx / sampleRate.toFloat()
                val env = exp(-t / 0.08f)
                (env * (0.24f * sin(2.0 * PI * 2637.0 * t).toFloat() +
                    0.12f * sin(2.0 * PI * 3951.0 * t).toFloat()) +
                    (rnd.nextFloat() * 2f - 1f) * 0.003f).coerceIn(-1f, 1f)
            }
        } + trail
        val falsetto = (0 until 5).map { f ->
            FloatArray(frameSize) { i ->
                val t = (f * frameSize + i) / sampleRate.toFloat()
                (0.22f * sin(2.0 * PI * 1100.0 * t).toFloat() +
                    0.30f * sin(2.0 * PI * 2200.0 * t).toFloat() +
                    0.14f * sin(2.0 * PI * 3300.0 * t).toFloat() +
                    (rnd.nextFloat() * 2f - 1f) * 0.02f).coerceIn(-1f, 1f)
            }
        } + trail
        val metalClink = (0 until 4).map { f ->
            FloatArray(frameSize) { i ->
                val t = (f * frameSize + i) / sampleRate.toFloat()
                val env = exp(-t / 0.025f)
                (env * (0.32f * sin(2.0 * PI * 3500.0 * t).toFloat() +
                    0.22f * sin(2.0 * PI * 5800.0 * t).toFloat())).coerceIn(-1f, 1f)
            }
        } + trail

        for ((label, det) in detectors) {
            det.reset(); det.start()
            assertEquals(0, feedFrames(det, whistle2400).count { it.detected }, "$label should reject 2.4 kHz whistle")
            det.reset(); det.start()
            assertEquals(0, feedFrames(det, notifChime).count { it.detected }, "$label should reject phone notification chime")
            det.reset(); det.start()
            assertEquals(0, feedFrames(det, falsetto).count { it.detected }, "$label should reject high-pitched falsetto squeal")
            det.reset(); det.start()
            assertEquals(0, feedFrames(det, metalClink).count { it.detected }, "$label should reject metallic clink")
        }
    }

    @Test
    fun `rejects sudden spikes mic pops finger snaps and 20ms bursts in both modes`() {
        val alwaysYesPersonal = object : KissClassifier {
            override val modelName: String = "personalized-v1"
            override fun predictKissProbability(logMelPatch: FloatArray, features: AcousticFeatures): Float = 0.99f
        }
        val detectors = listOf(
            "generic" to KissDetector(initialSensitivity = 0.90f).apply { start() },
            "personalized" to KissDetector(classifier = alwaysYesPersonal, initialSensitivity = 0.90f).apply { start() }
        )

        val trail = (0 until 10).map { silenceFrame(seed = 700 + it) }
        val micPop = listOf(
            FloatArray(frameSize) { idx ->
                when (idx) {
                    120 -> 0.9f
                    121 -> -0.7f
                    122 -> 0.4f
                    else -> 0.002f
                }
            },
            FloatArray(frameSize) { idx ->
                when (idx) {
                    20 -> 0.85f
                    21 -> -0.6f
                    else -> 0.002f
                }
            }
        ) + trail

        val rnd = Random(404)
        val snapFrame = FloatArray(frameSize) { i ->
            if (i < 100) 0.002f
            else {
                val t = (i - 100) / sampleRate.toFloat()
                (exp(-t / 0.0025f) * (0.6f * sin(2.0 * PI * 2600.0 * t).toFloat() +
                    0.4f * (rnd.nextFloat() * 2f - 1f))).coerceIn(-1f, 1f)
            }
        }
        val fingerSnap = listOf(snapFrame, snapFrame.copyOf()) + trail
        val singleFrameSpike = listOf(kissFrame(0, totalFrames = 1, amplitude = 0.5f)) + trail

        for ((label, det) in detectors) {
            det.reset(); det.start()
            assertEquals(0, feedFrames(det, micPop).count { it.detected }, "$label should reject mic pop impulse")
            det.reset(); det.start()
            assertEquals(0, feedFrames(det, fingerSnap).count { it.detected }, "$label should reject sharp finger snap")
            det.reset(); det.start()
            assertEquals(0, feedFrames(det, singleFrameSpike).count { it.detected }, "$label should reject 20ms single-frame spike")
        }
    }

    @Test
    fun `still detects realistic broad and close-attack kisses`() {
        val rnd = Random(808)
        val broadKiss = (0 until 5).map { f ->
            val env = 0.35f * exp(-0.9f * (f / 5f))
            FloatArray(frameSize) { i ->
                val t = (f * frameSize + i) / sampleRate.toFloat()
                val body = 0.35f * sin(2.0 * PI * 1650.0 * t).toFloat() +
                    0.32f * sin(2.0 * PI * 2150.0 * t).toFloat() +
                    0.28f * sin(2.0 * PI * 2780.0 * t).toFloat() +
                    0.22f * sin(2.0 * PI * 3420.0 * t).toFloat() +
                    (rnd.nextFloat() * 2f - 1f) * 0.42f
                (body * env).coerceIn(-1f, 1f)
            }
        } + (0 until 10).map { silenceFrame(seed = 900 + it) }

        val detector = KissDetector(initialSensitivity = 0.55f).apply { start() }
        assertEquals(1, feedFrames(detector, broadKiss).count { it.detected })
    }
}
