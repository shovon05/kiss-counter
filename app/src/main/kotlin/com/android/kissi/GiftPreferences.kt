package com.android.kissi

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists kiss counts, today's tally, personalized gift note, and user settings locally on-device.
 */
class GiftPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val countLock = Any()

    var totalKisses: Int
        get() = prefs.getInt(KEY_TOTAL_KISSES, 0).coerceAtLeast(0)
        set(value) {
            prefs.edit().putInt(KEY_TOTAL_KISSES, value.coerceAtLeast(0)).apply()
        }

    var recipientName: String
        get() = prefs.getString(KEY_RECIPIENT_NAME, DEFAULT_RECIPIENT_NAME) ?: DEFAULT_RECIPIENT_NAME
        set(value) {
            val cleaned = value.trim().ifEmpty { DEFAULT_RECIPIENT_NAME }
            prefs.edit().putString(KEY_RECIPIENT_NAME, cleaned).apply()
        }

    var loveNote: String
        get() = prefs.getString(KEY_LOVE_NOTE, DEFAULT_LOVE_NOTE) ?: DEFAULT_LOVE_NOTE
        set(value) {
            val cleaned = value.trim().ifEmpty { DEFAULT_LOVE_NOTE }
            prefs.edit().putString(KEY_LOVE_NOTE, cleaned).apply()
        }

    var sensitivity: Float
        get() = prefs.getFloat(KEY_SENSITIVITY, DEFAULT_SENSITIVITY).coerceIn(0f, 1f)
        set(value) {
            prefs.edit().putFloat(KEY_SENSITIVITY, value.coerceIn(0f, 1f)).apply()
        }

    var hapticsEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTICS_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_HAPTICS_ENABLED, value).apply()
        }

    var noiseReductionEnabled: Boolean
        get() = prefs.getBoolean(KEY_NOISE_REDUCTION_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_NOISE_REDUCTION_ENABLED, value).apply()
        }

    var preferStereoMic: Boolean
        get() = prefs.getBoolean(KEY_PREFER_STEREO_MIC, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PREFER_STEREO_MIC, value).apply()
        }

    var usePersonalizedModel: Boolean
        get() = prefs.getBoolean(KEY_USE_PERSONALIZED_MODEL, false)
        set(value) {
            prefs.edit().putBoolean(KEY_USE_PERSONALIZED_MODEL, value).apply()
        }

    /**
     * Returns today's kiss count, automatically resetting to 0 at midnight on a new day.
     */
    fun getTodayKisses(): Int = synchronized(countLock) {
        val today = currentDayKey()
        val storedDay = prefs.getString(KEY_TODAY_DATE, null)
        if (storedDay == today) {
            prefs.getInt(KEY_TODAY_KISSES, 0).coerceAtLeast(0)
        } else {
            prefs.edit()
                .putString(KEY_TODAY_DATE, today)
                .putInt(KEY_TODAY_KISSES, 0)
                .apply()
            0
        }
    }

    /**
     * Increments today's kiss count by 1 and persists both today's count and [newTotal].
     */
    fun recordKiss(newTotal: Int): Int = synchronized(countLock) {
        val today = currentDayKey()
        val storedDay = prefs.getString(KEY_TODAY_DATE, null)
        val currentToday = if (storedDay == today) {
            prefs.getInt(KEY_TODAY_KISSES, 0).coerceAtLeast(0)
        } else {
            0
        }
        val updatedToday = currentToday + 1
        prefs.edit()
            .putInt(KEY_TOTAL_KISSES, newTotal.coerceAtLeast(0))
            .putString(KEY_TODAY_DATE, today)
            .putInt(KEY_TODAY_KISSES, updatedToday)
            .apply()
        updatedToday
    }

    fun resetAllCounts() = synchronized(countLock) {
        prefs.edit()
            .putInt(KEY_TOTAL_KISSES, 0)
            .putString(KEY_TODAY_DATE, currentDayKey())
            .putInt(KEY_TODAY_KISSES, 0)
            .apply()
    }

    private fun currentDayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    companion object {
        private const val PREFS_NAME = "kiss_counter_gift_prefs"
        private const val KEY_TOTAL_KISSES = "total_kisses"
        private const val KEY_TODAY_KISSES = "today_kisses"
        private const val KEY_TODAY_DATE = "today_date"
        private const val KEY_RECIPIENT_NAME = "recipient_name"
        private const val KEY_LOVE_NOTE = "love_note"
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        private const val KEY_NOISE_REDUCTION_ENABLED = "noise_reduction_enabled"
        private const val KEY_PREFER_STEREO_MIC = "prefer_stereo_mic"
        private const val KEY_USE_PERSONALIZED_MODEL = "use_personalized_model"

        const val DEFAULT_RECIPIENT_NAME = "My Love"
        const val DEFAULT_LOVE_NOTE = "Every kiss counts — made with love just for you."
        const val DEFAULT_SENSITIVITY = 0.55f
    }
}
