package com.android.kissi.core

import kotlin.math.exp

/**
 * Stage-2 on-device classifier labeling candidate bursts proposed by Stage 1.
 */
interface KissClassifier {
    val modelName: String

    /**
     * Returns probability in `[0.0f, 1.0f]` that the candidate burst is a true kiss.
     */
    fun predictKissProbability(logMelPatch: FloatArray, features: AcousticFeatures): Float
}

/**
 * Pure-Kotlin logistic regression classifier operating over standardized log-mel patches.
 * Zero ML runtime dependency, works identically on JVM and Android (and Phase 5 on-device training).
 */
class LogisticKissClassifier(
    val weights: FloatArray,
    val bias: Float,
    val mean: FloatArray = FloatArray(weights.size),
    val std: FloatArray = FloatArray(weights.size) { 1f },
    override val modelName: String = "logistic-logmel",
    val perSampleNormalize: Boolean = false
) : KissClassifier {

    init {
        require(weights.isNotEmpty()) { "Classifier weights must not be empty." }
        require(mean.size == weights.size) { "mean size must match weights size." }
        require(std.size == weights.size) { "std size must match weights size." }
    }

    override fun predictKissProbability(logMelPatch: FloatArray, features: AcousticFeatures): Float {
        require(logMelPatch.size == weights.size) {
            "Expected ${weights.size} features, got ${logMelPatch.size}."
        }
        val patch = if (perSampleNormalize) {
            var sum = 0.0
            for (v in logMelPatch) sum += v
            val avg = sum / logMelPatch.size
            var varSum = 0.0
            for (v in logMelPatch) {
                val d = v - avg
                varSum += d * d
            }
            val s = kotlin.math.sqrt(varSum / logMelPatch.size).let { if (it > 1e-4) it else 1.0 }
            FloatArray(logMelPatch.size) { i -> ((logMelPatch[i] - avg) / s).toFloat() }
        } else {
            logMelPatch
        }
        var z = bias.toDouble()
        for (i in weights.indices) {
            val s = if (std[i] > 1e-6f) std[i] else 1f
            val norm = (patch[i] - mean[i]) / s
            z += weights[i] * norm
        }
        return sigmoid(z).toFloat().coerceIn(0f, 1f)
    }

    private fun sigmoid(x: Double): Double = when {
        x >= 35.0 -> 1.0
        x <= -35.0 -> 0.0
        else -> 1.0 / (1.0 + exp(-x))
    }
}

/**
 * Transparent Stage-2 heuristic fallback used until real Freesound-trained weights are loaded.
 * Scores candidates on spectral kiss-band concentration, tonality (low flatness), and impulsiveness.
 */
object AcousticFallbackClassifier : KissClassifier {
    override val modelName: String = "heuristic-fallback"

    override fun predictKissProbability(logMelPatch: FloatArray, features: AcousticFeatures): Float {
        // Hard guard against pure whistles/beeps/chimes (near-zero flatness or ultra-narrow pitch)
        // and sharp needle impulses / mic pops (extreme crest factor).
        if (features.spectralFlatness < 0.015f ||
            features.peakToneRatio > 0.78f ||
            features.crestFactor < 1.65f ||
            features.crestFactor > 5.10f
        ) {
            return 0f
        }
        val kissConcentration = (features.kissBandRatio -
            features.voicedLowRatio * 0.85f -
            features.fricativeHighRatio * 0.70f).coerceIn(0f, 1f)
        val bandScore = ((kissConcentration - 0.18f) / 0.52f).coerceIn(0f, 1f)
        val tonalityScore = when {
            features.spectralFlatness <= 0.05f -> ((features.spectralFlatness - 0.015f) / 0.035f).coerceIn(0f, 1f)
            features.spectralFlatness <= 0.28f -> 1f
            else -> ((0.44f - features.spectralFlatness) / 0.16f).coerceIn(0f, 1f)
        }
        val crestScore = when {
            features.crestFactor <= 2.10f -> ((features.crestFactor - 1.65f) / 0.45f).coerceIn(0f, 1f)
            features.crestFactor <= 3.80f -> 1f
            else -> ((5.10f - features.crestFactor) / 1.30f).coerceIn(0f, 1f)
        }
        return (0.50f * bandScore + 0.30f * tonalityScore + 0.20f * crestScore).coerceIn(0f, 1f)
    }
}
