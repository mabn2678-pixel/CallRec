// app/src/test/java/com/mohammed/callrec/settings/AppSettingsAndPermissionsTest.kt
package com.mohammed.callrec.settings

import android.content.SharedPreferences
import android.os.Build
import com.mohammed.callrec.permissions.AppPermission
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppSettingsAndPermissionsTest {

    @Before
    fun setUp() {
        AppSettings.resetForTesting()
        AppSettings.initWithPreferences(InMemorySharedPreferences())
    }

    @After
    fun tearDown() {
        AppSettings.resetForTesting()
    }

    @Test
    fun `app settings return expected default values`() {
        assertTrue(AppSettings.autoRecord)
        assertEquals(16000, AppSettings.sampleRate)
        assertEquals(0, AppSettings.retentionDays)
        assertFalse(AppSettings.appLockEnabled)
        assertFalse(AppSettings.allowScreenshots)
        assertFalse(AppSettings.adbPaired)
        assertEquals(0, AppSettings.adbManualPort)
        assertEquals("", AppSettings.adbLastHost)
        assertEquals(0, AppSettings.adbLastPort)
    }

    @Test
    fun `app settings persist valid changes and sanitize invalid options`() {
        AppSettings.autoRecord = false
        AppSettings.sampleRate = 44100
        AppSettings.retentionDays = 30
        AppSettings.appLockEnabled = true
        AppSettings.allowScreenshots = true
        AppSettings.adbPaired = true
        AppSettings.adbManualPort = 41234
        AppSettings.adbLastHost = "127.0.0.1"
        AppSettings.adbLastPort = 5555

        assertFalse(AppSettings.autoRecord)
        assertEquals(44100, AppSettings.sampleRate)
        assertEquals(30, AppSettings.retentionDays)
        assertTrue(AppSettings.appLockEnabled)
        assertTrue(AppSettings.allowScreenshots)
        assertTrue(AppSettings.adbPaired)
        assertEquals(41234, AppSettings.adbManualPort)
        assertEquals("127.0.0.1", AppSettings.adbLastHost)
        assertEquals(5555, AppSettings.adbLastPort)

        // Invalid sampleRate / retentionDays should fall back to defaults
        AppSettings.sampleRate = 12345
        AppSettings.retentionDays = 14
        assertEquals(16000, AppSettings.sampleRate)
        assertEquals(0, AppSettings.retentionDays)
    }

    @Test
    fun `post notifications permission is required only on API 33 and above`() {
        assertFalse(AppPermission.POST_NOTIFICATIONS.isRequired(apiLevel = Build.VERSION_CODES.S_V2))
        assertTrue(AppPermission.POST_NOTIFICATIONS.isRequired(apiLevel = Build.VERSION_CODES.TIRAMISU))

        assertTrue(AppPermission.RECORD_AUDIO.isRequired(apiLevel = Build.VERSION_CODES.R))
        assertTrue(AppPermission.READ_PHONE_STATE.isRequired(apiLevel = Build.VERSION_CODES.R))
        assertTrue(AppPermission.READ_CALL_LOG.isRequired(apiLevel = Build.VERSION_CODES.R))
        assertTrue(AppPermission.READ_CONTACTS.isRequired(apiLevel = Build.VERSION_CODES.R))

        assertEquals(5, AppPermission.entries.size)
        AppPermission.entries.forEach { permission ->
            assertTrue(permission.label.isNotBlank())
            assertTrue(permission.description.isNotBlank())
        }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues

        override fun getInt(key: String?, defValue: Int): Int =
            (data[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (data[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (data[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = InMemoryEditor(data)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    private class InMemoryEditor(
        private val target: MutableMap<String, Any?>
    ) : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = values
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        override fun remove(key: String?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = null
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearRequested = true
            pending.clear()
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearRequested) {
                target.clear()
            }
            for ((k, v) in pending) {
                if (v == null) target.remove(k) else target[k] = v
            }
        }
    }
}
