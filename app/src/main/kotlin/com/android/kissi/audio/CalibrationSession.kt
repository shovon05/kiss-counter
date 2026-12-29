package com.android.kissi.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.os.Process
import androidx.compose.runtime.Immutable
import com.android.kissi.core.AcousticFeatureExtractor
import com.android.kissi.core.HighPassFilter
import com.android.kissi.core.LogMelExtractor
import com.android.kissi.core.PersonalModelTrainer
import com.android.kissi.core.PersonalTrainingResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs

@Immutable
data class CalibrationRoundSpec(
    val index: Int, // 0..4 = kiss rounds, 5 = negative round
    val title: String,
    val instruction: String,
    val targetCount: Int,
    val isNegative: Boolean = false
)

enum class CalibrationStep {
    INTRO,
    CAPTURING_KISS_ROUND,
    REST_BETWEEN_ROUNDS,
    CAPTURING_NEGATIVES,
    TRAINING,
    RESULT,
    ERROR
}

@Immutable
data class CalibrationUiState(
    val step: CalibrationStep = CalibrationStep.INTRO,
    val roundIndex: Int = 0,
    val capturedInRound: Int = 0,
    val targetInRound: Int = 10,
    val negativeRemainingSeconds: Int = 15,
    val restRemainingSeconds: Int = 5,
    val audioLevel: Float = 0f,
    val waveformBars: List<Float> = emptyList(),
    val feedbackMessage: String? = null,
    val burstTrigger: Int = 0,
    val trainingResult: PersonalTrainingResult? = null,
    val errorMessage: String? = null
)

/**
 * Offline guided calibration session capturing 5 rounds of 10 kisses at varied distances
 * plus 1 "not kisses" round (15 s of talking, laughing, tapping, rustling), then training
 * a personal logistic model locally on the phone.
 *
 * Mirrors the live recording detector pipeline (unified preamp gain, 75 Hz rumble filter,
 * post-trigger full-decay patch extraction) so calibration aligns 1:1 with real recording.
 */
class CalibrationSession(private val context: Context) {

    val rounds: List<CalibrationRoundSpec> = listOf(
        CalibrationRoundSpec(0, "Close distance", "Hold the phone about 10 cm away and give 10 kisses.", 10),
        CalibrationRoundSpec(1, "Natural distance", "Hold the phone about 20 cm away and give 10 normal kisses.", 10),
        CalibrationRoundSpec(2, "Soft kisses", "From about 20 cm, give 10 softer, quieter kisses.", 10),
        CalibrationRoundSpec(3, "Arm's length", "Move back to about 35 cm and give 10 clear kisses.", 10),
        CalibrationRoundSpec(4, "Natural pace", "From about 20 cm, give 10 kisses as you naturally would.", 10),
        CalibrationRoundSpec(
            5,
            "Not kisses",
            "Talk, laugh, tap the table, and rustle clothing for 15 seconds.",
            15,
            isNegative = true
        )
    )

    private val sessionLock = Any()
    private val roundGeneration = AtomicInteger(0)
    private val extractor = LogMelExtractor()
    private val collectedKissRounds = Array(KISS_ROUND_COUNT) { mutableListOf<FloatArray>() }
    private val negativeFrames = mutableListOf<FloatArray>()
    private val waveformRing = ArrayDeque<Float>(CALIBRATION_WAVEFORM_BARS)

    private val _state = MutableStateFlow(CalibrationUiState())
    val state: StateFlow<CalibrationUiState> = _state.asStateFlow()

    @Volatile
    private var running = false
    private var captureThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var timerThread: Thread? = null

    // Keep 2.0 seconds (100 frames @ 20 ms) so manual taps AFTER hearing a kiss
    // still find and center on the actual kiss peak instead of post-kiss silence.
    private val recentFrames = ArrayDeque<FloatArray>(MANUAL_HISTORY_FRAMES)
    private var frameSequence = 0L
    private var lastCapturedPeakSeq = -100L
    private var pendingAutoCaptureCountdown = -1
    private var consecutiveTriggerFrames = 0
    private var adaptiveNoiseFloor = 0.002f
    private var lastCaptureMs = 0L

    fun startCalibration() {
        synchronized(sessionLock) {
            stopCaptureLocked()
            collectedKissRounds.forEach { it.clear() }
            negativeFrames.clear()
            startKissRoundLocked(0)
        }
    }

    fun startNextRound() {
        synchronized(sessionLock) {
            val step = _state.value.step
            if (step != CalibrationStep.REST_BETWEEN_ROUNDS &&
                step != CalibrationStep.INTRO
            ) {
                return
            }
            val current = _state.value.roundIndex
            if (current + 1 < KISS_ROUND_COUNT) {
                startKissRoundLocked(current + 1)
            } else {
                startNegativeRoundLocked()
            }
        }
    }

    fun redoCurrentRound() {
        synchronized(sessionLock) {
            val current = _state.value.roundIndex
            if (current < KISS_ROUND_COUNT) {
                startKissRoundLocked(current)
            } else {
                startNegativeRoundLocked()
            }
        }
    }

    /**
     * Manual fallback tap after hearing a soft/distant kiss.
     * Searches the last ~1.4 s of audio for the actual kiss transient peak,
     * skips pure silence, and deduplicates against a recent auto-capture.
     */
    fun markManualKiss() {
        val currentState = _state.value
        if (currentState.step != CalibrationStep.CAPTURING_KISS_ROUND) return
        val gen = roundGeneration.get()

        var patch: FloatArray? = null
        var feedback: String? = null
        synchronized(recentFrames) {
            if (recentFrames.isEmpty()) {
                feedback = "Listening — try a kiss first"
            } else {
                val list = recentFrames.toList()
                val searchStart = (list.size - MANUAL_SEARCH_FRAMES).coerceAtLeast(0)
                val peakRelIdx = findPeakFrameIndex(list, searchStart)
                val peakSeq = frameSequence - (list.size - 1 - peakRelIdx)
                val peakRms = AcousticFeatureExtractor.extract(list[peakRelIdx]).rms

                when {
                    peakRms < MANUAL_MIN_RMS -> {
                        feedback = "Too quiet — try a little closer"
                    }
                    abs(peakSeq - lastCapturedPeakSeq) <= DUPLICATE_PEAK_FRAMES -> {
                        feedback = "Already captured that kiss"
                    }
                    else -> {
                        lastCapturedPeakSeq = peakSeq
                        lastCaptureMs = System.currentTimeMillis()
                        pendingAutoCaptureCountdown = -1
                        patch = extractor.extractPeakCenteredPatch(list, searchStart)
                    }
                }
            }
        }

        if (patch != null) {
            recordKissPatch(patch!!, gen, manual = true)
        } else if (feedback != null) {
            _state.update { it.copy(feedbackMessage = feedback) }
        }
    }

    /** Gracefully stops mic capture when the app moves to the background. */
    fun pauseForBackground() {
        synchronized(sessionLock) {
            val step = _state.value.step
            if (step == CalibrationStep.CAPTURING_KISS_ROUND ||
                step == CalibrationStep.CAPTURING_NEGATIVES ||
                step == CalibrationStep.REST_BETWEEN_ROUNDS
            ) {
                stopCaptureLocked()
                _state.update {
                    it.copy(
                        step = CalibrationStep.ERROR,
                        audioLevel = 0f,
                        feedbackMessage = null,
                        errorMessage = "Calibration paused while you were away. Tap below to restart."
                    )
                }
            } else {
                stopCaptureLocked()
            }
        }
    }

    fun stopCapture() {
        synchronized(sessionLock) {
            stopCaptureLocked()
        }
    }

    private fun stopCaptureLocked() {
        roundGeneration.incrementAndGet()
        running = false
        pendingAutoCaptureCountdown = -1
        timerThread?.interrupt()
        timerThread = null
        val rec = audioRecord
        val thr = captureThread
        audioRecord = null
        captureThread = null
        try {
            rec?.stop()
        } catch (_: Throwable) {
        }
        if (thr != null && Thread.currentThread() !== thr) {
            try {
                thr.join(1_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        try {
            rec?.release()
        } catch (_: Throwable) {
        }
    }

    private fun startKissRoundLocked(index: Int) {
        stopCaptureLocked()
        val gen = roundGeneration.incrementAndGet()
        collectedKissRounds[index].clear()
        synchronized(recentFrames) {
            recentFrames.clear()
            frameSequence = 0L
            lastCapturedPeakSeq = -100L
        }
        synchronized(waveformRing) { waveformRing.clear() }
        pendingAutoCaptureCountdown = -1
        consecutiveTriggerFrames = 0
        adaptiveNoiseFloor = 0.002f
        lastCaptureMs = 0L
        _state.update {
            CalibrationUiState(
                step = CalibrationStep.CAPTURING_KISS_ROUND,
                roundIndex = index,
                capturedInRound = 0,
                targetInRound = KISSES_PER_ROUND,
                burstTrigger = it.burstTrigger
            )
        }
        beginAudioCaptureLocked(isNegative = false, generation = gen)
    }

    private fun startRestBeforeNextRound(completedRoundIndex: Int, generation: Int) {
        val nextGen: Int
        synchronized(sessionLock) {
            if (roundGeneration.get() != generation) return
            stopCaptureLocked()
            nextGen = roundGeneration.incrementAndGet()
            _state.update {
                it.copy(
                    step = CalibrationStep.REST_BETWEEN_ROUNDS,
                    roundIndex = completedRoundIndex,
                    restRemainingSeconds = REST_SECONDS,
                    audioLevel = 0f,
                    waveformBars = emptyList(),
                    feedbackMessage = "Round complete"
                )
            }
            timerThread = thread(start = true, isDaemon = true, name = "CalibrationRestTimer") {
                var left = REST_SECONDS
                while (left > 0 && !Thread.currentThread().isInterrupted) {
                    try {
                        Thread.sleep(1_000L)
                    } catch (_: InterruptedException) {
                        return@thread
                    }
                    if (roundGeneration.get() != nextGen) return@thread
                    left--
                    _state.update { it.copy(restRemainingSeconds = left) }
                }
                if (!Thread.currentThread().isInterrupted && roundGeneration.get() == nextGen) {
                    startNextRound()
                }
            }
        }
    }

    private fun startNegativeRoundLocked() {
        stopCaptureLocked()
        val gen = roundGeneration.incrementAndGet()
        synchronized(negativeFrames) { negativeFrames.clear() }
        synchronized(waveformRing) { waveformRing.clear() }
        _state.update {
            it.copy(
                step = CalibrationStep.CAPTURING_NEGATIVES,
                roundIndex = KISS_ROUND_COUNT,
                negativeRemainingSeconds = NEGATIVE_SECONDS,
                audioLevel = 0f,
                waveformBars = emptyList(),
                feedbackMessage = null
            )
        }
        beginAudioCaptureLocked(isNegative = true, generation = gen)
        timerThread = thread(start = true, isDaemon = true, name = "CalibrationNegTimer") {
            var left = NEGATIVE_SECONDS
            while (left > 0 && !Thread.currentThread().isInterrupted) {
                try {
                    Thread.sleep(1_000L)
                } catch (_: InterruptedException) {
                    return@thread
                }
                if (roundGeneration.get() != gen) return@thread
                left--
                _state.update { it.copy(negativeRemainingSeconds = left) }
            }
            if (!Thread.currentThread().isInterrupted && roundGeneration.get() == gen) {
                val trainGen: Int
                synchronized(sessionLock) {
                    if (roundGeneration.get() != gen) return@thread
                    stopCaptureLocked()
                    trainGen = roundGeneration.incrementAndGet()
                }
                runOfflineTraining(trainGen)
            }
        }
    }

    private fun recordKissPatch(patch: FloatArray, generation: Int, manual: Boolean) {
        if (roundGeneration.get() != generation) return
        val roundIdx = _state.value.roundIndex
        if (roundIdx !in 0 until KISS_ROUND_COUNT) return
        val list = collectedKissRounds[roundIdx]
        val count = synchronized(list) {
            if (roundGeneration.get() != generation || list.size >= KISSES_PER_ROUND) return
            list.add(patch)
            list.size
        }
        _state.update {
            it.copy(
                capturedInRound = count,
                feedbackMessage = if (manual) "Saved manually" else "Heard it",
                burstTrigger = it.burstTrigger + 1
            )
        }
        if (count >= KISSES_PER_ROUND) {
            startRestBeforeNextRound(roundIdx, generation)
        }
    }

    private fun runOfflineTraining(generation: Int) {
        _state.update {
            it.copy(
                step = CalibrationStep.TRAINING,
                audioLevel = 0f,
                waveformBars = emptyList(),
                feedbackMessage = null
            )
        }
        thread(start = true, isDaemon = true, name = "PersonalModelTrain") {
            val result = runCatching {
                val negPatches = PersonalModelTrainer.extractNegativePatches(
                    frames = synchronized(negativeFrames) { negativeFrames.toList() },
                    extractor = extractor
                )
                PersonalModelTrainer.trainAndEvaluate(
                    kissRounds = collectedKissRounds.map { synchronized(it) { it.toList() } },
                    negativePatches = negPatches,
                    holdoutRoundIndex = KISS_ROUND_COUNT - 1
                )
            }
            if (roundGeneration.get() != generation) return@thread
            result
                .onSuccess { trained ->
                    _state.update {
                        it.copy(
                            step = CalibrationStep.RESULT,
                            trainingResult = trained
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            step = CalibrationStep.ERROR,
                            errorMessage = err.message ?: "Training could not finish."
                        )
                    }
                }
        }
    }

    @SuppressLint("MissingPermission")
    private fun beginAudioCaptureLocked(isNegative: Boolean, generation: Int) {
        val sr = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            _state.update {
                it.copy(
                    step = CalibrationStep.ERROR,
                    errorMessage = "Could not open 48 kHz microphone on this device."
                )
            }
            return
        }

        val chunkSamples = sr * 20 / 1000
        val opened = try {
            AudioSourceSelector.openBestRecorder(
                context = context,
                sampleRateHz = sr,
                channelConfig = AudioFormat.CHANNEL_IN_MONO,
                audioFormat = AudioFormat.ENCODING_PCM_16BIT,
                bufferSizeBytes = maxOf(minBuf, chunkSamples * 2 * 6)
            )
        } catch (t: Throwable) {
            _state.update {
                it.copy(
                    step = CalibrationStep.ERROR,
                    errorMessage = t.message ?: "Microphone is unavailable."
                )
            }
            return
        }

        val rec = opened.recorder
        val gain = AudioSourceSelector.detectorGainForSource(opened.sourceName)
        val highPass = HighPassFilter()

        try {
            rec.startRecording()
        } catch (t: Throwable) {
            rec.release()
            _state.update {
                it.copy(
                    step = CalibrationStep.ERROR,
                    errorMessage = t.message ?: "Could not start recording."
                )
            }
            return
        }

        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            rec.release()
            _state.update {
                it.copy(
                    step = CalibrationStep.ERROR,
                    errorMessage = "Microphone is unavailable (possibly in use by another app)."
                )
            }
            return
        }

        audioRecord = rec
        running = true

        val resampler = Resampler48To16 { frame16 ->
            if (!running || roundGeneration.get() != generation) return@Resampler48To16
            if (gain != 1f) {
                for (i in frame16.indices) {
                    frame16[i] = (frame16[i] * gain).coerceIn(-1f, 1f)
                }
            }
            highPass.processInPlace(frame16)

            if (isNegative) {
                synchronized(negativeFrames) {
                    negativeFrames.add(frame16)
                }
            } else {
                val now = System.currentTimeMillis()
                var patchReady: FloatArray? = null
                synchronized(recentFrames) {
                    if (recentFrames.size >= MANUAL_HISTORY_FRAMES) {
                        recentFrames.removeFirst()
                    }
                    recentFrames.addLast(frame16)
                    frameSequence++

                    val f = AcousticFeatureExtractor.extract(frame16)
                    // Track quiet room floor so arm's-length (35 cm) kisses still cross trigger
                    if (f.rms < adaptiveNoiseFloor * 2.2f + 0.002f) {
                        adaptiveNoiseFloor = (adaptiveNoiseFloor * 0.94f + f.rms * 0.06f)
                            .coerceIn(0.0008f, 0.04f)
                    }

                    // If an auto-trigger fired, wait POST_TRIGGER_WAIT_FRAMES (~100 ms) so the
                    // kiss peak + trailing decay are captured identically to live KissDetector.
                    if (pendingAutoCaptureCountdown > 0) {
                        pendingAutoCaptureCountdown--
                        if (pendingAutoCaptureCountdown == 0 && recentFrames.size >= extractor.numFrames) {
                            val list = recentFrames.toList()
                            val searchStart = (list.size - extractor.numFrames - POST_TRIGGER_WAIT_FRAMES - 4)
                                .coerceAtLeast(0)
                            val peakRelIdx = findPeakFrameIndex(list, searchStart)
                            lastCapturedPeakSeq = frameSequence - (list.size - 1 - peakRelIdx)
                            lastCaptureMs = now
                            patchReady = extractor.extractPeakCenteredPatch(list, searchStart)
                            pendingAutoCaptureCountdown = -1
                        }
                    } else {
                        val triggerRms = maxOf(0.0045f, adaptiveNoiseFloor * 3.0f)
                        val isKissLikeFrame = f.rms >= triggerRms &&
                            f.kissBandRatio >= 0.20f &&
                            f.voicedLowRatio <= 0.55f &&
                            f.fricativeHighRatio <= 0.45f &&
                            f.spectralFlatness in 0.015f..0.48f &&
                            f.peakToneRatio <= 0.78f &&
                            f.crestFactor in 1.65f..5.10f
                        if (isKissLikeFrame) {
                            consecutiveTriggerFrames++
                        } else {
                            consecutiveTriggerFrames = 0
                        }
                        if (recentFrames.size >= extractor.numFrames &&
                            now - lastCaptureMs >= MIN_KISS_SPACING_MS &&
                            consecutiveTriggerFrames >= MIN_AUTO_TRIGGER_FRAMES
                        ) {
                            pendingAutoCaptureCountdown = POST_TRIGGER_WAIT_FRAMES
                            consecutiveTriggerFrames = 0
                        }
                    }
                }
                patchReady?.let { recordKissPatch(it, generation, manual = false) }
            }
        }

        captureThread = thread(start = true, isDaemon = true, name = "CalibrationCapture") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buf = ShortArray(chunkSamples)
            var lastUiMs = 0L
            var smoothedLevel = 0f
            while (running && roundGeneration.get() == generation) {
                val read = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        rec.read(buf, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                    } else {
                        rec.read(buf, 0, chunkSamples)
                    }
                } catch (_: Throwable) {
                    break
                }
                if (read <= 0) continue
                resampler.process(buf, read)

                val level = WaveformMath.computeBarLevel(buf, read)
                smoothedLevel = smoothedLevel * 0.25f + level * 0.75f
                val now = System.currentTimeMillis()
                if (now - lastUiMs >= 60L) {
                    lastUiMs = now
                    val barsSnapshot = synchronized(waveformRing) {
                        if (waveformRing.size >= CALIBRATION_WAVEFORM_BARS) {
                            waveformRing.removeFirst()
                        }
                        waveformRing.addLast(smoothedLevel)
                        waveformRing.toList()
                    }
                    _state.update {
                        it.copy(audioLevel = smoothedLevel, waveformBars = barsSnapshot)
                    }
                }
            }
        }
    }

    private fun findPeakFrameIndex(frames: List<FloatArray>, searchStartIndex: Int): Int {
        val safeStart = searchStartIndex.coerceIn(0, frames.lastIndex)
        var peakIdx = safeStart
        var bestScore = -1f
        for (i in safeStart until frames.size) {
            val f = frames[i]
            var score = 0f
            var prev = if (f.isNotEmpty()) f[0] else 0f
            for (j in f.indices) {
                val s = f[j]
                val d = s - prev
                score += 0.35f * (s * s) + 0.65f * (d * d)
                prev = s
            }
            if (score > bestScore) {
                bestScore = score
                peakIdx = i
            }
        }
        return peakIdx
    }

    companion object {
        const val KISS_ROUND_COUNT = 5
        const val KISSES_PER_ROUND = 10
        private const val REST_SECONDS = 5
        private const val NEGATIVE_SECONDS = 15
        private const val MIN_KISS_SPACING_MS = 280L
        private const val POST_TRIGGER_WAIT_FRAMES = 5 // 100 ms @ 20 ms/frame for full peak + decay
        private const val MIN_AUTO_TRIGGER_FRAMES = 2  // Rejects single-frame sudden spikes during calibration
        private const val MANUAL_HISTORY_FRAMES = 100  // 2.0 s @ 20 ms
        private const val MANUAL_SEARCH_FRAMES = 70    // 1.4 s lookback for human tap delay
        private const val MANUAL_MIN_RMS = 0.0025f
        private const val DUPLICATE_PEAK_FRAMES = 12L  // 240 ms dedup window
        private const val CALIBRATION_WAVEFORM_BARS = 36
    }
}
