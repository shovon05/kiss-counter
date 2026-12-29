package com.android.kissi.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class PersonalModelTrainerTest {

    private val sr = 16_000f
    private val frameSize = 320
    private val extractor = LogMelExtractor()

    private fun kissPatch(seed: Int, amplitude: Float = 0.38f): FloatArray {
        val rnd = Random(seed)
        val frames = List(12) { f ->
            val env = if (f in 4..8) {
                amplitude * exp(-1.1f * ((f - 4) / 5f))
            } else {
                0.004f
            }
            FloatArray(frameSize) { i ->
                val t = (f * frameSize + i) / sr
                val tone = 0.55f * sin(2.0 * PI * (2300.0 + rnd.nextDouble(-120.0, 120.0)) * t).toFloat() +
                    0.35f * sin(2.0 * PI * 3600.0 * t).toFloat()
                ((tone + (rnd.nextFloat() * 2f - 1f) * 0.25f) * env).coerceIn(-1f, 1f)
            }
        }
        return extractor.extractPatch(frames)
    }

    @Test
    fun `detects quiet distant kisses after training on loud close kisses`() {
        val kissRounds = (0 until 5).map { r ->
            (0 until 10).map { k ->
                // Rounds 0..3 loud close, Round 4 quiet distant (~20 dB quieter)
                val amp = if (r == 4) 0.05f else 0.42f
                kissPatch(r * 100 + k, amplitude = amp)
            }
        }
        val negPatches = (0 until 30).map { negativePatch(2000 + it) }

        val result = PersonalModelTrainer.trainAndEvaluate(
            kissRounds = kissRounds,
            negativePatches = negPatches,
            holdoutRoundIndex = 4
        )
        assertTrue(
            result.heldOutKissCaught >= 8,
            "Distance-invariant model should catch >=8/10 quiet distant kisses, got ${result.heldOutKissCaught}"
        )
    }

    @Test
    fun `extractPeakCenteredPatch finds delayed kiss peak for manual tap`() {
        val silent = List(30) { FloatArray(frameSize) { 0.002f } }
        val kiss = List(5) { f ->
            FloatArray(frameSize) { i ->
                0.3f * sin(2.0 * PI * 2400.0 * (f * frameSize + i) / sr).toFloat()
            }
        }
        val trailingDelay = List(25) { FloatArray(frameSize) { 0.002f } } // 500 ms reaction delay
        val full = silent + kiss + trailingDelay
        val patch = extractor.extractPeakCenteredPatch(full, searchStartIndex = 0)
        assertEquals(extractor.featureCount, patch.size)
        // Must contain actual kiss energy, not silence (-13.8)
        assertTrue(patch.max() > -5f, "Peak-centered patch should capture delayed kiss, max=${patch.max()}")
    }

    private fun negativePatch(seed: Int): FloatArray {
        val rnd = Random(seed)
        val frames = List(12) { f ->
            FloatArray(frameSize) { i ->
                val t = (f * frameSize + i) / sr
                if (seed % 2 == 0) {
                    // Voiced speech / laugh harmonic
                    (0.28f * sin(2.0 * PI * 240.0 * t).toFloat() +
                        0.15f * sin(2.0 * PI * 480.0 * t).toFloat() +
                        (rnd.nextFloat() * 2f - 1f) * 0.05f).coerceIn(-1f, 1f)
                } else {
                    // Fricative / rustle noise
                    ((rnd.nextFloat() * 2f - 1f) * 0.18f).coerceIn(-1f, 1f)
                }
            }
        }
        return extractor.extractPatch(frames)
    }

    @Test
    fun `trains on 4 kiss rounds and validates accurately on held-out 5th round`() {
        val kissRounds = (0 until 5).map { r ->
            (0 until 10).map { k -> kissPatch(r * 100 + k) }
        }
        val negPatches = (0 until 30).map { negativePatch(1000 + it) }

        val result = PersonalModelTrainer.trainAndEvaluate(
            kissRounds = kissRounds,
            negativePatches = negPatches,
            holdoutRoundIndex = 4
        )

        assertEquals(10, result.heldOutKissTotal)
        assertTrue(result.heldOutKissCaught >= 9, "Expected >=9/10 kisses caught, got ${result.heldOutKissCaught}")
        assertTrue(result.heldOutFalseCounts <= 1, "Expected <=1 false count, got ${result.heldOutFalseCounts}")
        assertEquals("personalized-v1", result.classifier.modelName)
    }

    @Test
    fun `extractNegativePatches produces windows across continuous audio`() {
        val frames = List(40) { f ->
            FloatArray(frameSize) { i ->
                (0.2f * sin(2.0 * PI * 220.0 * (f * frameSize + i) / sr)).toFloat()
            }
        }
        val patches = PersonalModelTrainer.extractNegativePatches(frames, extractor)
        assertTrue(patches.size >= 4)
        assertTrue(patches.all { it.size == extractor.featureCount })
    }

    @Test
    fun `extractPeakCenteredPatch ignores loud low-frequency thump and selects kiss transient`() {
        val thump = List(6) { f ->
            FloatArray(frameSize) { i ->
                0.35f * sin(2.0 * PI * 75.0 * (f * frameSize + i) / sr).toFloat()
            }
        }
        val gap = List(6) { FloatArray(frameSize) { 0.001f } }
        val kiss = List(5) { f ->
            FloatArray(frameSize) { i ->
                val t = (f * frameSize + i) / sr
                0.28f * sin(2.0 * PI * 2600.0 * t).toFloat()
            }
        }
        val tail = List(12) { FloatArray(frameSize) { 0.001f } }
        val patch = extractor.extractPeakCenteredPatch(thump + gap + kiss + tail, searchStartIndex = 0)
        // High-frequency mel bins (indices 12..23) should carry strong kiss energy
        var highSum = 0.0
        var lowSum = 0.0
        for (t in 0 until extractor.numFrames) {
            val row = t * extractor.numMels
            for (m in 0 until 6) lowSum += patch[row + m]
            for (m in 12 until 22) highSum += patch[row + m]
        }
        assertTrue(
            highSum / 10.0 > lowSum / 6.0,
            "Kiss-weighted peak search should center on the 2.6 kHz kiss rather than the 75 Hz thump"
        )
    }

    @Test
    fun `extractNegativePatches adds hard negatives around energetic bursts chronologically`() {
        val frames = MutableList(60) { FloatArray(frameSize) { 0.006f } }
        // Inject sharp non-kiss clap/tap burst at frame 15 and frame 45
        for (idx in listOf(15, 45)) {
            frames[idx] = FloatArray(frameSize) { i ->
                0.4f * sin(2.0 * PI * 1800.0 * i / sr).toFloat()
            }
        }
        val patches = PersonalModelTrainer.extractNegativePatches(frames, extractor, strideFrames = 10, minRms = 0.004f)
        // Should contain more patches than plain stride-10 count (5)
        assertTrue(patches.size > 5, "Expected peak-centered hard negatives to be added, got ${patches.size}")
    }
}
