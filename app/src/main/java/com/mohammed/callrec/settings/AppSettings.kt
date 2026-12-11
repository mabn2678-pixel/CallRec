// app/src/main/java/com/mohammed/callrec/settings/AppSettings.kt
package com.mohammed.callrec.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT
}

enum class AccentColor {
    EMERALD,
    ROYAL_BLUE,
    INDIGO,
    AMBER
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ARABIC("ar"),
    ENGLISH("en")
}

enum class AutoLockTimeout(val millis: Long) {
    IMMEDIATE(0L),
    THIRTY_SECONDS(30_000L),
    ONE_MINUTE(60_000L)
}

/**
 * Local application preferences persisted in SharedPreferences ("callrec_prefs"),
 * with reactive [StateFlow] streams for live theme, accent, language, and auto-lock updates.
 */
object AppSettings {

    private const val PREFS_NAME = "callrec_prefs"

    private const val KEY_AUTO_RECORD = "auto_record"
    private const val KEY_SAMPLE_RATE = "sample_rate"
    private const val KEY_RETENTION_DAYS = "retention_days"
    private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
    private const val KEY_ALLOW_SCREENSHOTS = "allow_screenshots"
    private const val KEY_AUTO_LOCK_TIMEOUT = "auto_lock_timeout"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_ACCENT_COLOR = "accent_color"
    private const val KEY_LANGUAGE = "app_language"
    private const val KEY_ADB_PAIRED = "adb_paired"
    private const val KEY_ADB_MANUAL_PORT = "adb_manual_port"
    private const val KEY_ADB_LAST_HOST = "adb_last_host"
    private const val KEY_ADB_LAST_PORT = "adb_last_port"

    const val DEFAULT_AUTO_RECORD: Boolean = true
    const val DEFAULT_SAMPLE_RATE: Int = 16000
    const val DEFAULT_RETENTION_DAYS: Int = 0
    const val DEFAULT_APP_LOCK_ENABLED: Boolean = false
    const val DEFAULT_ALLOW_SCREENSHOTS: Boolean = false
    const val DEFAULT_ADB_PAIRED: Boolean = false
    const val DEFAULT_ADB_MANUAL_PORT: Int = 0
    const val DEFAULT_ADB_LAST_HOST: String = ""
    const val DEFAULT_ADB_LAST_PORT: Int = 0

    val DEFAULT_THEME_MODE: ThemeMode = ThemeMode.SYSTEM
    val DEFAULT_ACCENT_COLOR: AccentColor = AccentColor.EMERALD
    val DEFAULT_LANGUAGE: AppLanguage = AppLanguage.SYSTEM
    val DEFAULT_AUTO_LOCK_TIMEOUT: AutoLockTimeout = AutoLockTimeout.IMMEDIATE

    val SAMPLE_RATE_OPTIONS: List<Int> = listOf(8000, 16000, 44100)
    val RETENTION_DAYS_OPTIONS: List<Int> = listOf(0, 7, 30, 90)

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _themeModeFlow = MutableStateFlow(DEFAULT_THEME_MODE)
    val themeModeFlow: StateFlow<ThemeMode> = _themeModeFlow.asStateFlow()

    private val _accentColorFlow = MutableStateFlow(DEFAULT_ACCENT_COLOR)
    val accentColorFlow: StateFlow<AccentColor> = _accentColorFlow.asStateFlow()

    private val _languageFlow = MutableStateFlow(DEFAULT_LANGUAGE)
    val languageFlow: StateFlow<AppLanguage> = _languageFlow.asStateFlow()

    private val _autoLockTimeoutFlow = MutableStateFlow(DEFAULT_AUTO_LOCK_TIMEOUT)
    val autoLockTimeoutFlow: StateFlow<AutoLockTimeout> = _autoLockTimeoutFlow.asStateFlow()

    fun init(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    val sp = context.applicationContext.getSharedPreferences(
                        PREFS_NAME,
                        Context.MODE_PRIVATE
                    )
                    prefs = sp
                    syncFlowsFrom(sp)
                }
            }
        }
    }

    internal fun initWithPreferences(sharedPreferences: SharedPreferences) {
        synchronized(this) {
            prefs = sharedPreferences
            syncFlowsFrom(sharedPreferences)
        }
    }

    internal fun resetForTesting() {
        synchronized(this) {
            prefs?.edit()?.clear()?.commit()
            prefs = null
            _themeModeFlow.value = DEFAULT_THEME_MODE
            _accentColorFlow.value = DEFAULT_ACCENT_COLOR
            _languageFlow.value = DEFAULT_LANGUAGE
            _autoLockTimeoutFlow.value = DEFAULT_AUTO_LOCK_TIMEOUT
        }
    }

    /**
     * Reads the persisted [AppLanguage] directly from [SharedPreferences] so
     * [android.app.Activity.attachBaseContext] can apply it before [init] runs.
     */
    fun readLanguageDirectly(context: Context): AppLanguage {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_LANGUAGE, DEFAULT_LANGUAGE.name)
        return runCatching { AppLanguage.valueOf(raw.orEmpty()) }.getOrDefault(DEFAULT_LANGUAGE)
    }

    private fun syncFlowsFrom(sp: SharedPreferences) {
        _themeModeFlow.value = parseEnum(sp.getString(KEY_THEME_MODE, null), DEFAULT_THEME_MODE)
        _accentColorFlow.value = parseEnum(sp.getString(KEY_ACCENT_COLOR, null), DEFAULT_ACCENT_COLOR)
        _languageFlow.value = parseEnum(sp.getString(KEY_LANGUAGE, null), DEFAULT_LANGUAGE)
        _autoLockTimeoutFlow.value =
            parseEnum(sp.getString(KEY_AUTO_LOCK_TIMEOUT, null), DEFAULT_AUTO_LOCK_TIMEOUT)
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }

    private fun requirePrefs(): SharedPreferences {
        return checkNotNull(prefs) {
            "AppSettings.init(context) must be called before accessing preferences."
        }
    }

    var themeMode: ThemeMode
        get() = parseEnum(requirePrefs().getString(KEY_THEME_MODE, null), DEFAULT_THEME_MODE)
        set(value) {
            requirePrefs().edit().putString(KEY_THEME_MODE, value.name).apply()
            _themeModeFlow.value = value
        }

    var accentColor: AccentColor
        get() = parseEnum(requirePrefs().getString(KEY_ACCENT_COLOR, null), DEFAULT_ACCENT_COLOR)
        set(value) {
            requirePrefs().edit().putString(KEY_ACCENT_COLOR, value.name).apply()
            _accentColorFlow.value = value
        }

    var language: AppLanguage
        get() = parseEnum(requirePrefs().getString(KEY_LANGUAGE, null), DEFAULT_LANGUAGE)
        set(value) {
            requirePrefs().edit().putString(KEY_LANGUAGE, value.name).apply()
            _languageFlow.value = value
        }

    var autoLockTimeout: AutoLockTimeout
        get() = parseEnum(
            requirePrefs().getString(KEY_AUTO_LOCK_TIMEOUT, null),
            DEFAULT_AUTO_LOCK_TIMEOUT
        )
        set(value) {
            requirePrefs().edit().putString(KEY_AUTO_LOCK_TIMEOUT, value.name).apply()
            _autoLockTimeoutFlow.value = value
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
