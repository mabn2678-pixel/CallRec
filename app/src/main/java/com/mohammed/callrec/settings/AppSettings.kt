// app/src/main/java/com/mohammed/callrec/settings/AppSettings.kt
package com.mohammed.callrec.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * Local application preferences persisted in SharedPreferences ("callrec_prefs").
 */
object AppSettings {

    private const val PREFS_NAME = "callrec_prefs"

    private const val KEY_AUTO_RECORD = "auto_record"
    private const val KEY_SAMPLE_RATE = "sample_rate"
    private const val KEY_RETENTION_DAYS = "retention_days"
    private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
    private const val KEY_ALLOW_SCREENSHOTS = "allow_screenshots"
    private const val KEY_ADB_PAIRED = "adb_paired"
    private const val KEY_ADB_MANUAL_PORT = "adb_manual_port"
    private const val KEY_ADB_LAST_HOST = "adb_last_host"
    private const val KEY_ADB_LAST_PORT = "adb_last_port"

    const val DEFAULT_AUTO_RECORD: Boolean = true
    const val DEFAULT_SAMPLE_RATE: Int = 16000
    const val DEFAULT_RETENTION_DAYS: Int = 0 // 0 = بدون حذف تلقائي
    const val DEFAULT_APP_LOCK_ENABLED: Boolean = false
    const val DEFAULT_ALLOW_SCREENSHOTS: Boolean = false
    const val DEFAULT_ADB_PAIRED: Boolean = false
    const val DEFAULT_ADB_MANUAL_PORT: Int = 0
    const val DEFAULT_ADB_LAST_HOST: String = ""
    const val DEFAULT_ADB_LAST_PORT: Int = 0

    val SAMPLE_RATE_OPTIONS: List<Int> = listOf(8000, 16000, 44100)
    val RETENTION_DAYS_OPTIONS: List<Int> = listOf(0, 7, 30, 90)

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(
                        PREFS_NAME,
                        Context.MODE_PRIVATE
                    )
                }
            }
        }
    }

    internal fun initWithPreferences(sharedPreferences: SharedPreferences) {
        synchronized(this) {
            prefs = sharedPreferences
        }
    }

    internal fun resetForTesting() {
        synchronized(this) {
            prefs?.edit()?.clear()?.commit()
            prefs = null
        }
    }

    private fun requirePrefs(): SharedPreferences {
        return checkNotNull(prefs) {
            "AppSettings.init(context) must be called before accessing preferences."
        }
    }

    var autoRecord: Boolean
        get() = requirePrefs().getBoolean(KEY_AUTO_RECORD, DEFAULT_AUTO_RECORD)
        set(value) {
            requirePrefs().edit().putBoolean(KEY_AUTO_RECORD, value).apply()
        }

    var sampleRate: Int
        get() {
            val stored = requirePrefs().getInt(KEY_SAMPLE_RATE, DEFAULT_SAMPLE_RATE)
            return if (stored in SAMPLE_RATE_OPTIONS) stored else DEFAULT_SAMPLE_RATE
        }
        set(value) {
            val sanitized = if (value in SAMPLE_RATE_OPTIONS) value else DEFAULT_SAMPLE_RATE
            requirePrefs().edit().putInt(KEY_SAMPLE_RATE, sanitized).apply()
        }

    var retentionDays: Int
        get() {
            val stored = requirePrefs().getInt(KEY_RETENTION_DAYS, DEFAULT_RETENTION_DAYS)
            return if (stored in RETENTION_DAYS_OPTIONS) stored else DEFAULT_RETENTION_DAYS
        }
        set(value) {
            val sanitized = if (value in RETENTION_DAYS_OPTIONS) value else DEFAULT_RETENTION_DAYS
            requirePrefs().edit().putInt(KEY_RETENTION_DAYS, sanitized).apply()
        }

    var appLockEnabled: Boolean
        get() = requirePrefs().getBoolean(KEY_APP_LOCK_ENABLED, DEFAULT_APP_LOCK_ENABLED)
        set(value) {
            requirePrefs().edit().putBoolean(KEY_APP_LOCK_ENABLED, value).apply()
        }

    var allowScreenshots: Boolean
        get() = requirePrefs().getBoolean(KEY_ALLOW_SCREENSHOTS, DEFAULT_ALLOW_SCREENSHOTS)
        set(value) {
            requirePrefs().edit().putBoolean(KEY_ALLOW_SCREENSHOTS, value).apply()
        }

    var adbPaired: Boolean
        get() = requirePrefs().getBoolean(KEY_ADB_PAIRED, DEFAULT_ADB_PAIRED)
        set(value) {
            requirePrefs().edit().putBoolean(KEY_ADB_PAIRED, value).apply()
        }

    var adbManualPort: Int
        get() = requirePrefs().getInt(KEY_ADB_MANUAL_PORT, DEFAULT_ADB_MANUAL_PORT)
        set(value) {
            requirePrefs().edit().putInt(KEY_ADB_MANUAL_PORT, value.coerceIn(0, 65535)).apply()
        }

    var adbLastHost: String
        get() = requirePrefs().getString(KEY_ADB_LAST_HOST, DEFAULT_ADB_LAST_HOST).orEmpty()
        set(value) {
            requirePrefs().edit().putString(KEY_ADB_LAST_HOST, value.trim()).apply()
        }

    var adbLastPort: Int
        get() = requirePrefs().getInt(KEY_ADB_LAST_PORT, DEFAULT_ADB_LAST_PORT)
        set(value) {
            requirePrefs().edit().putInt(KEY_ADB_LAST_PORT, value.coerceIn(0, 65535)).apply()
        }
}
