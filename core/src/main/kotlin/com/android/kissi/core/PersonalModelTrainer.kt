package com.android.kissi.core

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Result of on-device Phase 5 personalized model training and held-out validation.
 */
data class PersonalTrainingResult(
    val classifier: LogisticKissClassifier,
    val heldOutKissCaught: Int,
    val heldOutKissTotal: Int,
    val heldOutFalseCounts: Int,
    val heldOutNegativeTotal: Int,
    val threshold: Float
)

/**
 * Pure-Kotlin on-device trainer for Phase 5 personalized kiss detection.
 *
 * Trains an L2-regularized logistic regression classifier over standardized
 * [LogMelExtractor] patches (288 features), holding out one full kiss round
 * and the trailing portion of the negative round to report honest validation counts.
 */
object PersonalModelTrainer {

    const val DEFAULT_THRESHOLD = 0.55f
    private const val NEGATIVE_HOLDOUT_FRACTION = 0.30f

    fun trainAndEvaluate(
        kissRounds: List<List<FloatArray>>,
        negativePatches: List<FloatArray>,
        holdoutRoundIndex: Int = kissRounds.lastIndex,
        threshold: Float = DEFAULT_THRESHOLD,
        learningRate: Double = 0.08,
        regularization: Double = 0.12,
        iterations: Int = 500
    ): PersonalTrainingResult {
        require(kissRounds.size >= 2) { "Need at least 2 kiss rounds (1 train, 1 holdout)." }
        require(negativePatches.size >= 4) { "Need at least 4 negative patches for calibration." }

        val safeHoldoutIdx = holdoutRoundIndex.coerceIn(0, kissRounds.lastIndex)
        val extractor = LogMelExtractor()
        val trainPos = kissRounds.flatMapIndexed { idx, round ->
            if (idx == safeHoldoutIdx) emptyList() else round.map { extractor.normalizeDistance(it) }
        }
        val testPos = kissRounds[safeHoldoutIdx].map { extractor.normalizeDistance(it) }
        require(trainPos.isNotEmpty() && testPos.isNotEmpty()) {
            "Training and held-out kiss rounds must both contain captured kisses."
        }

        val normNegatives = negativePatches.map { extractor.normalizeDistance(it) }
        val negHoldoutCount = maxOf(1, (normNegatives.size * NEGATIVE_HOLDOUT_FRACTION).toInt())
            .coerceAtMost(normNegatives.size - 1)
        val splitPoint = normNegatives.size - negHoldoutCount
        val trainNeg = normNegatives.subList(0, splitPoint)
        val testNeg = normNegatives.subList(splitPoint, normNegatives.size)

        val dim = trainPos.first().size
        require(
            trainPos.all { it.size == dim } &&
                testPos.all { it.size == dim } &&
                negativePatches.all { it.size == dim }
        ) { "All feature vectors must have identical length ($dim)." }

        val allTrain = trainPos + trainNeg
        val mean = FloatArray(dim)
        val std = FloatArray(dim)
        for (vec in allTrain) {
            for (d in 0 until dim) {
                mean[d] += vec[d]
            }
        }
        val invN = 1f / allTrain.size
        for (d in 0 until dim) {
            mean[d] *= invN
        }
        for (vec in allTrain) {
            for (d in 0 until dim) {
                val diff = vec[d] - mean[d]
                std[d] += diff * diff
            }
        }
        for (d in 0 until dim) {
            val s = sqrt(std[d] * invN)
            std[d] = if (s > 1e-4f) s else 1f
        }

        // Class-balanced weights so unequal pos/neg counts don't bias toward either class
        val posWeight = 0.5 / trainPos.size
        val negWeight = 0.5 / trainNeg.size

        val normTrain = Array(allTrain.size) { i ->
            val src = allTrain[i]
            DoubleArray(dim) { d -> ((src[d] - mean[d]) / std[d]).toDouble() }
        }
        val labels = DoubleArray(allTrain.size) { i -> if (i < trainPos.size) 1.0 else 0.0 }
        val sampleWeights = DoubleArray(allTrain.size) { i ->
            if (i < trainPos.size) posWeight else negWeight
        }

        val w = DoubleArray(dim)
        var b = 0.0
        val gradW = DoubleArray(dim)

        repeat(iterations) {
            gradW.fill(0.0)
            var gradB = 0.0
            for (i in normTrain.indices) {
                val x = normTrain[i]
                var z = b
                for (d in 0 until dim) {
                    z += w[d] * x[d]
                }
                val p = sigmoid(z)
                val err = (p - labels[i]) * sampleWeights[i]
                for (d in 0 until dim) {
                    gradW[d] += err * x[d]
                }
                gradB += err
            }
            for (d in 0 until dim) {
                w[d] -= learningRate * (gradW[d] + regularization * w[d] / allTrain.size)
            }
            b -= learningRate * gradB
        }

        val classifier = LogisticKissClassifier(
            weights = FloatArray(dim) { w[it].toFloat() },
            bias = b.toFloat(),
            mean = mean,
            std = std,
            modelName = "personalized-v1",
            perSampleNormalize = true
        )

        val dummyFeatures = AcousticFeatures(0.1f, 0.2f, 2f, 0.2f, 0.7f)
        // testPos/testNeg are already mean-normalized, so compare against raw-normalized equivalents
        val caught = kissRounds[safeHoldoutIdx].count {
            classifier.predictKissProbability(it, dummyFeatures) >= threshold
        }
        val falseCounts = negativePatches.subList(splitPoint, negativePatches.size).count {
            classifier.predictKissProbability(it, dummyFeatures) >= threshold
        }

        return PersonalTrainingResult(
            classifier = classifier,
            heldOutKissCaught = caught,
            heldOutKissTotal = testPos.size,
            heldOutFalseCounts = falseCounts,
            heldOutNegativeTotal = testNeg.size,
            threshold = threshold
        )
    }

    /**
     * Extracts one log-mel patch for every non-silent window across a continuous negative round.
     */
    fun extractNegativePatches(
        frames: List<FloatArray>,
        extractor: LogMelExtractor = LogMelExtractor(),
        strideFrames: Int = 6,
        minRms: Float = 0.004f
    ): List<FloatArray> {
        val window = extractor.numFrames
        if (frames.size < window) {
            return if (frames.isNotEmpty()) listOf(extractor.extractPatch(frames)) else emptyList()
        }
        val patches = mutableListOf<FloatArray>()
        var start = 0
        while (start + window <= frames.size) {
            val slice = frames.subList(start, start + window)
            val maxRms = slice.maxOfOrNull { AcousticFeatureExtractor.extract(it).rms } ?: 0f
            if (maxRms >= minRms) {
                patches.add(extractor.extractPatch(slice))
            }
            start += strideFrames.coerceAtLeast(1)
        }
        // Fallback if user was very quiet during negative round
        if (patches.isEmpty()) {
            var idx = 0
            while (idx + window <= frames.size) {
                patches.add(extractor.extractPatch(frames.subList(idx, idx + window)))
                idx += strideFrames.coerceAtLeast(1)
            }
        }
        return patches
    }

    private fun sigmoid(x: Double): Double = when {
        x >= 35.0 -> 1.0
        x <= -35.0 -> 0.0
        else -> 1.0 / (1.0 + exp(-x))
    }
}
