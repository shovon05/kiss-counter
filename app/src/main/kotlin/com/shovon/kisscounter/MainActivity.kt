package com.shovon.kisscounter

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.shovon.kisscounter.android.adapter.AndroidAudioInputSource
import com.shovon.kisscounter.core.EngineState
import com.shovon.kisscounter.core.KissEvent
import com.shovon.kisscounter.core.SimpleKissEngine
import kotlin.math.roundToInt

/**
 * Main screen of Kiss Counter — a personalized on-device kiss-detection gift app.
 *
 * Bridges UI interactions, Android runtime permissions, persistence ([GiftPreferences]),
 * and lifecycle management with the platform-agnostic [SimpleKissEngine].
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: GiftPreferences
    private lateinit var engine: SimpleKissEngine

    private lateinit var floatingHeartsView: FloatingHeartsView
    private lateinit var recipientHeaderText: TextView
    private lateinit var loveNoteText: TextView
    private lateinit var editGiftButton: ImageButton
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var heartGlowView: View
    private lateinit var heartIcon: ImageView
    private lateinit var kissCountText: TextView
    private lateinit var todayCountText: TextView
    private lateinit var milestoneText: TextView
    private lateinit var lastMatchText: TextView
    private lateinit var toggleListeningButton: MaterialButton
    private lateinit var sensitivityValueText: TextView
    private lateinit var sensitivitySlider: Slider
    private lateinit var hapticsButton: MaterialButton
    private lateinit var resetButton: MaterialButton

    private var listeningDesired = true
    private var permissionPermanentlyDenied = false

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                permissionPermanentlyDenied = false
                listeningDesired = true
                startEngineIfAllowed()
            } else {
                permissionPermanentlyDenied =
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
                updatePermissionDeniedUi()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = GiftPreferences(this)
        bindViews()
        setupEngine()
        setupControls()
        renderGiftHeader()
        renderCounts(total = prefs.totalKisses, today = prefs.getTodayKisses())
    }

    override fun onStart() {
        super.onStart()
        if (hasAudioPermission()) {
            permissionPermanentlyDenied = false
            if (listeningDesired) {
                startEngineIfAllowed()
            } else {
                renderEngineState(engine.getState())
            }
        } else if (!permissionPermanentlyDenied) {
            requestAudioPermissionWithRationale()
        } else {
            updatePermissionDeniedUi()
        }
    }

    override fun onStop() {
        super.onStop()
        if (::engine.isInitialized && engine.isRunning()) {
            engine.stop()
        }
    }

    private fun bindViews() {
        floatingHeartsView = findViewById(R.id.floatingHeartsView)
        recipientHeaderText = findViewById(R.id.recipientHeaderText)
        loveNoteText = findViewById(R.id.loveNoteText)
        editGiftButton = findViewById(R.id.editGiftButton)
        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        heartGlowView = findViewById(R.id.heartGlowView)
        heartIcon = findViewById(R.id.heartIcon)
        kissCountText = findViewById(R.id.kissCountText)
        todayCountText = findViewById(R.id.todayCountText)
        milestoneText = findViewById(R.id.milestoneText)
        lastMatchText = findViewById(R.id.lastMatchText)
        toggleListeningButton = findViewById(R.id.toggleListeningButton)
        sensitivityValueText = findViewById(R.id.sensitivityValueText)
        sensitivitySlider = findViewById(R.id.sensitivitySlider)
        hapticsButton = findViewById(R.id.hapticsButton)
        resetButton = findViewById(R.id.resetButton)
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
                runOnUiThread { renderEngineState(state) }
            }

            setOnErrorListener { error ->
                runOnUiThread {
                    statusText.text = getString(R.string.status_error)
                    setStatusDotColor(R.color.status_error)
                    lastMatchText.text = error.message
                }
            }

            setOnAudioLevelListener { level ->
                runOnUiThread { pulseHeartGlow(level) }
            }
        }
    }

    private fun setupControls() {
        editGiftButton.setOnClickListener { showEditGiftDialog() }

        toggleListeningButton.setOnClickListener {
            if (!hasAudioPermission()) {
                if (permissionPermanentlyDenied) {
                    openAppSettings()
                } else {
                    requestAudioPermissionWithRationale()
                }
                return@setOnClickListener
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
                engine.start()
            }
        }

        sensitivitySlider.value = prefs.sensitivity
        renderSensitivityLabel(prefs.sensitivity)
        sensitivitySlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                prefs.sensitivity = value
                engine.setSensitivity(value)
                renderSensitivityLabel(value)
            }
        }

        renderHapticsLabel()
        hapticsButton.setOnClickListener {
            prefs.hapticsEnabled = !prefs.hapticsEnabled
            renderHapticsLabel()
        }

        resetButton.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.reset_confirm_title)
                .setMessage(R.string.reset_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.reset_confirm_yes) { _, _ ->
                    prefs.resetAllCounts()
                    engine.resetCount()
                    renderCounts(total = 0, today = 0)
                    lastMatchText.text = getString(R.string.no_match_yet)
                }
                .show()
        }
    }

    private fun onKissDetected(event: KissEvent) {
        val updatedToday = prefs.recordKiss(event.count)
        renderCounts(total = event.count, today = updatedToday)
        val matchPercent = (event.confidence * 100f).roundToInt().coerceIn(0, 100)
        lastMatchText.text = getString(R.string.last_match, matchPercent)

        animateHeartbeat()
        floatingHeartsView.burst()
        if (prefs.hapticsEnabled) {
            triggerSweetHaptic()
        }
    }

    private fun renderGiftHeader() {
        recipientHeaderText.text = getString(R.string.title_for_recipient, prefs.recipientName)
        loveNoteText.text = prefs.loveNote
    }

    private fun renderCounts(total: Int, today: Int) {
        kissCountText.text = total.toString()
        todayCountText.text = getString(R.string.today_count, today)
        milestoneText.text = GiftMilestones.messageForCount(total)
    }

    private fun renderEngineState(state: EngineState) {
        when (state) {
            EngineState.RUNNING -> {
                statusText.text = getString(R.string.status_listening)
                setStatusDotColor(R.color.status_listening)
                toggleListeningButton.text = getString(R.string.btn_pause_listening)
            }

            EngineState.IDLE, EngineState.STOPPED -> {
                statusText.text = if (hasAudioPermission()) {
                    getString(R.string.status_paused)
                } else {
                    getString(R.string.status_permission_needed)
                }
                setStatusDotColor(R.color.status_paused)
                toggleListeningButton.text = if (hasAudioPermission()) {
                    getString(R.string.btn_start_listening)
                } else {
                    getString(R.string.btn_grant_permission)
                }
                heartGlowView.scaleX = 1f
                heartGlowView.scaleY = 1f
            }

            EngineState.ERROR -> {
                statusText.text = getString(R.string.status_error)
                setStatusDotColor(R.color.status_error)
                toggleListeningButton.text = getString(R.string.btn_start_listening)
            }
        }
    }

    private fun setStatusDotColor(colorRes: Int) {
        val bg = statusDot.background
        if (bg is GradientDrawable) {
            bg.setColor(ContextCompat.getColor(this, colorRes))
        }
    }

    private fun pulseHeartGlow(level: Float) {
        if (!engine.isRunning()) return
        val scale = 1f + (level.coerceIn(0f, 1f) * 0.22f)
        heartGlowView.animate()
            .scaleX(scale)
            .scaleY(scale)
            .setDuration(75)
            .start()
    }

    private fun animateHeartbeat() {
        heartIcon.animate().cancel()
        heartIcon.scaleX = 1f
        heartIcon.scaleY = 1f
        heartIcon.animate()
            .scaleX(1.22f)
            .scaleY(1.22f)
            .setDuration(140)
            .setInterpolator(OvershootInterpolator(2.2f))
            .withEndAction {
                heartIcon.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(260)
                    .start()
            }
            .start()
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

    private fun renderSensitivityLabel(value: Float) {
        sensitivityValueText.text = when {
            value < 0.35f -> getString(R.string.sensitivity_strict)
            value > 0.70f -> getString(R.string.sensitivity_sensitive)
            else -> getString(R.string.sensitivity_balanced)
        }
    }

    private fun renderHapticsLabel() {
        hapticsButton.text = if (prefs.hapticsEnabled) {
            getString(R.string.haptics_on)
        } else {
            getString(R.string.haptics_off)
        }
    }

    private fun showEditGiftDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_edit_gift, null)
        val nameInput = dialogView.findViewById<TextInputEditText>(R.id.recipientNameInput)
        val noteInput = dialogView.findViewById<TextInputEditText>(R.id.loveNoteInput)

        nameInput.setText(prefs.recipientName)
        noteInput.setText(prefs.loveNote)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_gift_title)
            .setView(dialogView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                prefs.recipientName = nameInput.text?.toString().orEmpty()
                prefs.loveNote = noteInput.text?.toString().orEmpty()
                renderGiftHeader()
            }
            .show()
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
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.status_permission_needed)
                .setMessage(R.string.permission_rationale)
                .setNegativeButton(R.string.cancel) { _, _ -> updatePermissionDeniedUi() }
                .setPositiveButton(R.string.btn_grant_permission) { _, _ ->
                    requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                .show()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun updatePermissionDeniedUi() {
        statusText.text = getString(R.string.status_permission_needed)
        setStatusDotColor(R.color.status_paused)
        toggleListeningButton.text = getString(R.string.btn_grant_permission)
        lastMatchText.text = getString(R.string.permission_rationale)
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        startActivity(intent)
    }
}
