// app/src/test/java/com/mohammed/callrec/security/SecurityHardeningUnitTest.kt
package com.mohammed.callrec.security

import android.content.SharedPreferences
import com.mohammed.callrec.adb.AdbController
import com.mohammed.callrec.crypto.RecordingCipher
import com.mohammed.callrec.crypto.RecordingExporter
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.settings.AccentColor
import com.mohammed.callrec.settings.AppLanguage
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.settings.AutoLockTimeout
import com.mohammed.callrec.settings.ThemeMode
import com.mohammed.callrec.shell.RecorderUserService
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.KeyGenerator

class SecurityHardeningUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        AppSettings.resetForTesting()
        AppSettings.initWithPreferences(FakeSharedPreferences())
        AppLock.resetForTesting()
    }

    @After
    fun tearDown() {
        AppLock.resetForTesting()
        AppSettings.resetForTesting()
    }

    // 1) RecorderUserService caller UID enforcement
    @Test
    fun `RecorderUserService allows matching app UID and rejects unauthorized UIDs`() {
        val protectedMethods = listOf(
            "startCapture",
            "startCaptureFormat",
            "stopCapture",
            "destroy",
            "isCapturing",
            "state",
            "lastError",
            "getUid",
            "describe",
            "getPeakLevel",
            "getBytesWritten"
        )

        // Matching UID succeeds for every protected method
        protectedMethods.forEach { method ->
            RecorderUserService.verifyCallerUid(
                callingUid = 10245,
                allowedUid = 10245,
                methodName = method
            )
        }

        // Unauthorized UID throws SecurityException on every protected method
        protectedMethods.forEach { method ->
            try {
                RecorderUserService.verifyCallerUid(
                    callingUid = 10999,
                    allowedUid = 10245,
                    methodName = method
                )
                fail("Expected SecurityException for unauthorized caller on $method")
            } catch (_: SecurityException) {
                // expected
            }
        }
    }

    @Test
    fun `RecorderUserService rejects calls when allowedAppUid is unresolved`() {
        try {
            RecorderUserService.verifyCallerUid(
                callingUid = 10245,
                allowedUid = -1,
                methodName = "state"
            )
            fail("Expected SecurityException when allowedAppUid is -1")
        } catch (_: SecurityException) {
            // expected
        }
    }

    // 2) AdbController apkPath injection validation
    @Test
    fun `AdbController isSafeApkPath accepts valid data app paths and rejects unsafe inputs`() {
        assertTrue(
            AdbController.isSafeApkPath(
                "/data/app/~~xYz123==/com.mohammed.callrec-AbC987==/base.apk"
            )
        )
        assertTrue(AdbController.isSafeApkPath("/data/app/com.mohammed.callrec/base.apk"))

        val unsafePaths = listOf(
            "/sdcard/evil.apk",
            "/data/local/tmp/base.apk",
            "/data/app/com.mohammed.callrec/base.dex",
            "/data/app/com.mohammed.callrec/../evil.apk",
            "/data/app/com.mohammed.callrec/base.apk;id",
            "/data/app/com.mohammed.callrec/base.apk|sh",
            "/data/app/com.mohammed.callrec/base.apk&rm",
            "/data/app/com.mohammed.callrec/\$(id)/base.apk",
            "/data/app/com.mohammed.callrec/`id`/base.apk",
            "/data/app/com.mohammed.callrec/base\n.apk",
            "/data/app/com.mohammed.callrec/'base'.apk",
            "/data/app/com.mohammed.callrec/\"base\".apk"
        )
        unsafePaths.forEach { path ->
            assertFalse("Expected unsafe path to be rejected: $path", AdbController.isSafeApkPath(path))
        }
    }

    // 3) RecordingCipher decrypted_tmp cleanup & RecordingExporter zero-temp-file streaming
    @Test
    fun `RecordingCipher clearDecryptedTempDir wipes decrypted_tmp and streaming export writes no temp files`() {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val secretKey = keyGen.generateKey()

        val workDir = tempFolder.newFolder("recordings")
        val cacheDir = tempFolder.newFolder("cache")
        val plainBytes = ByteArray(128 * 1024) { idx -> (idx * 31 % 251).toByte() }
        val plainFile = File(workDir, "call_sample.m4a").apply { writeBytes(plainBytes) }

        val encryptedFile = RecordingCipher.encryptFileWithKey(plainFile, secretKey)
        assertTrue(encryptedFile.exists())
        assertFalse(plainFile.exists())

        // Playback temp file goes into cacheDir/decrypted_tmp and is wiped by clearDecryptedTempDir
        val tempPlayback = RecordingCipher.decryptToTempWithKey(encryptedFile, cacheDir, secretKey)
        assertEquals(RecordingCipher.DECRYPTED_TEMP_DIR, tempPlayback.parentFile?.name)
        assertArrayEquals(plainBytes, tempPlayback.readBytes())

        RecordingCipher.clearDecryptedTempDir(cacheDir)
        assertFalse(tempPlayback.exists())
        assertFalse(File(cacheDir, RecordingCipher.DECRYPTED_TEMP_DIR).exists())

        // Streaming export decrypts directly into OutputStream without creating ANY file in cacheDir
        val exportOut = ByteArrayOutputStream()
        RecordingExporter.exportStreamingWithKey(encryptedFile, secretKey, exportOut)
        assertArrayEquals(plainBytes, exportOut.toByteArray())
        assertTrue(encryptedFile.exists())
        assertEquals(0, cacheDir.listFiles()?.size ?: 0)
    }

    // 4) AppLogger phone number redaction
    @Test
    fun `AppLogger redact masks 8+ digit numbers keeping last 3 digits while preserving dates and ports`() {
        assertEquals(
            "Incoming call from ***456 on 2026-12-11 port 37319",
            AppLogger.redact("Incoming call from 01012345456 on 2026-12-11 port 37319")
        )
        assertEquals(
            "Dialing ***789 done",
            AppLogger.redact("Dialing +20 101-234-5789 done")
        )
        assertEquals(
            "No phone here: 2026-12-11 192.168.1.5:37319 uid=10245",
            AppLogger.redact("No phone here: 2026-12-11 192.168.1.5:37319 uid=10245")
        )
    }

    // 5) AppLock auto-lock timeout behavior
    @Test
    fun `AppLock enforces IMMEDIATE, THIRTY_SECONDS, and ONE_MINUTE auto-lock timeouts`() {
        var fakeNow = 10_000L
        AppLock.elapsedClockMs = { fakeNow }
        AppSettings.appLockEnabled = true

        // IMMEDIATE locks right when backgrounded (ON_STOP)
        AppSettings.autoLockTimeout = AutoLockTimeout.IMMEDIATE
        AppLock.markUnlocked()
        assertTrue(AppLock.unlocked.value)
        AppLock.onAppBackgrounded()
        assertFalse(AppLock.unlocked.value)

        // THIRTY_SECONDS stays unlocked within 15s, locks after 31s
        AppSettings.autoLockTimeout = AutoLockTimeout.THIRTY_SECONDS
        AppLock.markUnlocked()
        AppLock.onAppBackgrounded()
        assertTrue(AppLock.unlocked.value)
        fakeNow += 15_000L
        AppLock.onAppForegrounded()
        assertTrue(AppLock.unlocked.value)

        AppLock.onAppBackgrounded()
        fakeNow += 31_000L
        AppLock.onAppForegrounded()
        assertFalse(AppLock.unlocked.value)

        // ONE_MINUTE stays unlocked within 40s, locks after 61s
        AppSettings.autoLockTimeout = AutoLockTimeout.ONE_MINUTE
        AppLock.markUnlocked()
        AppLock.onAppBackgrounded()
        fakeNow += 40_000L
        AppLock.onAppForegrounded()
        assertTrue(AppLock.unlocked.value)

        AppLock.onAppBackgrounded()
        fakeNow += 61_000L
        AppLock.onAppForegrounded()
        assertFalse(AppLock.unlocked.value)
    }

    // 6) AppSettings Theme, Accent, Language, and AutoLockTimeout persistence + reactive flows
    @Test
    fun `AppSettings persists and emits themeMode, accentColor, language, and autoLockTimeout`() {
        assertEquals(ThemeMode.SYSTEM, AppSettings.themeModeFlow.value)
        assertEquals(AccentColor.EMERALD, AppSettings.accentColorFlow.value)
        assertEquals(AppLanguage.SYSTEM, AppSettings.languageFlow.value)
        assertEquals(AutoLockTimeout.IMMEDIATE, AppSettings.autoLockTimeoutFlow.value)

        AppSettings.themeMode = ThemeMode.DARK
        AppSettings.accentColor = AccentColor.ROYAL_BLUE
        AppSettings.language = AppLanguage.ENGLISH
        AppSettings.autoLockTimeout = AutoLockTimeout.THIRTY_SECONDS

        assertEquals(ThemeMode.DARK, AppSettings.themeMode)
        assertEquals(ThemeMode.DARK, AppSettings.themeModeFlow.value)
        assertEquals(AccentColor.ROYAL_BLUE, AppSettings.accentColor)
        assertEquals(AccentColor.ROYAL_BLUE, AppSettings.accentColorFlow.value)
        assertEquals(AppLanguage.ENGLISH, AppSettings.language)
        assertEquals(AppLanguage.ENGLISH, AppSettings.languageFlow.value)
        assertEquals(AutoLockTimeout.THIRTY_SECONDS, AppSettings.autoLockTimeout)
        assertEquals(AutoLockTimeout.THIRTY_SECONDS, AppSettings.autoLockTimeoutFlow.value)
    }
}

private class FakeSharedPreferences : SharedPreferences {
    private val map = linkedMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = map.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        map[key] as? MutableSet<String> ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = map.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private val removals = linkedSetOf<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
        override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
        override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
        override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
        override fun remove(key: String?) = apply { if (key != null) removals += key }
        override fun clear() = apply { clearAll = true }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) map.clear()
            removals.forEach { map.remove(it) }
            map.putAll(pending)
        }
    }
}
