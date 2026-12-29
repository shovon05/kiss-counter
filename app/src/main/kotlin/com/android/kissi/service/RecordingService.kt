package com.android.kissi.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.android.kissi.GiftPreferences
import com.android.kissi.MainActivity
import com.android.kissi.R
import com.android.kissi.audio.AudioInterruptMonitor
import com.android.kissi.audio.AudioSourceSelector
import com.android.kissi.audio.CallbackAudioInputSource
import com.android.kissi.audio.KissMarker
import com.android.kissi.audio.LiveRecordingState
import com.android.kissi.audio.MicrophoneProbe
import com.android.kissi.audio.PersonalModelStore
import com.android.kissi.audio.RecordingMetadata
import com.android.kissi.audio.RecordingMode
import com.android.kissi.audio.RecordingStatus
import com.android.kissi.audio.RecordingStore
import com.android.kissi.audio.Resampler48To16
import com.android.kissi.audio.WaveformMath
import com.android.kissi.audio.WavRecorderWriter
import com.android.kissi.core.AcousticFallbackClassifier
import com.android.kissi.core.HighPassFilter
import com.android.kissi.core.KissDetector
import com.android.kissi.core.KissEvent
import com.android.kissi.core.SimpleKissEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Foreground microphone recording service.
 *
 * Captures a single 48 kHz mono (or verified stereo when opted in and supported) PCM-16
 * stream (preferring `UNPROCESSED`, then `VOICE_RECOGNITION`, then `MIC`) and fans it out to:
 * 1. Dedicated crash-safe WAV writer (zero dropped frames)
 * 2. Live scrolling waveform meter
 * 3. In `VOICE_AND_KISS` mode, an anti-aliased 16 kHz resampled & rumble-filtered copy
 *    for [SimpleKissEngine] (the original WAV file is never modified)
 */
class RecordingService : Service() {

    private val lock = Any()

    private lateinit var prefs: GiftPreferences
    private lateinit var store: RecordingStore
    private lateinit var interruptMonitor: AudioInterruptMonitor

    private var wakeLock: PowerManager.WakeLock? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private var wavWriter: WavRecorderWriter? = null
    private var callbackAudioSource: CallbackAudioInputSource? = null
    private var kissEngine: SimpleKissEngine? = null
    private var resampler: Resampler48To16? = null
    private val detectorHighPass = HighPassFilter()

    private var activeId: String? = null
    private var activeTitle: String = ""
    private var activeCreatedAtMs: Long = 0L
    private var activeMode: RecordingMode = RecordingMode.VOICE_AND_KISS

    @Volatile
    private var activeSourceName: String = "MIC"

    @Volatile
    private var activeChannels: Int = RecordingMetadata.DEFAULT_CHANNELS

    private val collectedMarkers = mutableListOf<KissMarker>()
    private val waveformRing = ArrayDeque<Float>(WAVEFORM_BAR_COUNT)

    @Volatile
    private var capturing = false

    @Volatile
    private var paused = false

    @Volatile
    private var currentStatus = RecordingStatus.IDLE

    @Volatile
    private var lastNotificationUpdateMs = 0L

    override fun onCreate() {
        super.onCreate()
        prefs = GiftPreferences(this)
        store = RecordingStore.get(this)
        ensureNotificationChannel()

        interruptMonitor = AudioInterruptMonitor(
            context = this,
            onFocusLost = { reason ->
                if (currentStatus == RecordingStatus.RECORDING) {
                    pauseRecording(reason)
                }
            },
            onDeviceChanged = { notice ->
                if (currentStatus == RecordingStatus.RECORDING || currentStatus == RecordingStatus.PAUSED) {
                    _state.update { it.copy(noticeMessage = notice) }
                }
            },
            onMicSilencedChanged = { silenced ->
                if (currentStatus == RecordingStatus.RECORDING) {
                    _state.update {
                        it.copy(
                            noticeMessage = if (silenced) {
                                "Another app is using the microphone"
                            } else {
                                null
                            }
                        )
                    }
                }
            }
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val modeName = intent.getStringExtra(EXTRA_MODE)
                val mode = modeName?.let {
                    runCatching { RecordingMode.valueOf(it) }.getOrNull()
                } ?: RecordingMode.VOICE_AND_KISS
                startNewRecording(mode)
            }

            ACTION_PAUSE -> pauseRecording(null)
            ACTION_RESUME -> resumeRecording()
            ACTION_STOP -> stopAndSaveRecording(null)
        }
        return START_NOT_STICKY
    }

    private fun startNewRecording(mode: RecordingMode) {
        synchronized(lock) {
            if (currentStatus == RecordingStatus.RECORDING || currentStatus == RecordingStatus.PAUSED) {
                return
            }

            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                _state.value = LiveRecordingState(
                    status = RecordingStatus.ERROR,
                    mode = mode,
                    errorMessage = "Microphone permission is required to record."
                )
                stopSelf()
                return
            }

            val freeBytes = AudioInterruptMonitor.availableBytes(store.recordingsDir)
            if (freeBytes < AudioInterruptMonitor.MIN_START_FREE_BYTES) {
                _state.value = LiveRecordingState(
                    status = RecordingStatus.ERROR,
                    mode = mode,
                    errorMessage = "Not enough free storage to start recording (need at least 25 MB)."
                )
                stopSelf()
                return
            }

            activeId = UUID.randomUUID().toString()
            activeCreatedAtMs = System.currentTimeMillis()
            activeMode = mode
            activeTitle = store.nextDefaultTitle(mode, activeCreatedAtMs)
            activeChannels = resolveDesiredChannels()
            collectedMarkers.clear()
            synchronized(waveformRing) { waveformRing.clear() }
            paused = false
            currentStatus = RecordingStatus.RECORDING
            store.activeRecordingId = activeId

            startForegroundCompat(buildNotification(paused = false, kissCount = 0))
            acquireWakeLock()

            if (mode == RecordingMode.VOICE_AND_KISS) {
                setupKissEngine()
            } else {
                tearDownKissEngine()
            }

            // Open the microphone before creating WavRecorderWriter so actual channel count matches.
            val opened = openRecorderAndStartCapture()
            if (!opened) {
                store.activeRecordingId = null
                activeId = null
                tearDownKissEngine()
                releaseWakeLock()
                currentStatus = RecordingStatus.ERROR
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }

            val writer = WavRecorderWriter(
                tempFile = store.getTempFileForId(requireNotNull(activeId)),
                finalFile = store.getFinalFileForId(requireNotNull(activeId)),
                sampleRateHz = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
                channels = activeChannels,
                onError = { err ->
                    stopAndSaveRecording("Recording stopped — storage error: ${err.message ?: "write failed"}")
                }
            )
            writer.start()
            wavWriter = writer

            val rec = audioRecord
            if (rec != null) {
                launchCaptureThread(rec, activeChannels)
            }

            _state.value = LiveRecordingState(
                status = RecordingStatus.RECORDING,
                mode = mode,
                activeRecordingId = activeId,
                elapsedMs = 0L,
                audioLevel = 0f,
                waveformBars = emptyList(),
                kissMarkers = emptyList(),
                lastMatchPercent = null,
                burstTrigger = 0,
                audioSourceName = activeSourceName,
                sampleRateHz = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
                channels = activeChannels,
                noticeMessage = null,
                errorMessage = null
            )
        }
    }

    private fun resolveDesiredChannels(): Int {
        if (!prefs.preferStereoMic) return RecordingMetadata.DEFAULT_CHANNELS
        return if (MicrophoneProbe.probe(this).supportsStereoCapture) 2 else 1
    }

    private fun pauseRecording(notice: String?) {
        synchronized(lock) {
            if (currentStatus != RecordingStatus.RECORDING) return
            paused = true
            currentStatus = RecordingStatus.PAUSED
            stopCaptureLoop()
            kissEngine?.stop()
            wavWriter?.flushAndSyncHeader()
            interruptMonitor.stop()

            val elapsed = wavWriter?.elapsedMs() ?: _state.value.elapsedMs
            _state.update {
                it.copy(
                    status = RecordingStatus.PAUSED,
                    elapsedMs = elapsed,
                    audioLevel = 0f,
                    noticeMessage = notice
                )
            }
            updateNotification(paused = true, kissCount = collectedMarkers.size, force = true)
        }
    }

    private fun resumeRecording() {
        synchronized(lock) {
            if (currentStatus != RecordingStatus.PAUSED) return
            val freeBytes = AudioInterruptMonitor.availableBytes(store.recordingsDir)
            if (freeBytes < AudioInterruptMonitor.MIN_START_FREE_BYTES) {
                stopAndSaveRecording("Recording saved — storage is low")
                return
            }

            resampler?.reset()
            detectorHighPass.reset()
            if (activeMode == RecordingMode.VOICE_AND_KISS) {
                kissEngine?.let { engine ->
                    if (!engine.isRunning()) {
                        engine.setSensitivity(prefs.sensitivity)
                        engine.start()
                    }
                }
            }

            paused = false
            currentStatus = RecordingStatus.RECORDING
            val opened = openRecorderAndStartCapture(lockedChannels = activeChannels)
            val rec = audioRecord
            if (!opened || rec == null) {
                paused = true
                currentStatus = RecordingStatus.PAUSED
                kissEngine?.stop()
                _state.update {
                    it.copy(
                        status = RecordingStatus.PAUSED,
                        noticeMessage = "Could not reopen microphone — tap Resume to try again"
                    )
                }
                updateNotification(paused = true, kissCount = collectedMarkers.size, force = true)
                return
            }

            launchCaptureThread(rec, activeChannels)

            _state.update {
                it.copy(
                    status = RecordingStatus.RECORDING,
                    audioSourceName = activeSourceName,
                    channels = activeChannels,
                    noticeMessage = null
                )
            }
            updateNotification(paused = false, kissCount = collectedMarkers.size, force = true)
        }
    }

    private fun stopAndSaveRecording(notice: String?) {
        val idToSave: String?
        val writerToFinish: WavRecorderWriter?
        val markersSnapshot: List<KissMarker>
        val modeSnapshot: RecordingMode
        val titleSnapshot: String
        val createdSnapshot: Long
        val sourceSnapshot: String
        val channelsSnapshot: Int

        synchronized(lock) {
            if (currentStatus == RecordingStatus.IDLE) return
            currentStatus = RecordingStatus.IDLE
            paused = false
            stopCaptureLoop()
            interruptMonitor.stop()
            tearDownKissEngine()

            idToSave = activeId
            writerToFinish = wavWriter
            markersSnapshot = collectedMarkers.toList()
            modeSnapshot = activeMode
            titleSnapshot = activeTitle
            createdSnapshot = activeCreatedAtMs
            sourceSnapshot = activeSourceName
            channelsSnapshot = activeChannels

            activeId = null
            wavWriter = null
            collectedMarkers.clear()
        }

        val finalized = writerToFinish?.finish()
        store.activeRecordingId = null

        var finishedId: String? = null
        if (idToSave != null && finalized != null) {
            store.upsert(
                RecordingMetadata(
                    id = idToSave,
                    title = titleSnapshot,
                    fileName = finalized.file.name,
                    createdAtMs = createdSnapshot,
                    durationMs = finalized.durationMs,
                    sampleRateHz = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
                    channels = channelsSnapshot,
                    mode = modeSnapshot,
                    kissMarkers = markersSnapshot,
                    audioSourceName = sourceSnapshot,
                    sizeBytes = finalized.sizeBytes
                )
            )
            finishedId = idToSave
            if (prefs.noiseReductionEnabled) {
                val targetId = idToSave
                thread(start = true, isDaemon = true, name = "KissAutoDenoise") {
                    runCatching { store.generateDenoisedCopy(targetId) }
                }
            }
        }

        _state.value = LiveRecordingState(
            status = RecordingStatus.IDLE,
            mode = modeSnapshot,
            audioSourceName = sourceSnapshot,
            channels = channelsSnapshot,
            noticeMessage = notice,
            lastFinishedRecordingId = finishedId
        )

        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun setupKissEngine() {
        tearDownKissEngine()
        detectorHighPass.reset()
        val source = CallbackAudioInputSource()
        val personalRecord = if (prefs.usePersonalizedModel) {
            PersonalModelStore.get(this).currentRecord()
        } else {
            null
        }
        val activeClassifier = personalRecord?.classifier ?: AcousticFallbackClassifier
        val activeThreshold = personalRecord?.threshold ?: KissDetector.DEFAULT_CLASSIFIER_THRESHOLD
        val detector = KissDetector(
            classifier = activeClassifier,
            classifierThreshold = activeThreshold
        )
        val engine = SimpleKissEngine(source, detector = detector).apply {
            setInitialCount(prefs.totalKisses)
            setSensitivity(prefs.sensitivity)
            setOnKissDetectedListener { event -> onKissDetected(event) }
            setOnErrorListener { err ->
                _state.update { it.copy(noticeMessage = "Detector notice: ${err.message}") }
            }
        }
        callbackAudioSource = source
        kissEngine = engine
        activeKissEngine = engine
        resampler = Resampler48To16 { frame16k ->
            val gain = AudioSourceSelector.detectorGainForSource(activeSourceName)
            if (gain != 1f) {
                for (i in frame16k.indices) {
                    frame16k[i] = (frame16k[i] * gain).coerceIn(-1f, 1f)
                }
            }
            detectorHighPass.processInPlace(frame16k)
            source.pushFrame(frame16k)
        }
        engine.start()
    }

    private fun tearDownKissEngine() {
        kissEngine?.let {
            if (activeKissEngine === it) activeKissEngine = null
            try {
                it.stop()
            } catch (_: Throwable) {
            }
        }
        kissEngine = null
        callbackAudioSource = null
        resampler = null
    }

    private fun onKissDetected(event: KissEvent) {
        if (currentStatus != RecordingStatus.RECORDING) return
        val rawMarkerTimeMs = wavWriter?.elapsedMs() ?: _state.value.elapsedMs
        // Detector confirms after trailing silence gap, so shift back slightly to land on the kiss
        val markerTimeMs = (rawMarkerTimeMs - KISS_MARKER_PREROLL_MS).coerceAtLeast(0L)
        val marker = KissMarker(
            timestampMs = markerTimeMs,
            confidence = event.confidence.coerceIn(0f, 1f)
        )
        val markersCopy: List<KissMarker>
        synchronized(lock) {
            if (currentStatus != RecordingStatus.RECORDING) return
            collectedMarkers.add(marker)
            markersCopy = collectedMarkers.toList()
        }

        prefs.recordKiss(event.count)
        val matchPercent = (event.confidence * 100f).roundToInt().coerceIn(0, 100)
        _state.update {
            it.copy(
                kissMarkers = markersCopy,
                lastMatchPercent = matchPercent,
                burstTrigger = it.burstTrigger + 1
            )
        }
        updateNotification(paused = false, kissCount = markersCopy.size, force = false)

        if (prefs.hapticsEnabled) {
            triggerKissHeartbeatHaptic()
        }
    }

    /**
     * Opens the best available recorder. When [lockedChannels] is `null`, attempts stereo if
     * requested and gracefully falls back to mono when unsupported.
     */
    private fun openRecorderAndStartCapture(lockedChannels: Int? = null): Boolean {
        val sampleRate = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ
        val candidates = if (lockedChannels != null) {
            listOf(lockedChannels)
        } else if (activeChannels == 2) {
            listOf(2, 1)
        } else {
            listOf(1)
        }

        var lastError: String? = null
        for (ch in candidates) {
            val channelConfig = if (ch == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                lastError = "Device does not support 48 kHz ${if (ch == 2) "stereo" else "mono"} PCM-16 recording."
                continue
            }

            val chunkSamples = (sampleRate * CHUNK_DURATION_MS / 1000) * ch
            val chunkBytes = chunkSamples * 2
            val hardwareBufBytes = maxOf(minBuf, chunkBytes * 8)

            val opened = try {
                AudioSourceSelector.openBestRecorder(
                    context = this,
                    sampleRateHz = sampleRate,
                    channelConfig = channelConfig,
                    audioFormat = AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes = hardwareBufBytes
                )
            } catch (t: Throwable) {
                lastError = t.message ?: "Unable to open microphone."
                continue
            }

            val recorder = opened.recorder
            try {
                recorder.startRecording()
            } catch (t: Throwable) {
                recorder.release()
                lastError = t.message ?: "Microphone failed to start."
                continue
            }

            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release()
                lastError = "Microphone is unavailable (possibly in use by another app)."
                continue
            }

            audioRecord = recorder
            activeSourceName = opened.sourceName
            activeChannels = ch
            interruptMonitor.start(recorder)
            return true
        }

        _state.update {
            LiveRecordingState(
                status = RecordingStatus.ERROR,
                mode = activeMode,
                errorMessage = lastError ?: "Unable to open microphone."
            )
        }
        return false
    }

    private fun launchCaptureThread(recorder: AudioRecord, channels: Int) {
        val sampleRate = RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ
        val chunkSamples = (sampleRate * CHUNK_DURATION_MS / 1000) * channels
        capturing = true
        captureThread = thread(start = true, isDaemon = false, name = "KissCapture48k") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            readLoop(recorder, chunkSamples, channels)
        }
    }

    private fun stopCaptureLoop() {
        val threadToJoin: Thread?
        val recorderToRelease: AudioRecord?
        capturing = false
        recorderToRelease = audioRecord
        threadToJoin = captureThread
        audioRecord = null
        captureThread = null

        try {
            recorderToRelease?.stop()
        } catch (_: Throwable) {
        }

        if (threadToJoin != null && Thread.currentThread() !== threadToJoin) {
            try {
                threadToJoin.join(CAPTURE_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        try {
            recorderToRelease?.release()
        } catch (_: Throwable) {
        }
    }

    private fun readLoop(recorder: AudioRecord, chunkSamples: Int, channels: Int) {
        val buffer = ShortArray(chunkSamples)
        var lastUiEmitMs = 0L
        var lastStorageCheckMs = System.currentTimeMillis()
        var smoothedLevel = 0f
        var stereoVerified = channels != 2
        var stereoDistinctChecks = 0

        while (capturing) {
            val read = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    recorder.read(buffer, 0, chunkSamples, AudioRecord.READ_BLOCKING)
                } else {
                    recorder.read(buffer, 0, chunkSamples)
                }
            } catch (_: Throwable) {
                if (capturing) {
                    pauseRecording("Paused — microphone read interrupted")
                }
                break
            }

            if (read < 0) {
                if (capturing) {
                    pauseRecording("Paused — microphone became unavailable")
                }
                break
            }
            if (read == 0) continue

            // 1. Primary path: lossless WAV writer (never drops frames)
            wavWriter?.enqueue(buffer, read)

            // 2. Resampled 16 kHz fan-out for kiss detection
            if (activeMode == RecordingMode.VOICE_AND_KISS) {
                if (channels == 2) {
                    resampler?.processStereoInterleaved(buffer, read)
                } else {
                    resampler?.process(buffer, read)
                }
            }

            // 3. Live scrolling waveform meter (responsive dB-scaled bars, ~18 Hz)
            val bar = WaveformMath.computeBarLevel(buffer, read)
            smoothedLevel = smoothedLevel * 0.25f + bar * 0.75f

            // Verify real stereo separation on the first few audible chunks
            if (!stereoVerified && smoothedLevel > 0.25f) {
                if (MicrophoneProbe.areChannelsDistinct(buffer, read)) {
                    stereoVerified = true
                } else {
                    stereoDistinctChecks++
                    if (stereoDistinctChecks >= STEREO_CHECK_CHUNKS) {
                        stereoVerified = true
                        _state.update {
                            it.copy(noticeMessage = "Phone mirrors one mic onto both stereo channels")
                        }
                    }
                }
            }

            val now = System.currentTimeMillis()
            if (now - lastUiEmitMs >= UI_EMIT_INTERVAL_MS) {
                lastUiEmitMs = now
                val barsSnapshot = synchronized(waveformRing) {
                    if (waveformRing.size >= WAVEFORM_BAR_COUNT) {
                        waveformRing.removeFirst()
                    }
                    waveformRing.addLast(smoothedLevel)
                    waveformRing.toList()
                }
                val elapsed = wavWriter?.elapsedMs() ?: _state.value.elapsedMs
                _state.update {
                    it.copy(
                        elapsedMs = elapsed,
                        audioLevel = smoothedLevel,
                        waveformBars = barsSnapshot
                    )
                }
            }

            // 4. Periodic low-storage guard during long recordings
            if (now - lastStorageCheckMs >= STORAGE_CHECK_INTERVAL_MS) {
                lastStorageCheckMs = now
                if (AudioInterruptMonitor.availableBytes(store.recordingsDir) <
                    AudioInterruptMonitor.MIN_CONTINUE_FREE_BYTES
                ) {
                    stopAndSaveRecording("Recording saved — storage is low")
                    break
                }
            }
        }
    }

    private fun triggerKissHeartbeatHaptic() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Soft cozy double heartbeat tap: lub-dub
            val timings = longArrayOf(0, 38, 65, 55)
            val amplitudes = intArrayOf(0, 115, 0, 175)
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(50)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(paused: Boolean, kissCount: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleAction = if (paused) {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                getString(R.string.btn_resume),
                serviceActionIntent(ACTION_RESUME, 1)
            ).build()
        } else {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_pause,
                getString(R.string.btn_pause),
                serviceActionIntent(ACTION_PAUSE, 2)
            ).build()
        }

        val stopAction = NotificationCompat.Action.Builder(
            R.drawable.ic_notif_stop,
            getString(R.string.btn_stop),
            serviceActionIntent(ACTION_STOP, 3)
        ).build()

        val title = if (paused) {
            getString(R.string.notification_paused_title)
        } else {
            getString(R.string.notification_recording_title)
        }

        val content = if (activeMode == RecordingMode.VOICE_AND_KISS) {
            resources.getQuantityString(R.plurals.kisses_detected, kissCount, kissCount)
        } else {
            getString(R.string.notification_voice_only_text)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_heart)
            .setContentTitle(title)
            .setContentText(content)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(toggleAction)
            .addAction(stopAction)
            .build()
    }

    private fun serviceActionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, RecordingService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun startForegroundCompat(notification: Notification) {
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
    }

    private fun updateNotification(paused: Boolean, kissCount: Int, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationUpdateMs < NOTIF_UPDATE_THROTTLE_MS) return
        lastNotificationUpdateMs = now
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(paused, kissCount))
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KissCounter:Recording").apply {
            setReferenceCounted(false)
            acquire(MAX_WAKELOCK_MS)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                try {
                    it.release()
                } catch (_: Throwable) {
                }
            }
        }
        wakeLock = null
    }

    override fun onDestroy() {
        if (currentStatus != RecordingStatus.IDLE) {
            stopAndSaveRecording("Recording saved")
        } else {
            stopCaptureLoop()
            interruptMonitor.stop()
            tearDownKissEngine()
            releaseWakeLock()
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.android.kissi.action.START_RECORDING"
        const val ACTION_PAUSE = "com.android.kissi.action.PAUSE_RECORDING"
        const val ACTION_RESUME = "com.android.kissi.action.RESUME_RECORDING"
        const val ACTION_STOP = "com.android.kissi.action.STOP_RECORDING"
        const val EXTRA_MODE = "extra_mode"

        private const val CHANNEL_ID = "kiss_counter_recording"
        private const val NOTIFICATION_ID = 1001
        private const val CHUNK_DURATION_MS = 20
        private const val WAVEFORM_BAR_COUNT = 84
        private const val UI_EMIT_INTERVAL_MS = 55L
        private const val NOTIF_UPDATE_THROTTLE_MS = 350L
        private const val STORAGE_CHECK_INTERVAL_MS = 5_000L
        private const val CAPTURE_JOIN_TIMEOUT_MS = 1_500L
        private const val STEREO_CHECK_CHUNKS = 35
        private const val KISS_MARKER_PREROLL_MS = 80L
        private const val MAX_WAKELOCK_MS = 6L * 60L * 60L * 1000L // 6 hours safety cap

        @Volatile
        private var activeKissEngine: SimpleKissEngine? = null

        private val _state = MutableStateFlow(LiveRecordingState())
        val state: StateFlow<LiveRecordingState> = _state.asStateFlow()

        fun updateSensitivity(value: Float) {
            activeKissEngine?.setSensitivity(value)
        }

        fun start(context: Context, mode: RecordingMode) {
            val intent = Intent(context, RecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MODE, mode.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            context.startService(
                Intent(context, RecordingService::class.java).apply { action = ACTION_PAUSE }
            )
        }

        fun resume(context: Context) {
            context.startService(
                Intent(context, RecordingService::class.java).apply { action = ACTION_RESUME }
            )
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, RecordingService::class.java).apply { action = ACTION_STOP }
            )
        }

        fun clearNotice() {
            _state.update { it.copy(noticeMessage = null, errorMessage = null) }
        }
    }
}
