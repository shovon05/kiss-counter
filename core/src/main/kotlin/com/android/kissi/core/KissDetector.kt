package com.android.kissi.core

import kotlin.math.abs

/**
 * Result of analyzing a single audio frame in [KissDetector].
 *
 * @property detected `true` if a complete kiss burst was confirmed on this frame.
 * @property confidence Confidence score in `[0.0f, 1.0f]` (`frame` confidence while analyzing,
 *   or aggregated burst confidence when [detected] is `true`).
 * @property durationMillis Confirmed burst duration in milliseconds when [detected] is `true`.
 * @property state Current [DetectorState] after processing the frame.
 * @property features Acoustic features extracted from the frame.
 */
data class DetectionResult(
    val detected: Boolean,
    val confidence: Float,
    val durationMillis: Long,
    val state: DetectorState,
    val features: AcousticFeatures
)

/**
 * Stateful, real-time acoustic kiss-event detector implementing `docs/DETECTION_RULES.md`,
 * `docs/KISS_EVENT.md`, and `docs/ENGINE_STATE_MACHINE.md`.
 *
 * Uses sample-driven progression time so detection behaves identically on live 16 kHz hardware
 * streams and deterministic unit tests.
 */
class KissDetector(
    private val sampleRateHz: Int = AudioFormatSpec.REQUIRED_SAMPLE_RATE_HZ,
    private val minDurationMs: Long = DEFAULT_MIN_DURATION_MS,
    private val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    private val maxGapMs: Long = DEFAULT_MAX_GAP_MS,
    private val cooldownMillis: Long = DEFAULT_COOLDOWN_MS,
    private val minConsecutiveFrames: Int = DEFAULT_MIN_CONSECUTIVE_FRAMES,
    initialSensitivity: Float = DEFAULT_SENSITIVITY,
    private val rejectPeriodic: Boolean = false,
    private val classifier: KissClassifier? = null,
    private val classifierThreshold: Float = DEFAULT_CLASSIFIER_THRESHOLD,
    private val logMelExtractor: LogMelExtractor = LogMelExtractor()
) {
    private var state: DetectorState = DetectorState.INITIALIZED
    private var sensitivity: Float = initialSensitivity.coerceIn(0f, 1f)

    // Sample-clock progression (in milliseconds) for deterministic temporal gating
    private var elapsedMs: Long = 0L

    // Adaptive background noise floor (asymmetric EMA tracking quiet baseline)
    private var noiseFloor: Float = INITIAL_NOISE_FLOOR

    // Active candidate burst state (used while in ANALYZING)
    private var burstStartMs: Long = 0L
    private var lastActiveMs: Long = 0L
    private var activeFrameCount: Int = 0
    private var confidenceSum: Float = 0f
    private var maxConfidence: Float = 0f
    private var peakFeatures: AcousticFeatures? = null

    // Rolling PCM ring larger than patch size so we center on the burst peak even after trailing silence
    // Reuses fixed FloatArray slots to stay allocation-free during live capture.
    private val contextCapacity = logMelExtractor.numFrames * 3
    private val frameRing = ArrayList<FloatArray>(contextCapacity)
    private var ringWriteIndex = 0
    private var ringCount = 0
    private var trailingGapFrames = 0

    // Cooldown and long-audio refractory state
    private var cooldownUntilMs: Long = 0L
    private var refractoryUntilSilence: Boolean = false
    private var lastSilenceMs: Long = 0L
    private var inSilenceGap: Boolean = false

    // Voiced-speech context tracking to reject plosives/fricatives in words ("fuk", laughter)
    private var lastVoicedMs: Long = -10_000L
    private var burstFollowedByVoice: Boolean = false

    // Recent confirmed/candidate onset timestamps for robotic periodicity rejection
    private val recentBurstOnsets = ArrayDeque<Long>(PERIODIC_HISTORY_SIZE)

    /** Returns the current [DetectorState]. */
    fun getState(): DetectorState = state

    /** Returns the current normalized sensitivity in `[0.0f, 1.0f]`. */
    fun getSensitivity(): Float = sensitivity

    /** Updates sensitivity (`0.0f` = strict, `0.5f` = balanced, `1.0f` = sensitive). */
    fun setSensitivity(value: Float) {
        sensitivity = value.coerceIn(0f, 1f)
    }

    /** Returns the current adaptive background noise floor estimate. */
    fun getNoiseFloor(): Float = noiseFloor

    /** Transitions from [DetectorState.INITIALIZED] to [DetectorState.LISTENING]. */
    fun start() {
        if (state == DetectorState.ERROR) return
        resetBurstState()
        refractoryUntilSilence = false
        state = DetectorState.LISTENING
    }

    /** Resets operational buffers and transitions back to [DetectorState.INITIALIZED]. */
    fun reset() {
        resetBurstState()
        elapsedMs = 0L
        cooldownUntilMs = 0L
        noiseFloor = INITIAL_NOISE_FLOOR
        refractoryUntilSilence = false
        inSilenceGap = false
        lastVoicedMs = -10_000L
        burstFollowedByVoice = false
        recentBurstOnsets.clear()
        frameRing.clear()
        ringWriteIndex = 0
        ringCount = 0
        trailingGapFrames = 0
        state = DetectorState.INITIALIZED
    }

    /** Transitions detector into [DetectorState.ERROR] until [reset] is called. */
    fun fail() {
        resetBurstState()
        state = DetectorState.ERROR
    }

    /**
     * Convenience boolean wrapper around [analyzeFrame] for simple callers.
     */
    fun analyze(frame: FloatArray): Boolean = analyzeFrame(frame).detected

    /**
     * Analyzes one contiguous PCM audio frame and advances the detector state machine.
     */
    fun analyzeFrame(frame: FloatArray): DetectionResult {
        if (state == DetectorState.ERROR) {
            return DetectionResult(
                detected = false,
                confidence = 0f,
                durationMillis = 0L,
                state = DetectorState.ERROR,
                features = AcousticFeatures(0f, 0f, 0f, 0f, 0f)
            )
        }

        val features = try {
            AcousticFeatureExtractor.extract(frame)
        } catch (e: IllegalArgumentException) {
            fail()
            throw e
        }

        if (state == DetectorState.INITIALIZED) {
            state = DetectorState.LISTENING
        }

        val frameDurationMs = ((frame.size * 1000L) / sampleRateHz).coerceAtLeast(1L)
        val frameStartMs = elapsedMs
        elapsedMs += frameDurationMs

        if (classifier != null) {
            pushRecentFrame(frame)
        }

        val isVoicedFrame = features.rms >= VOICED_MIN_RMS &&
            features.voicedLowRatio >= VOICED_LOW_RATIO_THRESHOLD
        if (isVoicedFrame) {
            lastVoicedMs = elapsedMs
            if (state == DetectorState.ANALYZING) {
                burstFollowedByVoice = true
            }
        }

        // Handle COOLDOWN -> LISTENING transition once cooldown expires
        if (state == DetectorState.COOLDOWN) {
            if (frameStartMs < cooldownUntilMs) {
                updateNoiseFloorSlowly(features.rms)
                return DetectionResult(
                    detected = false,
                    confidence = 0f,
                    durationMillis = 0L,
                    state = state,
                    features = features
                )
            }
            state = DetectorState.LISTENING
        }

        val snr = features.rms / maxOf(noiseFloor, MIN_NOISE_FLOOR)
        val frameConfidence = scoreFrame(features, snr)
        val isCandidateFrame = isCandidate(features, snr, frameConfidence)

        // If a previous burst exceeded maxDurationMs (continuous speech/music), wait for silence
        if (refractoryUntilSilence) {
            if (!isCandidateFrame) {
                if (!inSilenceGap) {
                    inSilenceGap = true
                    lastSilenceMs = frameStartMs
                }
                if (elapsedMs - lastSilenceMs >= maxGapMs) {
                    refractoryUntilSilence = false
                    inSilenceGap = false
                }
            } else {
                inSilenceGap = false
            }
            updateNoiseFloorSlowly(features.rms)
            return DetectionResult(
                detected = false,
                confidence = frameConfidence,
                durationMillis = 0L,
                state = state,
                features = features
            )
        }

        return when (state) {
            DetectorState.LISTENING -> {
                if (isCandidateFrame) {
                    // Transition LISTENING -> ANALYZING
                    state = DetectorState.ANALYZING
                    burstStartMs = frameStartMs
                    lastActiveMs = elapsedMs
                    activeFrameCount = 1
                    trailingGapFrames = 0
                    confidenceSum = frameConfidence
                    maxConfidence = frameConfidence
                    peakFeatures = features
                    burstFollowedByVoice = false
                } else {
                    updateNoiseFloor(features.rms)
                }
                DetectionResult(
                    detected = false,
                    confidence = frameConfidence,
                    durationMillis = 0L,
                    state = state,
                    features = features
                )
            }

            DetectorState.ANALYZING -> {
                if (isCandidateFrame) {
                    lastActiveMs = elapsedMs
                    activeFrameCount++
                    trailingGapFrames = 0
                    confidenceSum += frameConfidence
                    if (frameConfidence > maxConfidence) {
                        maxConfidence = frameConfidence
                        peakFeatures = features
                    }

                    val currentSpanMs = lastActiveMs - burstStartMs
                    if (currentSpanMs > maxDurationMs) {
                        // Too long -> continuous audio / speech rejection
                        resetBurstState()
                        refractoryUntilSilence = true
                        inSilenceGap = false
                        state = DetectorState.LISTENING
                    }

                    DetectionResult(
                        detected = false,
                        confidence = frameConfidence,
                        durationMillis = 0L,
                        state = state,
                        features = features
                    )
                } else {
                    val gapMs = elapsedMs - lastActiveMs
                    trailingGapFrames++
                    if (gapMs <= maxGapMs) {
                        // Allow short intra-kiss dip (<= 100 ms per KISS_EVENT.md)
                        DetectionResult(
                            detected = false,
                            confidence = frameConfidence,
                            durationMillis = 0L,
                            state = state,
                            features = features
                        )
                    } else {
                        // Gap exceeded maxGapMs: evaluate candidate burst
                        evaluateCompletedBurst(features)
                    }
                }
            }

            DetectorState.INITIALIZED,
            DetectorState.COOLDOWN,
            DetectorState.ERROR -> DetectionResult(
                detected = false,
                confidence = 0f,
                durationMillis = 0L,
                state = state,
                features = features
            )
        }
    }

    private fun evaluateCompletedBurst(features: AcousticFeatures): DetectionResult {
        val activeDurationMs = (lastActiveMs - burstStartMs).coerceAtLeast(0L)
        val avgConfidence = if (activeFrameCount > 0) confidenceSum / activeFrameCount else 0f
        val aggregatedConfidence = (0.55f * maxConfidence + 0.45f * avgConfidence).coerceIn(0f, 1f)
        val onsetMs = burstStartMs
        val bestFeatures = peakFeatures ?: features

        val isPersonalizedMl = classifier != null && classifier !== AcousticFallbackClassifier
        // Even in personalized mode, require >= 40 ms (2 frames) so sudden 20 ms spikes never count.
        val meetsDuration = activeDurationMs in minDurationMs..maxDurationMs
        val meetsStability = activeFrameCount >= minConsecutiveFrames
        val meetsStage1Confidence = when {
            isPersonalizedMl -> aggregatedConfidence >= (confidenceThreshold() * 0.55f)
            classifier != null -> aggregatedConfidence >= (confidenceThreshold() * 0.72f)
            else -> aggregatedConfidence >= confidenceThreshold()
        }
        val isPeriodic = if (rejectPeriodic) checkAndRecordPeriodicity(onsetMs) else false
        val isTonalOrSpike = bestFeatures.spectralFlatness < MIN_SPECTRAL_FLATNESS ||
            bestFeatures.peakToneRatio > MAX_PEAK_TONE_RATIO ||
            bestFeatures.crestFactor < MIN_CREST_FACTOR ||
            bestFeatures.crestFactor > MAX_CREST_FACTOR
        val attachedToVoice = if (isPersonalizedMl) {
            false // Let the user's trained model decide kiss vs. speech context
        } else {
            (onsetMs - lastVoicedMs) in 0L..VOICED_CONTEXT_MS || burstFollowedByVoice
        }

        val activeThreshold = effectiveClassifierThreshold()
        val confirmedConfidence = if (
            classifier != null &&
            meetsDuration &&
            meetsStability &&
            meetsStage1Confidence &&
            !isPeriodic &&
            !isTonalOrSpike &&
            !attachedToVoice
        ) {
            // Dynamically size lookback from burst length + trailing gap so long kisses aren't clipped
            val windowList = snapshotRecentFrames()
            val lookbackFrames = (activeFrameCount + trailingGapFrames + 4)
                .coerceAtLeast(logMelExtractor.numFrames)
            val searchStart = (windowList.size - lookbackFrames).coerceAtLeast(0)
            val patch = logMelExtractor.extractPeakCenteredPatch(windowList, searchStart)
            classifier.predictKissProbability(patch, bestFeatures)
        } else {
            aggregatedConfidence
        }
        val confirmed = meetsDuration &&
            meetsStability &&
            meetsStage1Confidence &&
            !isPeriodic &&
            !isTonalOrSpike &&
            !attachedToVoice &&
            (classifier == null || confirmedConfidence >= activeThreshold)

        resetBurstState()

        return if (confirmed) {
            // ANALYZING -> COOLDOWN (only transition that increments kiss count)
            state = DetectorState.COOLDOWN
            cooldownUntilMs = elapsedMs + cooldownMillis
            DetectionResult(
                detected = true,
                confidence = confirmedConfidence,
                durationMillis = activeDurationMs,
                state = state,
                features = features
            )
        } else {
            // ANALYZING -> LISTENING (candidate rejected)
            state = DetectorState.LISTENING
            DetectionResult(
                detected = false,
                confidence = confirmedConfidence,
                durationMillis = activeDurationMs,
                state = state,
                features = features
            )
        }
    }

    private fun isCandidate(
        features: AcousticFeatures,
        snr: Float,
        frameConfidence: Float
    ): Boolean {
        val isPersonalizedMl = classifier != null && classifier !== AcousticFallbackClassifier
        val minRms = minRmsThreshold()
        val passesAntiToneAndSpike = features.spectralFlatness >= MIN_SPECTRAL_FLATNESS &&
            features.peakToneRatio <= MAX_PEAK_TONE_RATIO &&
            features.crestFactor in MIN_CREST_FACTOR..MAX_CREST_FACTOR
        if (!passesAntiToneAndSpike) return false

        if (isPersonalizedMl) {
            // Recall-tuned Stage 1 so quiet/distant kisses reach the personalized classifier,
            // while still rejecting pure high-pitched tones, needle spikes, and sibilant hiss.
            val stage1Rms = lerp(0.011f, 0.0045f, sensitivity)
            val stage1Snr = lerp(2.15f, 1.45f, sensitivity)
            val stage1KissBand = lerp(0.22f, 0.14f, sensitivity)
            return features.rms >= minOf(stage1Rms, minRms * 0.65f) &&
                snr >= stage1Snr &&
                features.kissBandRatio >= stage1KissBand &&
                features.voicedLowRatio <= 0.65f &&
                features.fricativeHighRatio <= MAX_PERSONAL_FRICATIVE_HIGH_RATIO &&
                features.spectralFlatness <= MAX_PERSONAL_SPECTRAL_FLATNESS
        }
        val recallScale = if (classifier != null) 0.80f else 1.0f
        val requiredSnr = snrThreshold() * 0.85f * recallScale
        return features.rms >= minRms * recallScale &&
            snr >= requiredSnr &&
            features.highFreqRatio >= MIN_CANDIDATE_HF_RATIO * recallScale &&
            features.zeroCrossingRate >= MIN_CANDIDATE_ZCR * recallScale &&
            features.kissBandRatio >= MIN_KISS_BAND_RATIO * recallScale &&
            features.voicedLowRatio <= MAX_VOICED_LOW_RATIO &&
            features.fricativeHighRatio <= MAX_FRICATIVE_HIGH_RATIO &&
            features.spectralFlatness <= MAX_SPECTRAL_FLATNESS &&
            frameConfidence >= MIN_CANDIDATE_CONFIDENCE * recallScale
    }

    private fun scoreFrame(features: AcousticFeatures, snr: Float): Float {
        val snrTarget = snrThreshold()
        val snrScore = ((snr - snrTarget * 0.6f) / (snrTarget * 1.8f)).coerceIn(0f, 1f)

        // Lip-smack bursts concentrate energy in 1.4–4.3 kHz, with low voiced bass and low sibilance
        val kissConcentration = (features.kissBandRatio -
            features.voicedLowRatio * 0.75f -
            features.fricativeHighRatio * 0.65f).coerceIn(0f, 1f)
        val bandScore = ((kissConcentration - 0.15f) / 0.55f).coerceIn(0f, 1f)

        // Organic lip-smacks sit at moderate flatness (0.05–0.28). Pure tones (< 0.015) and
        // flat noise/fricatives (> 0.45) both drop toward 0.
        val tonalityScore = when {
            features.spectralFlatness <= 0.05f ->
                ((features.spectralFlatness - MIN_SPECTRAL_FLATNESS) / (0.05f - MIN_SPECTRAL_FLATNESS)).coerceIn(0f, 1f)
            features.spectralFlatness <= 0.28f -> 1f
            else -> ((0.46f - features.spectralFlatness) / 0.18f).coerceIn(0f, 1f)
        }

        // Physical kiss transients peak around crest 2.1–3.8. Steady pure tones (< 1.65) and
        // needle-sharp pops/snaps (> 5.1) both drop to 0.
        val crestScore = when {
            features.crestFactor <= 2.10f ->
                ((features.crestFactor - MIN_CREST_FACTOR) / (2.10f - MIN_CREST_FACTOR)).coerceIn(0f, 1f)
            features.crestFactor <= 3.80f -> 1f
            else -> ((MAX_CREST_FACTOR - features.crestFactor) / (MAX_CREST_FACTOR - 3.80f)).coerceIn(0f, 1f)
        }

        return (0.25f * snrScore +
            0.35f * bandScore +
            0.22f * tonalityScore +
            0.18f * crestScore).coerceIn(0f, 1f)
    }

    private fun checkAndRecordPeriodicity(onsetMs: Long): Boolean {
        recentBurstOnsets.addLast(onsetMs)
        if (recentBurstOnsets.size > PERIODIC_HISTORY_SIZE) {
            recentBurstOnsets.removeFirst()
        }
        if (recentBurstOnsets.size < 4) return false

        val intervals = LongArray(recentBurstOnsets.size - 1)
        val list = recentBurstOnsets.toList()
        for (i in 0 until intervals.size) {
            intervals[i] = list[i + 1] - list[i]
        }
        val avg = intervals.average()
        if (avg <= 0.0 || avg > MAX_PERIODIC_INTERVAL_MS) return false

        // Reject robotic metronome/clock-like intervals within 6% of their mean
        return intervals.all { abs(it - avg) / avg <= PERIODIC_JITTER_TOLERANCE }
    }

    private fun updateNoiseFloor(rms: Float) {
        // Asymmetric estimator: drops smoothly when room quiets, resists spiking during loud speech
        noiseFloor = when {
            rms < noiseFloor -> 0.88f * noiseFloor + 0.12f * rms
            rms <= noiseFloor * 1.8f + 0.005f -> 0.97f * noiseFloor + 0.03f * rms
            else -> 0.996f * noiseFloor + 0.004f * (noiseFloor * 1.5f)
        }.coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
    }

    private fun updateNoiseFloorSlowly(rms: Float) {
        if (rms < noiseFloor * 1.5f) {
            noiseFloor = (0.97f * noiseFloor + 0.03f * rms).coerceIn(MIN_NOISE_FLOOR, MAX_NOISE_FLOOR)
        }
    }

    private fun resetBurstState() {
        burstStartMs = 0L
        lastActiveMs = 0L
        activeFrameCount = 0
        trailingGapFrames = 0
        confidenceSum = 0f
        maxConfidence = 0f
        peakFeatures = null
        burstFollowedByVoice = false
    }

    private fun pushRecentFrame(frame: FloatArray) {
        if (frameRing.size < contextCapacity) {
            frameRing.add(frame.copyOf())
            ringWriteIndex = (ringWriteIndex + 1) % contextCapacity
            ringCount = frameRing.size
            return
        }
        val slot = frameRing[ringWriteIndex]
        if (slot.size == frame.size) {
            frame.copyInto(slot)
        } else {
            frameRing[ringWriteIndex] = frame.copyOf()
        }
        ringWriteIndex = (ringWriteIndex + 1) % contextCapacity
        if (ringCount < contextCapacity) ringCount++
    }

    private fun snapshotRecentFrames(): List<FloatArray> {
        if (ringCount == 0) return emptyList()
        val result = ArrayList<FloatArray>(ringCount)
        val start = if (ringCount < contextCapacity) 0 else ringWriteIndex
        for (i in 0 until ringCount) {
            result.add(frameRing[(start + i) % contextCapacity])
        }
        return result
    }

    /**
     * Adjusts the Stage-2 classifier threshold using the user's sensitivity slider so
     * Strict/Balanced/Sensitive visibly tunes recall vs. false alarms in Personalized mode too.
     */
    internal fun effectiveClassifierThreshold(): Float {
        if (classifier == null) return classifierThreshold
        val isPersonalizedMl = classifier !== AcousticFallbackClassifier
        if (!isPersonalizedMl) return classifierThreshold
        val offset = lerp(0.17f, -0.19f, sensitivity)
        return (classifierThreshold + offset).coerceIn(0.28f, 0.85f)
    }

    private fun confidenceThreshold(): Float = lerp(0.84f, 0.60f, sensitivity)
    private fun snrThreshold(): Float = lerp(4.0f, 2.2f, sensitivity)
    private fun minRmsThreshold(): Float = lerp(0.042f, 0.010f, sensitivity)

    private fun lerp(start: Float, end: Float, t: Float): Float = start + (end - start) * t

    companion object {
        const val DEFAULT_MIN_DURATION_MS = 40L
        const val DEFAULT_MAX_DURATION_MS = 300L
        const val DEFAULT_MAX_GAP_MS = 60L
        const val DEFAULT_COOLDOWN_MS = 150L
        const val DEFAULT_MIN_CONSECUTIVE_FRAMES = 2
        const val DEFAULT_SENSITIVITY = 0.5f
        const val DEFAULT_CLASSIFIER_THRESHOLD = 0.55f

        private const val INITIAL_NOISE_FLOOR = 0.006f
        private const val MIN_NOISE_FLOOR = 0.002f
        private const val MAX_NOISE_FLOOR = 0.12f

        private const val MIN_CANDIDATE_HF_RATIO = 0.30f
        private const val MIN_CANDIDATE_ZCR = 0.06f
        private const val MIN_CANDIDATE_CONFIDENCE = 0.45f

        private const val MIN_KISS_BAND_RATIO = 0.36f
        private const val MAX_VOICED_LOW_RATIO = 0.36f
        private const val MAX_FRICATIVE_HIGH_RATIO = 0.40f
        private const val MAX_PERSONAL_FRICATIVE_HIGH_RATIO = 0.45f
        private const val MIN_SPECTRAL_FLATNESS = 0.015f
        private const val MAX_SPECTRAL_FLATNESS = 0.40f
        private const val MAX_PERSONAL_SPECTRAL_FLATNESS = 0.48f
        private const val MAX_PEAK_TONE_RATIO = 0.78f
        private const val MIN_CREST_FACTOR = 1.65f
        private const val MAX_CREST_FACTOR = 5.10f

        private const val VOICED_MIN_RMS = 0.012f
        private const val VOICED_LOW_RATIO_THRESHOLD = 0.42f
        private const val VOICED_CONTEXT_MS = 100L

        private const val PERIODIC_HISTORY_SIZE = 4
        private const val MAX_PERIODIC_INTERVAL_MS = 1200.0
        private const val PERIODIC_JITTER_TOLERANCE = 0.06
    }
}
