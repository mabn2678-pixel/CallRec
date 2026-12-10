// app/src/main/java/com/mohammed/callrec/recovery/OrphanRecovery.kt
package com.mohammed.callrec.recovery

import android.content.Context
import com.mohammed.callrec.capture.CaptureBackend
import com.mohammed.callrec.crypto.RecordingCipher
import com.mohammed.callrec.data.RecordingEntity
import com.mohammed.callrec.data.RecordingRepository
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.media.M4aTrimmer
import com.mohammed.callrec.telephony.CallDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class OrphanRecoveryReport(
    val scannedCount: Int,
    val recoveredCount: Int,
    val corruptedCount: Int
)

/**
 * Startup recovery scanner for unencrypted `.m4a` files left behind in `<filesDir>/recordings/`
 * when the app process is killed mid-call.
 *
 * - Valid M4A files (readable by [android.media.MediaExtractor] with duration > 0): encrypted via
 *   [RecordingCipher] and inserted into [RecordingRepository] titled `"تسجيل مسترجع"`.
 * - Corrupted/unreadable files: detailed diagnostics are logged to [AppLogger] and the files are
 *   NEVER automatically deleted without user consent.
 */
object OrphanRecovery {

    private const val TAG = "OrphanRecovery"
    private const val RECORDINGS_DIR_NAME = "recordings"
    private const val RECOVERED_TITLE = "تسجيل مسترجع"

    suspend fun run(context: Context): OrphanRecoveryReport = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext

        if (CaptureBackend.isCapturing()) {
            AppLogger.i(TAG, "تأجيل فحص التسجيلات المعلّقة لأن هناك تسجيلاً نشطاً حالياً")
            return@withContext OrphanRecoveryReport(0, 0, 0)
        }

        val recordingsDir = File(appContext.filesDir, RECORDINGS_DIR_NAME)
        if (!recordingsDir.exists() || !recordingsDir.isDirectory) {
            return@withContext OrphanRecoveryReport(0, 0, 0)
        }

        val orphanM4aFiles = recordingsDir.listFiles { file ->
            file.isFile &&
                file.name.endsWith(".m4a", ignoreCase = true) &&
                !file.name.startsWith("self_test_", ignoreCase = true)
        }?.sortedBy { it.lastModified() }.orEmpty()

        if (orphanM4aFiles.isEmpty()) {
            return@withContext OrphanRecoveryReport(0, 0, 0)
        }

        AppLogger.i(TAG, "العثور على ${orphanM4aFiles.size} ملف .m4a غير مشفر للفحص والاسترجاع")
        val repository = RecordingRepository.getInstance(appContext)
        var recovered = 0
        var corrupted = 0

        for (file in orphanM4aFiles) {
            val durationMs = M4aTrimmer.readDurationMs(file)
            if (durationMs <= 0L) {
                corrupted++
                AppLogger.w(
                    TAG,
                    "ملف تسجيل غير مكتمل أو تالف (لم يُحذف تلقائياً): الاسم=${file.name} | الحجم=${file.length()} B | المدة المقروءة=${durationMs}ms"
                )
                continue
            }

            try {
                val startedAtMs = extractTimestampMs(file)
                val durationSec = ((durationMs + 500L) / 1_000L).toInt().coerceAtLeast(1)
                val encryptedFile = RecordingCipher.encryptFile(file)

                if (!repository.existsByFilePath(encryptedFile.absolutePath)) {
                    repository.insert(
                        RecordingEntity(
                            filePath = encryptedFile.absolutePath,
                            phoneNumber = null,
                            contactName = RECOVERED_TITLE,
                            direction = CallDirection.UNKNOWN.name,
                            startedAtMs = startedAtMs,
                            durationSec = durationSec,
                            sizeBytes = encryptedFile.length(),
                            starred = false,
                            notes = ""
                        )
                    )
                }

                recovered++
                AppLogger.i(
                    TAG,
                    "تم استرجاع وتشفير تسجيل معلّق بنجاح: ${encryptedFile.name} (المدة=${durationSec}ث، الحجم=${encryptedFile.length()} B)"
                )
            } catch (error: Exception) {
                corrupted++
                AppLogger.e(
                    TAG,
                    "فشل استرجاع أو تشفير الملف ${file.name} (الحجم=${file.length()} B) — تم الإبقاء عليه دون حذف",
                    error
                )
            }
        }

        AppLogger.i(
            TAG,
            "انتهى فحص الاسترجاع: الفحص=${orphanM4aFiles.size} | المسترجع=$recovered | التالف/المتروك=$corrupted"
        )
        OrphanRecoveryReport(
            scannedCount = orphanM4aFiles.size,
            recoveredCount = recovered,
            corruptedCount = corrupted
        )
    }

    internal fun extractTimestampMs(file: File): Long {
        val rawName = file.nameWithoutExtension
        val prefix = "call-"
        if (rawName.startsWith(prefix)) {
            val parsed = rawName.removePrefix(prefix).toLongOrNull()
            if (parsed != null && parsed > 1_000_000_000_000L) {
                return parsed
            }
        }
        return file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
    }
}
