package com.android.kissi.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import java.io.File

/**
 * Monitors audio focus (phone calls / other media apps), microphone device changes
 * (wired/Bluetooth headsets), mic silencing by another app (API 29+), and storage space.
 */
class AudioInterruptMonitor(
    context: Context,
    private val onFocusLost: (reason: String) -> Unit,
    private val onDeviceChanged: (notice: String) -> Unit,
    private val onMicSilencedChanged: (silenced: Boolean) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var focusRequest: AudioFocusRequest? = null
    private var deviceCallback: AudioDeviceCallback? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null
    private var monitoring = false
    private var lastSilenced = false

    private val legacyFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                    onFocusLost("Paused — interrupted by a call or another app")
                }
            }
        }
    }

    fun start(recorder: AudioRecord?) {
        stop()
        monitoring = true
        lastSilenced = false
        val manager = audioManager ?: return

        // 1. Request audio focus
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(legacyFocusListener, mainHandler)
                .build()
            focusRequest = req
            manager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(
                legacyFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }

        // 2. Listen for input device changes (headsets / Bluetooth)
        val devCb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (!monitoring) return
                if (addedDevices.any { it.isSource }) {
                    onDeviceChanged("Audio input device connected")
                }
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (!monitoring) return
                if (removedDevices.any { it.isSource }) {
                    onDeviceChanged("Audio input device disconnected — switched mic")
                }
            }
        }
        deviceCallback = devCb
        manager.registerAudioDeviceCallback(devCb, mainHandler)

        // 3. Detect another app taking/silencing the microphone (API 29+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && recorder != null) {
            val targetSessionId = recorder.audioSessionId
            val recCb = object : AudioManager.AudioRecordingCallback() {
                override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                    if (!monitoring) return
                    val mine = configs.find { it.clientAudioSessionId == targetSessionId } ?: return
                    val silenced = mine.isClientSilenced
                    if (silenced != lastSilenced) {
                        lastSilenced = silenced
                        onMicSilencedChanged(silenced)
                    }
                }
            }
            recordingCallback = recCb
            manager.registerAudioRecordingCallback(recCb, mainHandler)
        }
    }

    fun stop() {
        monitoring = false
        val manager = audioManager ?: return

        deviceCallback?.let {
            try {
                manager.unregisterAudioDeviceCallback(it)
            } catch (_: Throwable) {
            }
            deviceCallback = null
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            recordingCallback?.let {
                try {
                    manager.unregisterAudioRecordingCallback(it)
                } catch (_: Throwable) {
                }
                recordingCallback = null
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let {
                try {
                    manager.abandonAudioFocusRequest(it)
                } catch (_: Throwable) {
                }
                focusRequest = null
            }
        } else {
            @Suppress("DEPRECATION")
            manager.abandonAudioFocus(legacyFocusListener)
        }
    }

    companion object {
        const val MIN_START_FREE_BYTES = 25L * 1024L * 1024L
        const val MIN_CONTINUE_FREE_BYTES = 15L * 1024L * 1024L

        fun availableBytes(dir: File): Long = try {
            dir.mkdirs()
            StatFs(dir.absolutePath).availableBytes
        } catch (_: Throwable) {
            Long.MAX_VALUE
        }
    }
}
