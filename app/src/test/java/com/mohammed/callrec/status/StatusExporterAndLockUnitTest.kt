// app/src/test/java/com/mohammed/callrec/status/StatusExporterAndLockUnitTest.kt
package com.mohammed.callrec.status

import com.mohammed.callrec.crypto.RecordingExporter
import com.mohammed.callrec.security.AppLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusExporterAndLockUnitTest {

    @Test
    fun appStatus_readyWhenAllPermissionsGrantedAndShellAlive() {
        val status = AppStatus(
            missingLabels = emptyList(),
            shellAlive = true,
            shellDetail = "UID 2000",
            adbState = "CONNECTED",
            adbDetail = "متصل",
            adbPaired = true
        )
        assertTrue(status.ready)
        assertFalse(status.connecting)
        assertEquals("", status.problem)
    }

    @Test
    fun appStatus_reportsMissingPermissionsFirst() {
        val status = AppStatus(
            missingLabels = listOf("الميكروفون", "سجل المكالمات"),
            shellAlive = false,
            adbState = "IDLE"
        )
        assertFalse(status.ready)
        assertFalse(status.connecting)
        assertTrue(status.problem.contains("نقص صلاحيات"))
        assertTrue(status.problem.contains("الميكروفون"))
        assertTrue(status.problem.contains("سجل المكالمات"))
    }

    @Test
    fun appStatus_reportsConnectingForConnectingAndPairingStates() {
        val connectingStatus = AppStatus(
            missingLabels = emptyList(),
            shellAlive = false,
            adbState = "CONNECTING"
        )
        assertFalse(connectingStatus.ready)
        assertTrue(connectingStatus.connecting)
        assertTrue(connectingStatus.problem.contains("جاري الربط"))

        val pairingStatus = AppStatus(
            missingLabels = emptyList(),
            shellAlive = false,
            adbState = "PAIRING"
        )
        assertTrue(pairingStatus.connecting)
        assertTrue(pairingStatus.problem.contains("جاري الربط"))
    }

    @Test
    fun appStatus_reportsShellNeedsStartWhenIdleAndDisconnected() {
        val status = AppStatus(
            missingLabels = emptyList(),
            shellAlive = false,
            adbState = "IDLE"
        )
        assertFalse(status.ready)
        assertFalse(status.connecting)
        assertEquals("خدمة الشيل محتاجة تشغيل من شاشة ADB", status.problem)
    }

    @Test
    fun recordingExporter_buildsReadableSafeFilename() {
        val ts = 1_735_689_600_000L
        val fromName = RecordingExporter.buildSuggestedFileName("أحمد / علي: عمل", "01012345678", ts)
        assertTrue(fromName.startsWith("CallRec_أحمد_علي_عمل_"))
        assertTrue(fromName.endsWith(".m4a"))
        assertFalse(fromName.contains("/"))
        assertFalse(fromName.contains(":"))

        val fromPhone = RecordingExporter.buildSuggestedFileName(null, "+20 100 123 4567", ts)
        assertTrue(fromPhone.startsWith("CallRec_+20_100_123_4567_"))
        assertTrue(fromPhone.endsWith(".m4a"))

        val fallback = RecordingExporter.buildSuggestedFileName(null, null, ts)
        assertTrue(fallback.startsWith("CallRec_مكالمة_"))
        assertTrue(fallback.endsWith(".m4a"))
    }

    @Test
    fun appLock_tracksInMemoryUnlockedState() {
        AppLock.lock()
        assertFalse(AppLock.unlocked.value)
        AppLock.markUnlocked()
        assertTrue(AppLock.unlocked.value)
        AppLock.lock()
        assertFalse(AppLock.unlocked.value)
    }
}
