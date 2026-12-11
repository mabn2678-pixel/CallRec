// app/src/test/java/com/mohammed/callrec/storage/StorageCryptoAndServiceUnitTest.kt
package com.mohammed.callrec.storage

import com.mohammed.callrec.crypto.RecordingCipher
import com.mohammed.callrec.data.RecordingDao
import com.mohammed.callrec.data.RecordingEntity
import com.mohammed.callrec.data.RecordingRepository
import com.mohammed.callrec.media.M4aTrimmer
import com.mohammed.callrec.recording.RecordingService
import com.mohammed.callrec.recovery.OrphanRecovery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class StorageCryptoAndServiceUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun generateTestAes256Key(): SecretKey {
        val generator = KeyGenerator.getInstance("AES")
        generator.init(256)
        return generator.generateKey()
    }

    @Test
    fun recordingCipher_encryptsMultiChunkFile_deletesPlaintext_andRoundTripsCleanly() {
        val key = generateTestAes256Key()
        val recordingsDir = tempFolder.newFolder("recordings")
        val cacheDir = tempFolder.newFolder("cache")

        val plainFile = File(recordingsDir, "call-1700000000000.m4a")
        // أكبر من 64 كيلوبايت لاختبار التشفير وفك التشفير المتدفق متعدد المقاطع
        val payload = ByteArray(150_000) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        plainFile.writeBytes(payload)

        val encryptedFile = RecordingCipher.encryptFileWithKey(plainFile, key)

        assertTrue(encryptedFile.exists())
        assertEquals("call-1700000000000.m4a.enc", encryptedFile.name)
        assertFalse("يجب حذف الملف غير المشفر بعد نجاح التشفير", plainFile.exists())
        assertEquals(payload.size + 12 + 16, encryptedFile.length().toInt())

        val decryptedTemp = RecordingCipher.decryptToTempWithKey(encryptedFile, cacheDir, key)
        assertTrue(decryptedTemp.exists())
        assertArrayEquals(payload, decryptedTemp.readBytes())

        RecordingCipher.secureDeleteTemp(decryptedTemp)
        assertFalse(decryptedTemp.exists())
    }

    @Test
    fun recordingCipher_rejectsTamperedCiphertext_andCleansTempFile() {
        val key = generateTestAes256Key()
        val recordingsDir = tempFolder.newFolder("recordings_tamper")
        val cacheDir = tempFolder.newFolder("cache_tamper")

        val plainFile = File(recordingsDir, "call-tamper.m4a")
        plainFile.writeBytes("Confidential Arabic Call Recording Payload".toByteArray())

        val encryptedFile = RecordingCipher.encryptFileWithKey(plainFile, key)
        val raw = encryptedFile.readBytes()
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0xFF).toByte()
        encryptedFile.writeBytes(raw)

        try {
            RecordingCipher.decryptToTempWithKey(encryptedFile, cacheDir, key)
            fail("يجب رفض الملف المشفر إذا تم العبث بوسم GCM")
        } catch (_: GeneralSecurityException) {
            val decryptedDir = File(cacheDir, "decrypted_recordings")
            val leftovers = decryptedDir.listFiles().orEmpty()
            assertTrue("لا يجوز ترك ملف مؤقت بعد فشل فك التشفير", leftovers.isEmpty())
        }
    }

    @Test
    fun outgoingRingTrimFormula_appliesSafetyMarginAndThreshold() {
        // ملف 45 ثانية، مدة مكالمة فعلية 30 ثانية -> الرنين = 45 - 30 - 2 = 13 ثانية
        assertEquals(13_000L, RecordingService.computeOutgoingRingTrimMs(45.0, 30L))

        // هامش قصير جداً: 33 - 30 - 2 = 1.0 ثانية (ليست > 1 ثانية) -> لا قص
        assertEquals(0L, RecordingService.computeOutgoingRingTrimMs(33.0, 30L))

        // 33.5 - 30 - 2 = 1.5 ثانية (> 1 ثانية) -> قص 1500ms
        assertEquals(1_500L, RecordingService.computeOutgoingRingTrimMs(33.5, 30L))

        // مكالمة لم يُرد عليها -> لا قص
        assertEquals(0L, RecordingService.computeOutgoingRingTrimMs(20.0, 0L))
    }

    @Test
    fun notificationControls_stateMachine_respectsRingingAndManualStopFlag() {
        // 1) Active recording always shows Stop button
        assertTrue(
            RecordingService.shouldShowStopAction(
                isRecording = true,
                callState = com.mohammed.callrec.telephony.CallState.OFFHOOK,
                autoRecordEnabled = false,
                manuallyStoppedThisCall = false
            )
        )
        assertTrue(
            RecordingService.shouldShowStopAction(
                isRecording = true,
                callState = com.mohammed.callrec.telephony.CallState.RINGING,
                autoRecordEnabled = false,
                manuallyStoppedThisCall = false
            )
        )

        // 2) Ringing with autoRecord=true and not stopped shows Stop (to cancel auto-start)
        assertTrue(
            RecordingService.shouldShowStopAction(
                isRecording = false,
                callState = com.mohammed.callrec.telephony.CallState.RINGING,
                autoRecordEnabled = true,
                manuallyStoppedThisCall = false
            )
        )

        // 3) Tapping Stop during ringing flips button to Start and prevents auto-start on answer
        assertFalse(
            RecordingService.shouldShowStopAction(
                isRecording = false,
                callState = com.mohammed.callrec.telephony.CallState.RINGING,
                autoRecordEnabled = true,
                manuallyStoppedThisCall = true
            )
        )
        assertFalse(
            RecordingService.shouldAutoStartOnOffhook(
                autoRecordEnabled = true,
                manuallyStoppedThisCall = true,
                isAlreadyRecording = false
            )
        )

        // 4) Ringing with autoRecord=false shows Start button
        assertFalse(
            RecordingService.shouldShowStopAction(
                isRecording = false,
                callState = com.mohammed.callrec.telephony.CallState.RINGING,
                autoRecordEnabled = false,
                manuallyStoppedThisCall = false
            )
        )

        // 5) Active call without recording always shows Start button
        assertFalse(
            RecordingService.shouldShowStopAction(
                isRecording = false,
                callState = com.mohammed.callrec.telephony.CallState.OFFHOOK,
                autoRecordEnabled = true,
                manuallyStoppedThisCall = true
            )
        )

        // 6) Answering with autoRecord=true and not manually stopped auto-starts unless already recording
        assertTrue(
            RecordingService.shouldAutoStartOnOffhook(
                autoRecordEnabled = true,
                manuallyStoppedThisCall = false,
                isAlreadyRecording = false
            )
        )
        assertFalse(
            RecordingService.shouldAutoStartOnOffhook(
                autoRecordEnabled = true,
                manuallyStoppedThisCall = false,
                isAlreadyRecording = true
            )
        )
    }

    @Test
    fun m4aTrimmer_replaceFileSafely_preservesOriginalOnEmptyReplacement() {
        val dir = tempFolder.newFolder("trim_safe")
        val original = File(dir, "call-1.m4a").apply { writeText("ORIGINAL_AUDIO") }
        val emptyTemp = File(dir, "call-1.m4a.trim").apply { writeBytes(ByteArray(0)) }

        assertFalse(M4aTrimmer.replaceFileSafely(original, emptyTemp))
        assertEquals("ORIGINAL_AUDIO", original.readText())

        val validTemp = File(dir, "call-1.m4a.trim").apply { writeText("TRIMMED_AUDIO") }
        assertTrue(M4aTrimmer.replaceFileSafely(original, validTemp))
        assertEquals("TRIMMED_AUDIO", original.readText())
    }

    @Test
    fun orphanRecovery_extractTimestampFromFilename() {
        val dir = tempFolder.newFolder("orphan_ts")
        val named = File(dir, "call-1735689600000.m4a").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        assertEquals(1735689600000L, OrphanRecovery.extractTimestampMs(named))
    }

    @Test
    fun recordingRepository_deletesFilesFromDisk_andProtectsStarredOnPurge() = runTest {
        val fakeDao = InMemoryRecordingDao()
        val repo = RecordingRepository(fakeDao)
        val dir = tempFolder.newFolder("repo_enc")

        val nowMs = 1_750_000_000_000L
        val oldTimeMs = nowMs - TimeUnit.DAYS.toMillis(40)
        val recentTimeMs = nowMs - TimeUnit.DAYS.toMillis(2)

        val oldUnstarredFile = File(dir, "old_unstarred.m4a.enc").apply { writeText("enc1") }
        val oldStarredFile = File(dir, "old_starred.m4a.enc").apply { writeText("enc2") }
        val recentFile = File(dir, "recent.m4a.enc").apply { writeText("enc3") }

        val id1 = repo.insert(
            RecordingEntity(
                filePath = oldUnstarredFile.absolutePath,
                phoneNumber = "01000000001",
                contactName = "أحمد",
                direction = "INCOMING",
                startedAtMs = oldTimeMs,
                durationSec = 45,
                sizeBytes = 1_000L,
                starred = false
            )
        )
        val id2 = repo.insert(
            RecordingEntity(
                filePath = oldStarredFile.absolutePath,
                phoneNumber = "01000000002",
                contactName = "محمد",
                direction = "OUTGOING",
                startedAtMs = oldTimeMs,
                durationSec = 60,
                sizeBytes = 2_000L,
                starred = true
            )
        )
        val id3 = repo.insert(
            RecordingEntity(
                filePath = recentFile.absolutePath,
                phoneNumber = "01000000003",
                contactName = null,
                direction = "INCOMING",
                startedAtMs = recentTimeMs,
                durationSec = 20,
                sizeBytes = 500L,
                starred = false
            )
        )

        assertEquals(3_500L, repo.totalSizeBytes().first())
        assertEquals(listOf(id3, id2, id1), repo.observeAll().first().map { it.id })

        // حذف التسجيل الأحدث بالمعرّف يجب أن يحذف ملفه من القرص أيضاً
        repo.deleteByIds(listOf(id3))
        assertFalse(recentFile.exists())
        assertEquals(2, repo.observeAll().first().size)

        // تحديث الملاحظات وتبديل النجمة
        repo.updateNotes(id2, "مكالمة مهمة")
        assertEquals("مكالمة مهمة", repo.getById(id2)?.notes)

        // التحقق من حماية التسجيل المميز بنجمة عند التنظيف (أقدم من 30 يوماً)
        val expired = fakeDao.getOlderThan(nowMs - TimeUnit.DAYS.toMillis(30))
        assertEquals(listOf(id1), expired.map { it.id })
        repo.deleteByIds(expired.map { it.id })

        assertFalse(oldUnstarredFile.exists())
        assertTrue("التسجيل المميز بنجمة يجب ألا يُحذف تلقائياً", oldStarredFile.exists())
        assertEquals(listOf(id2), repo.observeAll().first().map { it.id })
    }

    private class InMemoryRecordingDao : RecordingDao {
        private var nextId = 1L
        private val items = MutableStateFlow<List<RecordingEntity>>(emptyList())

        override fun observeAll(): Flow<List<RecordingEntity>> = items.map { list ->
            list.sortedWith(compareByDescending<RecordingEntity> { it.startedAtMs }.thenByDescending { it.id })
        }

        override fun observeLatest(limit: Int): Flow<List<RecordingEntity>> =
            observeAll().map { it.take(limit) }

        override suspend fun insert(recording: RecordingEntity): Long {
            val assignedId = if (recording.id == 0L) nextId++ else recording.id
            val stored = recording.copy(id = assignedId)
            items.value = items.value.filterNot { it.id == assignedId } + stored
            return assignedId
        }

        override suspend fun getById(id: Long): RecordingEntity? = items.value.find { it.id == id }

        override suspend fun getByIds(ids: List<Long>): List<RecordingEntity> =
            items.value.filter { it.id in ids }

        override suspend fun getByFilePath(filePath: String): RecordingEntity? =
            items.value.find { it.filePath == filePath }

        override suspend fun deleteByIds(ids: List<Long>) {
            items.value = items.value.filterNot { it.id in ids }
        }

        override suspend fun toggleStar(id: Long) {
            items.value = items.value.map {
                if (it.id == id) it.copy(starred = !it.starred) else it
            }
        }

        override suspend fun updateNotes(id: Long, notes: String) {
            items.value = items.value.map {
                if (it.id == id) it.copy(notes = notes) else it
            }
        }

        override suspend fun getOlderThan(cutoffMs: Long): List<RecordingEntity> =
            items.value.filter { it.startedAtMs < cutoffMs && !it.starred }.sortedBy { it.startedAtMs }

        override fun totalSizeBytes(): Flow<Long?> = items.map { list ->
            if (list.isEmpty()) null else list.sumOf { it.sizeBytes }
        }
    }
}
