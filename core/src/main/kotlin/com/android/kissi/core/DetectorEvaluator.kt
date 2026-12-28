package com.android.kissi.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Pure-JVM benchmark comparing the legacy heuristic baseline vs. the Phase 4
 * two-stage pipeline on the exact same labeled streams.
 *
 * Note: Running without a real dataset evaluates a synthetic sanity suite only —
 * never confuse synthetic scores with real phone accuracy.
 */
object DetectorEvaluator {

    data class Metrics(
        val label: String,
        val trueEvents: Int,
        val predictedEvents: Int,
        val truePositives: Int,
        val falsePositives: Int,
        val falseNegatives: Int
    ) {
        val precision: Double
            get() = if (truePositives + falsePositives == 0) 0.0 else truePositives.toDouble() / (truePositives + falsePositives)
        val recall: Double
            get() = if (truePositives + falseNegatives == 0) 0.0 else truePositives.toDouble() / (truePositives + falseNegatives)
        val countError: Int get() = predictedEvents - trueEvents
    }

    data class LabeledClip(
        val name: String,
        val frames: List<FloatArray>,
        val expectedKissCount: Int
    )

    fun evaluate(label: String, clips: List<LabeledClip>, detectorFactory: () -> KissDetector): Metrics {
        var trueTotal = 0
        var predTotal = 0
        var tp = 0
        var fp = 0
        var fn = 0

        for (clip in clips) {
            val detector = detectorFactory()
            detector.start()
            val pred = clip.frames.count { detector.analyze(it) }
            trueTotal += clip.expectedKissCount
            predTotal += pred
            val matched = minOf(clip.expectedKissCount, pred)
            tp += matched
            fp += (pred - matched).coerceAtLeast(0)
            fn += (clip.expectedKissCount - matched).coerceAtLeast(0)
        }

        return Metrics(label, trueTotal, predTotal, tp, fp, fn)
    }

    fun syntheticSanitySuite(): List<LabeledClip> {
        val sr = 16_000f
        val size = 320
        val rnd = Random(7)

        fun silence(n: Int): List<FloatArray> = List(n) {
            FloatArray(size) { (rnd.nextFloat() * 2f - 1f) * 0.005f }
        }

        fun kiss(count: Int, gapFrames: Int): List<FloatArray> = buildList {
            repeat(count) {
                for (f in 0 until 4) {
                    val env = 0.42f * exp(-1.8f * (f / 4f))
                    add(FloatArray(size) { i ->
                        val t = (f * size + i) / sr
                        val tone = 0.55f * sin(2.0 * PI * 2400.0 * t).toFloat() +
                            0.35f * sin(2.0 * PI * 3700.0 * t).toFloat()
                        ((tone + (rnd.nextFloat() * 2f - 1f) * 0.35f) * env).coerceIn(-1f, 1f)
                    })
                }
                addAll(silence(gapFrames))
            }
            addAll(silence(10))
        }

        val fricativeClip = buildList {
            var prev = 0f
            repeat(8) {
                add(FloatArray(size) {
                    val n = (rnd.nextFloat() * 2f - 1f) * 0.25f
                    val hp = n - prev; prev = n; hp.coerceIn(-1f, 1f)
                })
            }
            addAll(silence(10))
        }

        return listOf(
            LabeledClip("rapid_10_kisses_300ms", kiss(10, 11), 10),
            LabeledClip("rhythm_6_kisses_460ms", kiss(6, 19), 6),
            LabeledClip("single_kiss", kiss(1, 10), 1),
            LabeledClip("fricative_hiss_negative", fricativeClip, 0)
        )
    }
}

fun main() {
    val clips = DetectorEvaluator.syntheticSanitySuite()
    val oldMetrics = DetectorEvaluator.evaluate("Old heuristic (500ms cooldown, periodic reject)", clips) {
        KissDetector(cooldownMillis = 500L, maxGapMs = 100L, rejectPeriodic = true)
    }
    val newMetrics = DetectorEvaluator.evaluate("Phase 4 pipeline (150ms cooldown, Stage-2 fallback)", clips) {
        KissDetector(classifier = AcousticFallbackClassifier, classifierThreshold = 0.55f)
    }

    println("=== SYNTHETIC SANITY CHECK (NOT real-phone accuracy!) ===")
    for (m in listOf(oldMetrics, newMetrics)) {
        println(
            "${m.label}: true=${m.trueEvents}, pred=${m.predictedEvents}, " +
                "err=${m.countError}, P=${"%.3f".format(m.precision)}, R=${"%.3f".format(m.recall)}"
        )
    }
    println("For real metrics, supply a Freesound API key and run tools/fetch_freesound.py + tools/train_classifier.py.")
}
