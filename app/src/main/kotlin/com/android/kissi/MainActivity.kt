package com.android.kissi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.android.kissi.audio.AudioSourceSelector
import com.android.kissi.audio.CalibrationSession
import com.android.kissi.audio.M4aExporter
import com.android.kissi.audio.MicrophoneProbe
import com.android.kissi.audio.PersonalModelStore
import com.android.kissi.audio.RecordingMetadata
import com.android.kissi.audio.RecordingMode
import com.android.kissi.audio.RecordingStatus
import com.android.kissi.audio.RecordingStore
import com.android.kissi.audio.sanitizeExportBaseName
import com.android.kissi.service.RecordingService
import com.android.kissi.ui.CalibrationScreen
import com.android.kissi.ui.HomeScreen
import com.android.kissi.ui.LibraryScreen
import com.android.kissi.ui.RecordingScreen
import com.android.kissi.ui.SettingsScreen
import com.android.kissi.ui.components.KissIcons
import com.android.kissi.ui.components.LocalCozyHaptics
import com.android.kissi.ui.components.LocalReducedMotion
import com.android.kissi.ui.components.rememberCozyHaptics
import com.android.kissi.ui.components.rememberReducedMotion
import com.android.kissi.ui.theme.KissCounterTheme
import java.io.File
import kotlin.concurrent.thread

private enum class AppTab {
    HOME,
    LIBRARY,
    SETTINGS
}

/**
 * Main activity of Kiss Counter — cozy, fully offline voice recorder with live kiss counting.
 */
class MainActivity : ComponentActivity() {

    private lateinit var prefs: GiftPreferences
    private lateinit var store: RecordingStore
    private lateinit var personalModelStore: PersonalModelStore
    private lateinit var calibrationSession: CalibrationSession

    private var selectedTab by mutableStateOf(AppTab.HOME)
    private var showCalibration by mutableStateOf(false)
    private var selectedMode by mutableStateOf(RecordingMode.VOICE_AND_KISS)
    private var hasAudioPermission by mutableStateOf(false)
    private var permissionPermanentlyDenied by mutableStateOf(false)
    private var showPermissionRationale by mutableStateOf(false)
    private var homeBannerMessage by mutableStateOf<String?>(null)
    private var exportingId by mutableStateOf<String?>(null)
    private var cleaningNoiseId by mutableStateOf<String?>(null)

    private var totalKissesState by mutableStateOf(0)
    private var todayKissesState by mutableStateOf(0)
    private var recipientNameState by mutableStateOf("")
    private var loveNoteState by mutableStateOf("")
    private var sensitivityState by mutableStateOf(GiftPreferences.DEFAULT_SENSITIVITY)
    private var hapticsEnabledState by mutableStateOf(true)
    private var noiseReductionEnabledState by mutableStateOf(false)
    private var preferStereoMicState by mutableStateOf(false)
    private var usePersonalizedModelState by mutableStateOf(false)
    private var pendingStartAfterPermission = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            // Foreground recording works even if the user declines notifications on some OEMs.
        }

    private val requestAudioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasAudioPermission = granted
            if (granted) {
                permissionPermanentlyDenied = false
                if (pendingStartAfterPermission) {
                    pendingStartAfterPermission = false
                    launchRecordingService()
                }
            } else {
                pendingStartAfterPermission = false
                permissionPermanentlyDenied =
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        prefs = GiftPreferences(this)
        store = RecordingStore.get(this)
        personalModelStore = PersonalModelStore.get(this)
        calibrationSession = CalibrationSession(this)

        if (savedInstanceState != null) {
            savedInstanceState.getString(KEY_SELECTED_TAB)?.let { name ->
                selectedTab = runCatching { AppTab.valueOf(name) }.getOrDefault(AppTab.HOME)
            }
            savedInstanceState.getString(KEY_SELECTED_MODE)?.let { name ->
                selectedMode = runCatching { RecordingMode.valueOf(name) }.getOrDefault(RecordingMode.VOICE_AND_KISS)
            }
            showCalibration = savedInstanceState.getBoolean(KEY_SHOW_CALIBRATION, false)
        }

        // Recover any interrupted recordings asynchronously so cold start never stalls UI
        thread(start = true, isDaemon = true, name = "KissRecoverOnBoot") {
            val recovered = store.recoverAndReload()
            if (recovered > 0) {
                val msg = resources.getQuantityString(
                    R.plurals.recovered_recordings_notice,
                    recovered,
                    recovered
                )
                runOnUiThread {
                    homeBannerMessage = msg
                }
            }
        }

        refreshPrefsState()
        hasAudioPermission = checkAudioPermission()

        val micProbe = MicrophoneProbe.probe(this)

        setContent {
            KissCounterTheme {
                val cozyHaptics = rememberCozyHaptics(enabled = hapticsEnabledState)
                val reducedMotion = rememberReducedMotion()
                val liveState by RecordingService.state.collectAsState()
                val recordings by store.recordings.collectAsState()
                val personalRecord by personalModelStore.record.collectAsState()
                val calibrationState by calibrationSession.state.collectAsState()
                val isSessionActive = liveState.status == RecordingStatus.RECORDING ||
                    liveState.status == RecordingStatus.PAUSED

                LaunchedEffect(liveState.burstTrigger, liveState.status) {
                    totalKissesState = prefs.totalKisses
                    todayKissesState = prefs.getTodayKisses()
                }

                LaunchedEffect(liveState.errorMessage) {
                    liveState.errorMessage?.let { msg ->
                        homeBannerMessage = msg
                    }
                }

                LaunchedEffect(liveState.status, liveState.noticeMessage) {
                    if (liveState.status == RecordingStatus.IDLE && liveState.noticeMessage != null) {
                        homeBannerMessage = liveState.noticeMessage
                    }
                }

                CompositionLocalProvider(
                    LocalCozyHaptics provides cozyHaptics,
                    LocalReducedMotion provides reducedMotion
                ) {
                    if (showCalibration) {
                        CalibrationScreen(
                            state = calibrationState,
                            rounds = calibrationSession.rounds,
                            onBack = {
                                calibrationSession.stopCapture()
                                showCalibration = false
                            },
                            onStart = { calibrationSession.startCalibration() },
                            onMarkManualKiss = { calibrationSession.markManualKiss() },
                            onRedoRound = { calibrationSession.redoCurrentRound() },
                            onSkipRest = { calibrationSession.startNextRound() },
                            onAcceptModel = {
                                calibrationState.trainingResult?.let { result ->
                                    personalModelStore.save(result)
                                    prefs.usePersonalizedModel = true
                                    usePersonalizedModelState = true
                                }
                                calibrationSession.stopCapture()
                                showCalibration = false
                            },
                            onKeepGeneric = {
                                prefs.usePersonalizedModel = false
                                usePersonalizedModelState = false
                                calibrationSession.stopCapture()
                                showCalibration = false
                            }
                        )
                    } else Scaffold(
                        bottomBar = {
                            if (!isSessionActive) {
                                NavigationBar {
                                    NavigationBarItem(
                                        selected = selectedTab == AppTab.HOME,
                                        onClick = {
                                            cozyHaptics.softTap()
                                            selectedTab = AppTab.HOME
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = KissIcons.Mic,
                                                contentDescription = null
                                            )
                                        },
                                        label = { Text(stringResource(R.string.nav_home)) }
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == AppTab.LIBRARY,
                                        onClick = {
                                            cozyHaptics.softTap()
                                            selectedTab = AppTab.LIBRARY
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = KissIcons.Library,
                                                contentDescription = null
                                            )
                                        },
                                        label = { Text(stringResource(R.string.nav_library)) }
                                    )
                                    NavigationBarItem(
                                        selected = selectedTab == AppTab.SETTINGS,
                                        onClick = {
                                            cozyHaptics.softTap()
                                            selectedTab = AppTab.SETTINGS
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = KissIcons.Settings,
                                                contentDescription = null
                                            )
                                        },
                                        label = { Text(stringResource(R.string.nav_settings)) }
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            AnimatedContent(
                                targetState = if (isSessionActive) null else selectedTab,
                                transitionSpec = { fadeIn() togetherWith fadeOut() },
                                label = "mainContentTransition"
                            ) { activeTab ->
                                when (activeTab) {
                                    null -> RecordingScreen(
                                        state = liveState,
                                        onPause = { RecordingService.pause(this@MainActivity) },
                                        onResume = { RecordingService.resume(this@MainActivity) },
                                        onStop = { RecordingService.stop(this@MainActivity) }
                                    )

                                    AppTab.HOME -> HomeScreen(
                                        selectedMode = selectedMode,
                                        totalKisses = totalKissesState,
                                        todayKisses = todayKissesState,
                                        recordingsCount = recordings.size,
                                        hasAudioPermission = hasAudioPermission,
                                        permissionPermanentlyDenied = permissionPermanentlyDenied,
                                        bannerMessage = homeBannerMessage,
                                        onDismissBanner = {
                                            homeBannerMessage = null
                                            RecordingService.clearNotice()
                                        },
                                        onModeSelected = { mode -> selectedMode = mode },
                                        onStartRecording = { handleStartRecordingTap() },
                                        onOpenLibrary = { selectedTab = AppTab.LIBRARY }
                                    )

                                    AppTab.LIBRARY -> LibraryScreen(
                                        recordings = recordings,
                                        audioFileFor = { store.getAudioFile(it) },
                                        denoisedFileFor = { store.getDenoisedFile(it) },
                                        exportingId = exportingId,
                                        cleaningNoiseId = cleaningNoiseId,
                                        onRename = { id, newTitle -> store.rename(id, newTitle) },
                                        onDelete = { id -> store.delete(id) },
                                        onCleanNoise = { meta -> generateDenoisedCopy(meta) },
                                        onShareWav = { meta, useClean ->
                                            val target = if (useClean) {
                                                store.getDenoisedFile(meta) ?: store.getAudioFile(meta)
                                            } else {
                                                store.getAudioFile(meta)
                                            }
                                            shareFile(target, "audio/wav", meta.title)
                                        },
                                        onShareM4a = { meta, useClean -> exportAndShareM4a(meta, useClean) }
                                    )

                                    AppTab.SETTINGS -> SettingsScreen(
                                        totalKisses = totalKissesState,
                                        recipientName = recipientNameState,
                                        loveNote = loveNoteState,
                                        sensitivity = sensitivityState,
                                        hapticsEnabled = hapticsEnabledState,
                                        noiseReductionEnabled = noiseReductionEnabledState,
                                        preferStereoMic = preferStereoMicState,
                                        usePersonalizedModel = usePersonalizedModelState,
                                        personalModelRecord = personalRecord,
                                        micProbe = micProbe,
                                        onSaveGift = { name, note ->
                                            prefs.recipientName = name
                                            prefs.loveNote = note
                                            refreshPrefsState()
                                        },
                                        onSensitivityChanged = { value ->
                                            prefs.sensitivity = value
                                            sensitivityState = value
                                            RecordingService.updateSensitivity(value)
                                        },
                                        onHapticsToggled = { enabled ->
                                            prefs.hapticsEnabled = enabled
                                            hapticsEnabledState = enabled
                                        },
                                        onNoiseReductionToggled = { enabled ->
                                            prefs.noiseReductionEnabled = enabled
                                            noiseReductionEnabledState = enabled
                                        },
                                        onPreferStereoToggled = { enabled ->
                                            prefs.preferStereoMic = enabled
                                            preferStereoMicState = enabled
                                        },
                                        onModelModeChanged = { personalized ->
                                            prefs.usePersonalizedModel = personalized && personalRecord != null
                                            usePersonalizedModelState = prefs.usePersonalizedModel
                                        },
                                        onStartPersonalization = {
                                            if (checkAudioPermission()) {
                                                showCalibration = true
                                            } else {
                                                requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        onDeletePersonalModel = {
                                            personalModelStore.delete()
                                            prefs.usePersonalizedModel = false
                                            usePersonalizedModelState = false
                                        },
                                        onResetCounts = {
                                            prefs.resetAllCounts()
                                            refreshPrefsState()
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (showPermissionRationale) {
                        AlertDialog(
                            onDismissRequest = {
                                showPermissionRationale = false
                                pendingStartAfterPermission = false
                            },
                            title = { Text(stringResource(R.string.status_permission_needed)) },
                            text = { Text(stringResource(R.string.permission_rationale)) },
                            dismissButton = {
                                TextButton(
                                    onClick = {
                                        cozyHaptics.softTap()
                                        showPermissionRationale = false
                                        pendingStartAfterPermission = false
                                    }
                                ) {
                                    Text(stringResource(R.string.cancel))
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        cozyHaptics.press()
                                        showPermissionRationale = false
                                        requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                ) {
                                    Text(stringResource(R.string.btn_grant_permission))
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        hasAudioPermission = checkAudioPermission()
        if (hasAudioPermission) {
            permissionPermanentlyDenied = false
        }
        refreshPrefsState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SELECTED_TAB, selectedTab.name)
        outState.putString(KEY_SELECTED_MODE, selectedMode.name)
        outState.putBoolean(KEY_SHOW_CALIBRATION, showCalibration)
    }

    override fun onStop() {
        super.onStop()
        if (::calibrationSession.isInitialized) {
            calibrationSession.pauseForBackground()
        }
    }

    private fun refreshPrefsState() {
        totalKissesState = prefs.totalKisses
        todayKissesState = prefs.getTodayKisses()
        recipientNameState = prefs.recipientName
        loveNoteState = prefs.loveNote
        sensitivityState = prefs.sensitivity
        hapticsEnabledState = prefs.hapticsEnabled
        noiseReductionEnabledState = prefs.noiseReductionEnabled
        preferStereoMicState = prefs.preferStereoMic
        usePersonalizedModelState = prefs.usePersonalizedModel && personalModelStore.currentRecord() != null
    }

    private fun handleStartRecordingTap() {
        if (!checkAudioPermission()) {
            pendingStartAfterPermission = true
            if (permissionPermanentlyDenied) {
                openAppSettings()
            } else if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                showPermissionRationale = true
            } else {
                requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }

        requestNotificationPermissionIfNeeded()
        launchRecordingService()
    }

    private fun launchRecordingService() {
        homeBannerMessage = null
        RecordingService.clearNotice()
        // Only called from foreground user interaction while MainActivity is visible.
        RecordingService.start(this, selectedMode)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun generateDenoisedCopy(meta: RecordingMetadata) {
        cleaningNoiseId = meta.id
        thread(start = true, isDaemon = true, name = "KissNoiseReduce") {
            val result = runCatching { store.generateDenoisedCopy(meta.id) }
            runOnUiThread {
                cleaningNoiseId = null
                result
                    .onSuccess { updated ->
                        if (updated == null) {
                            Toast.makeText(this, R.string.noise_clean_failed, Toast.LENGTH_LONG).show()
                        }
                    }
                    .onFailure {
                        Toast.makeText(this, R.string.noise_clean_failed, Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    private fun exportAndShareM4a(meta: RecordingMetadata, useClean: Boolean) {
        val wavFile = if (useClean) {
            store.getDenoisedFile(meta)?.takeIf { it.exists() } ?: store.getAudioFile(meta)
        } else {
            store.getAudioFile(meta)
        }
        if (!wavFile.exists()) {
            Toast.makeText(this, R.string.export_failed, Toast.LENGTH_SHORT).show()
            return
        }
        exportingId = meta.id
        val suffix = if (useClean) "_clean" else ""
        val exportFile = File(store.exportsDir, "${sanitizeExportBaseName(meta.title)}$suffix.m4a")
        thread(start = true, isDaemon = true, name = "KissM4aExport") {
            val result = runCatching { M4aExporter.exportToM4a(wavFile, exportFile) }
            runOnUiThread {
                exportingId = null
                result
                    .onSuccess { file -> shareFile(file, "audio/mp4", meta.title) }
                    .onFailure {
                        Toast.makeText(this, R.string.export_failed, Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    private fun shareFile(file: File, mimeType: String, title: String) {
        if (!file.exists()) return
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, title))
    }

    private fun checkAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        startActivity(intent)
    }

    companion object {
        private const val KEY_SELECTED_TAB = "selected_tab"
        private const val KEY_SELECTED_MODE = "selected_mode"
        private const val KEY_SHOW_CALIBRATION = "show_calibration"
    }
}
