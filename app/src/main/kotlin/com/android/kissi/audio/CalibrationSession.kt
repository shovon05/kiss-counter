package com.android.kissi.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import androidx.compose.runtime.Immutable
import com.android.kissi.core.AcousticFeatureExtractor
import com.android.kissi.core.LogMelExtractor
import com.android.kissi.core.PersonalModelTrainer
import com.android.kissi.core.PersonalTrainingResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.thread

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
    val burstTrigger: Int = 0,
    val trainingResult: PersonalTrainingResult? = null,
    val errorMessage: String? = null
)

/**
 * Offline guided calibration session capturing 5 rounds of 10 kisses at varied distances
 * plus 1 "not kisses" round (15 s of talking, laughing, tapping, rustling), then training
 * a personal logistic model locally on the phone.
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

    private val extractor = LogMelExtractor()
    private val collectedKissRounds = Array(KISS_ROUND_COUNT) { mutableListOf<FloatArray>() }
    private val negativeFrames = mutableListOf<FloatArray>()

    private val _state = MutableStateFlow(CalibrationUiState())
    val state: StateFlow<CalibrationUiState> = _state.asStateFlow()

    @Volatile
    private var running = false
    private var captureThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var timerThread: Thread? = null

    private val recentFrames = ArrayDeque<FloatArray>(extractor.numFrames)
    private var lastCaptureMs = 0L

    fun startCalibration() {
        stopCapture()
        collectedKissRounds.forEach { it.clear() }
        negativeFrames.clear()
        startKissRound(0)
    }

    fun startNextRound() {
        val current = _state.value.roundIndex
        if (current + 1 < KISS_ROUND_COUNT) {
            startKissRound(current + 1)
        } else {
            startNegativeRound()
        }
    }

    fun redoCurrentRound() {
        val current = _state.value.roundIndex
        if (current < KISS_ROUND_COUNT) {
            startKissRound(current)
        } else {
            startNegativeRound()
        }
    }

    /** Manual fallback tap in case a very soft kiss did not cross the burst trigger. */
    fun markManualKiss() {
        if (_state.value.step != CalibrationStep.CAPTURING_KISS_ROUND) return
        val patch = synchronized(recentFrames) {
            if (recentFrames.isEmpty()) return
            extractor.extractPatch(recentFrames.toList())
        }
        recordKissPatch(patch)
    }

    fun stopCapture() {
        running = false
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

    private fun startKissRound(index: Int) {
        stopCapture()
        collectedKissRounds[index].clear()
        synchronized(recentFrames) { recentFrames.clear() }
        lastCaptureMs = 0L
        _state.value = CalibrationUiState(
            step = CalibrationStep.CAPTURING_KISS_ROUND,
            roundIndex = index,
            capturedInRound = 0,
            targetInRound = KISSES_PER_ROUND,
            burstTrigger = _state.value.burstTrigger
        )
        beginAudioCapture(isNegative = false)
    }

    private fun startRestBeforeNextRound(completedRoundIndex: Int) {
        stopCapture()
        _state.value = _state.value.copy(
            step = CalibrationStep.REST_BETWEEN_ROUNDS,
            roundIndex = completedRoundIndex,
            restRemainingSeconds = REST_SECONDS,
            audioLevel = 0f
        )
        timerThread = thread(start = true, isDaemon = true, name = "CalibrationRestTimer") {
            var left = REST_SECONDS
            while (left > 0 && !Thread.currentThread().isInterrupted) {
                try {
                    Thread.sleep(1_000L)
                } catch (_: InterruptedException) {
                    return@thread
                }
                left--
                _state.value = _state.value.copy(restRemainingSeconds = left)
            }
            if (!Thread.currentThread().isInterrupted) {
                startNextRound()
            }
        }
    }

    private fun startNegativeRound() {
        stopCapture()
        negativeFrames.clear()
        _state.value = _state.value.copy(
            step = CalibrationStep.CAPTURING_NEGATIVES,
            roundIndex = KISS_ROUND_COUNT,
            negativeRemainingSeconds = NEGATIVE_SECONDS,
            audioLevel = 0f
        )
        beginAudioCapture(isNegative = true)
        timerThread = thread(start = true, isDaemon = true, name = "CalibrationNegTimer") {
            var left = NEGATIVE_SECONDS
            while (left > 0 && !Thread.currentThread().isInterrupted) {
                try {
                    Thread.sleep(1_000L)
                } catch (_: InterruptedException) {
                    return@thread
                }
                left--
                _state.value = _state.value.copy(negativeRemainingSeconds = left)
            }
            if (!Thread.currentThread().isInterrupted) {
                stopCapture()
                runOfflineTraining()
            }
        }
    }

    private fun recordKissPatch(patch: FloatArray) {
        val roundIdx = _state.value.roundIndex
        if (roundIdx !in 0 until KISS_ROUND_COUNT) return
        val list = collectedKissRounds[roundIdx]
        val count = synchronized(list) {
            if (list.size >= KISSES_PER_ROUND) return
            list.add(patch)
            list.size
        }
        _state.value = _state.value.copy(
            capturedInRound = count,
            burstTrigger = _state.value.burstTrigger + 1
        )
        if (count >= KISSES_PER_ROUND) {
            startRestBeforeNextRound(roundIdx)
        }
    }

    private fun runOfflineTraining() {
        _state.value = _state.value.copy(
            step = CalibrationStep.TRAINING,
            audioLevel = 0f
        )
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
            result
                .onSuccess { trained ->
                    _state.value = _state.value.copy(
                        step = CalibrationStep.RESULT,
                        trainingResult = trained
                    )
                }
                .onFailure { err ->
                    _state.value = _state.value.copy(
                        step = CalibrationStep.ERROR,
                        errorMessage = err.message ?: "Training could not finish."
                    )
                }
        }
    }

    @SuppressLint("MissingPermission")
    private fun beginAudioCapture(isNegative: Boolean) {
        val sr = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sr,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            _state.value = _state.value.copy(
                step = CalibrationStep.ERROR,
                errorMessage = "Could not open 48 kHz microphone on this device."
            )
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
            _state.value = _state.value.copy(
                step = CalibrationStep.ERROR,
                errorMessage = t.message ?: "Microphone is unavailable."
            )
            return
        }

        val rec = opened.recorder
        val sourceName = opened.sourceName
        val gain = when (sourceName) {
            "UNPROCESSED" -> 1.85f
            "VOICE_RECOGNITION" -> 1.25f
            else -> 1.0f
        }

        try {
            rec.startRecording()
        } catch (t: Throwable) {
            rec.release()
            _state.value = _state.value.copy(
                step = CalibrationStep.ERROR,
                errorMessage = t.message ?: "Could not start recording."
            )
            return
        }

        audioRecord = rec
        running = true

        val resampler = Resampler48To16 { frame16 ->
            if (gain != 1f) {
                for (i in frame16.indices) {
                    frame16[i] = (frame16[i] * gain).coerceIn(-1f, 1f)
                }
            }
            if (isNegative) {
                synchronized(negativeFrames) {
                    negativeFrames.add(frame16)
                }
            } else {
                val now = System.currentTimeMillis()
                synchronized(recentFrames) {
                    if (recentFrames.size >= extractor.numFrames) {
                        recentFrames.removeFirst()
                    }
                    recentFrames.addLast(frame16)
                }
                val f = AcousticFeatureExtractor.extract(frame16)
                if (now - lastCaptureMs >= MIN_KISS_SPACING_MS &&
                    f.rms >= CAPTURE_RMS_THRESHOLD &&
                    f.kissBandRatio >= 0.25f
                ) {
                    lastCaptureMs = now
                    val patch = synchronized(recentFrames) {
                        extractor.extractPatch(recentFrames.toList())
                    }
                    recordKissPatch(patch)
                }
            }
        }

        captureThread = thread(start = true, isDaemon = true, name = "CalibrationCapture") {
            val buf = ShortArray(chunkSamples)
            var lastUiMs = 0L
            while (running) {
                val read = try {
                    rec.read(buf, 0, chunkSamples)
                } catch (_: Throwable) {
                    break
                }
                if (read <= 0) continue
                resampler.process(buf, read)

                val now = System.currentTimeMillis()
                if (now - lastUiMs >= 65L) {
                    lastUiMs = now
                    val level = WaveformMath.computeBarLevel(buf, read)
                    _state.value = _state.value.copy(audioLevel = level)
                }
            }
        }
    }

    companion object {
        const val KISS_ROUND_COUNT = 5
        const val KISSES_PER_ROUND = 10
        private const val REST_SECONDS = 5
        private const val NEGATIVE_SECONDS = 15
        private const val MIN_KISS_SPACING_MS = 280L
        private const val CAPTURE_RMS_THRESHOLD = 0.015f
    }
}
