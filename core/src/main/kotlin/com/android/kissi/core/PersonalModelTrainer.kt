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
        learningRate: Double = 0.12,
        regularization: Double = 6.0,
        iterations: Int = 600
    ): PersonalTrainingResult {
        require(kissRounds.size >= 2) { "Need at least 2 kiss rounds (1 train, 1 holdout)." }
        require(negativePatches.size >= 4) { "Need at least 4 negative patches for calibration." }

        val safeHoldoutIdx = holdoutRoundIndex.coerceIn(0, kissRounds.lastIndex)
        val extractor = LogMelExtractor()
        val rawTrainPos = kissRounds.flatMapIndexed { idx, round ->
            if (idx == safeHoldoutIdx) emptyList() else round
        }
        val rawTestPos = kissRounds[safeHoldoutIdx]
        require(rawTrainPos.isNotEmpty() && rawTestPos.isNotEmpty()) {
            "Training and held-out kiss rounds must both contain captured kisses."
        }

        val dim = rawTrainPos.first().size
        require(
            rawTrainPos.all { it.size == dim } &&
                rawTestPos.all { it.size == dim } &&
                negativePatches.all { it.size == dim }
        ) { "All feature vectors must have identical length ($dim)." }

        val negHoldoutCount = maxOf(1, (negativePatches.size * NEGATIVE_HOLDOUT_FRACTION).toInt())
            .coerceAtMost(negativePatches.size - 1)
        val splitPoint = negativePatches.size - negHoldoutCount
        val rawTrainNeg = negativePatches.subList(0, splitPoint)
        val rawTestNeg = negativePatches.subList(splitPoint, negativePatches.size)

        // 1. Honest held-out evaluation (train on 4 rounds + leading negatives, eval on Round 5 + trailing negatives)
        val evalClassifier = fitLogisticClassifier(
            rawPositives = augmentTimeShifts(rawTrainPos, extractor),
            rawNegatives = rawTrainNeg,
            extractor = extractor,
            learningRate = learningRate,
            regularization = regularization,
            iterations = iterations
        )

        val dummyFeatures = AcousticFeatures(0.1f, 0.2f, 2f, 0.2f, 0.7f)
        val caught = rawTestPos.count {
            evalClassifier.predictKissProbability(it, dummyFeatures) >= threshold
        }
        val falseCounts = rawTestNeg.count {
            evalClassifier.predictKissProbability(it, dummyFeatures) >= threshold
        }

        // 2. Final deployed model uses ALL 5 kiss rounds + ALL negative patches (+25% real data)
        val allRawPos = kissRounds.flatten()
        val finalClassifier = fitLogisticClassifier(
            rawPositives = augmentTimeShifts(allRawPos, extractor),
            rawNegatives = negativePatches,
            extractor = extractor,
            learningRate = learningRate,
            regularization = regularization,
            iterations = iterations
        )

        return PersonalTrainingResult(
            classifier = finalClassifier,
            heldOutKissCaught = caught,
            heldOutKissTotal = rawTestPos.size,
            heldOutFalseCounts = falseCounts,
            heldOutNegativeTotal = rawTestNeg.size,
            threshold = threshold
        )
    }

    private fun augmentTimeShifts(
        rawPatches: List<FloatArray>,
        extractor: LogMelExtractor
    ): List<FloatArray> {
        if (rawPatches.isEmpty() || rawPatches.first().size != extractor.featureCount) {
            return rawPatches
        }
        val out = ArrayList<FloatArray>(rawPatches.size * 3)
        for (p in rawPatches) {
            out.add(p)
            out.add(extractor.shiftPatchFrames(p, -1))
            out.add(extractor.shiftPatchFrames(p, 1))
        }
        return out
    }

    private fun fitLogisticClassifier(
        rawPositives: List<FloatArray>,
        rawNegatives: List<FloatArray>,
        extractor: LogMelExtractor,
        learningRate: Double,
        regularization: Double,
        iterations: Int
    ): LogisticKissClassifier {
        val trainPos = rawPositives.map { extractor.normalizeDistance(it) }
        val trainNeg = rawNegatives.map { extractor.normalizeDistance(it) }
        val dim = trainPos.first().size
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
        val regScale = regularization / allTrain.size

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
                w[d] -= learningRate * (gradW[d] + regScale * w[d])
            }
            b -= learningRate * gradB
        }

        return LogisticKissClassifier(
            weights = FloatArray(dim) { w[it].toFloat() },
            bias = b.toFloat(),
            mean = mean,
            std = std,
            modelName = "personalized-v1",
            perSampleNormalize = true
        )
    }

    /**
     * Extracts log-mel patches across a continuous negative round, combining regular
     * active windows with peak-centered **hard negatives** (laughs, taps, plosives, rustles)
     * so the classifier learns to reject sharp non-kiss bursts.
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
        val candidates = mutableListOf<Pair<Int, FloatArray>>()
        val frameRms = FloatArray(frames.size) { i ->
            AcousticFeatureExtractor.extract(frames[i]).rms
        }

        var start = 0
        while (start + window <= frames.size) {
            var maxRms = 0f
            for (i in start until start + window) {
                if (frameRms[i] > maxRms) maxRms = frameRms[i]
            }
            if (maxRms >= minRms) {
                candidates.add(start to extractor.extractPatch(frames.subList(start, start + window)))
            }
            start += strideFrames.coerceAtLeast(1)
        }

        // Add peak-centered hard negatives around local energy maxima (taps, laughs, "f"/"k")
        val hardNegThreshold = maxOf(minRms * 2.0f, 0.012f)
        var lastPeak = -window
        for (i in 1 until frames.lastIndex) {
            val r = frameRms[i]
            if (r >= hardNegThreshold && r >= frameRms[i - 1] && r >= frameRms[i + 1] && i - lastPeak >= 8) {
                val half = window / 2
                val pStart = (i - half).coerceIn(0, frames.size - window)
                candidates.add(pStart to extractor.extractPatch(frames.subList(pStart, pStart + window)))
                lastPeak = i
            }
        }

        // Sort chronologically so the trailing 30% holdout contains a realistic mix
        // of regular speech windows AND hard negative bursts.
        val patches = candidates.sortedBy { it.first }.map { it.second }.toMutableList()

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
