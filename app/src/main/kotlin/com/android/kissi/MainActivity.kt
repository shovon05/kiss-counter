package com.android.kissi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import com.android.kissi.android.adapter.AndroidAudioInputSource
import com.android.kissi.core.EngineState
import com.android.kissi.core.KissEvent
import com.android.kissi.core.SimpleKissEngine
import com.android.kissi.ui.KissCounterScreen
import com.android.kissi.ui.KissCounterUiState
import com.android.kissi.ui.SettingsScreen
import com.android.kissi.ui.theme.KissCounterTheme
import kotlin.math.roundToInt

/**
 * Main activity of Kiss Counter using Jetpack Compose and Material 3 Expressive.
 *
 * Bridges UI state, Android runtime permissions, persistence ([GiftPreferences]),
 * and lifecycle management with the platform-agnostic [SimpleKissEngine].
 */
class MainActivity : ComponentActivity() {

    private lateinit var prefs: GiftPreferences
    private lateinit var engine: SimpleKissEngine

    private var uiState by mutableStateOf(KissCounterUiState())
    private var showSettings by mutableStateOf(false)
    private var showPermissionRationale by mutableStateOf(false)

    private var listeningDesired = true
    private var permissionPermanentlyDenied = false

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                permissionPermanentlyDenied = false
                listeningDesired = true
                uiState = uiState.copy(hasAudioPermission = true, errorMessage = null)
                startEngineIfAllowed()
            } else {
                permissionPermanentlyDenied =
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
                uiState = uiState.copy(
                    hasAudioPermission = false,
                    engineState = engine.getState(),
                    errorMessage = null
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        prefs = GiftPreferences(this)
        val initialTotal = prefs.totalKisses
        val initialToday = prefs.getTodayKisses()
        uiState = KissCounterUiState(
            totalKisses = initialTotal,
            todayKisses = initialToday,
            milestoneMessage = GiftMilestones.messageForCount(initialTotal),
            hasAudioPermission = hasAudioPermission(),
            recipientName = prefs.recipientName,
            loveNote = prefs.loveNote,
            sensitivity = prefs.sensitivity,
            hapticsEnabled = prefs.hapticsEnabled
        )

        setupEngine()

        setContent {
            KissCounterTheme {
                if (showSettings) {
                    SettingsScreen(
                        state = uiState,
                        onBack = { showSettings = false },
                        onSaveGift = { name, note ->
                            prefs.recipientName = name
                            prefs.loveNote = note
                            uiState = uiState.copy(
                                recipientName = prefs.recipientName,
                                loveNote = prefs.loveNote
                            )
                        },
                        onSensitivityChanged = { value ->
                            prefs.sensitivity = value
                            engine.setSensitivity(value)
                            uiState = uiState.copy(sensitivity = value)
                        },
                        onHapticsToggled = { enabled ->
                            prefs.hapticsEnabled = enabled
                            uiState = uiState.copy(hapticsEnabled = enabled)
                        },
                        onResetCounts = {
                            prefs.resetAllCounts()
                            engine.resetCount()
                            uiState = uiState.copy(
                                totalKisses = 0,
                                todayKisses = 0,
                                milestoneMessage = GiftMilestones.messageForCount(0),
                                lastMatchPercent = null,
                                errorMessage = null
                            )
                        }
                    )
                } else {
                    KissCounterScreen(
                        state = uiState,
                        onToggleListening = { handleToggleListening() },
                        onOpenSettings = { showSettings = true }
                    )
                }

                if (showPermissionRationale) {
                    AlertDialog(
                        onDismissRequest = {
                            showPermissionRationale = false
                            uiState = uiState.copy(hasAudioPermission = false)
                        },
                        title = { Text(stringResource(R.string.status_permission_needed)) },
                        text = { Text(stringResource(R.string.permission_rationale)) },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showPermissionRationale = false
                                    uiState = uiState.copy(hasAudioPermission = false)
                                }
                            ) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showPermissionRationale = false
                                    requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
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

    override fun onStart() {
        super.onStart()
        val granted = hasAudioPermission()
        uiState = uiState.copy(hasAudioPermission = granted)
        if (granted) {
            permissionPermanentlyDenied = false
            if (listeningDesired) {
                startEngineIfAllowed()
            } else {
                uiState = uiState.copy(engineState = engine.getState())
            }
        } else if (!permissionPermanentlyDenied) {
            requestAudioPermissionWithRationale()
        }
    }

    override fun onStop() {
        super.onStop()
        if (::engine.isInitialized && engine.isRunning()) {
            engine.stop()
        }
    }

    private fun setupEngine() {
        val audioSource = AndroidAudioInputSource()
        engine = SimpleKissEngine(audioSource).apply {
            setInitialCount(prefs.totalKisses)
            setSensitivity(prefs.sensitivity)

            setOnKissDetectedListener { event ->
                runOnUiThread { onKissDetected(event) }
            }

            setOnEngineStateChangedListener { state ->
                runOnUiThread {
                    uiState = uiState.copy(
                        engineState = state,
                        audioLevel = if (state == EngineState.RUNNING) uiState.audioLevel else 0f,
                        errorMessage = if (state == EngineState.RUNNING) null else uiState.errorMessage
                    )
                }
            }

            setOnErrorListener { error ->
                runOnUiThread {
                    uiState = uiState.copy(
                        engineState = EngineState.ERROR,
                        audioLevel = 0f,
                        errorMessage = error.message
                    )
                }
            }

            setOnAudioLevelListener { level ->
                runOnUiThread {
                    if (engine.isRunning()) {
                        uiState = uiState.copy(audioLevel = level.coerceIn(0f, 1f))
                    }
                }
            }
        }
    }

    private fun handleToggleListening() {
        if (!hasAudioPermission()) {
            if (permissionPermanentlyDenied) {
                openAppSettings()
            } else {
                requestAudioPermissionWithRationale()
            }
            return
        }

        if (engine.isRunning()) {
            listeningDesired = false
            engine.stop()
        } else {
            listeningDesired = true
            if (engine.getState() == EngineState.ERROR) {
                val savedCount = prefs.totalKisses
                engine.resetCount()
                engine.setInitialCount(savedCount)
            }
            uiState = uiState.copy(errorMessage = null)
            engine.start()
        }
    }

    private fun onKissDetected(event: KissEvent) {
        val updatedToday = prefs.recordKiss(event.count)
        val matchPercent = (event.confidence * 100f).roundToInt().coerceIn(0, 100)
        uiState = uiState.copy(
            totalKisses = event.count,
            todayKisses = updatedToday,
            milestoneMessage = GiftMilestones.messageForCount(event.count),
            lastMatchPercent = matchPercent,
            burstTrigger = uiState.burstTrigger + 1
        )

        if (prefs.hapticsEnabled) {
            triggerSweetHaptic()
        }
    }

    private fun triggerSweetHaptic() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Double heartbeat tap: lub-dub
            val timings = longArrayOf(0, 45, 70, 65)
            val amplitudes = intArrayOf(0, 140, 0, 210)
            vibrator.vibrate(VibrationEffect.createWaveform(timings, amplitudes, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(60)
        }
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    private fun startEngineIfAllowed() {
        if (hasAudioPermission() && !engine.isRunning()) {
            engine.start()
        }
    }

    private fun requestAudioPermissionWithRationale() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            showPermissionRationale = true
        } else {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        startActivity(intent)
    }
}
