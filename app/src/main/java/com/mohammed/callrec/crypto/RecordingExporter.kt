// app/src/main/java/com/mohammed/callrec/crypto/RecordingExporter.kt
package com.mohammed.callrec.crypto

import android.content.Context
import android.net.Uri
import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.security.GeneralSecurityException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Exports an encrypted `.enc` call recording to a user-selected [Uri] (e.g. via SAF
 * `ActivityResultContracts.CreateDocument("audio/mp4")`).
 *
 * Decrypts into an authenticated temporary file, streams the plaintext M4A into the target URI
 * without touching the original encrypted file, and securely wipes the temp file in `finally`.
 */
object RecordingExporter {

    private const val TAG = "RecordingExporter"
    private const val COPY_BUFFER_BYTES = 64 * 1024

    /**
     * Builds a readable default export filename such as `CallRec_أحمد_2026-12-10_15-30.m4a`.
     */
    fun buildSuggestedFileName(
        contactName: String?,
        phoneNumber: String?,
        startedAtMs: Long
    ): String {
        val rawLabel = contactName?.takeIf { it.isNotBlank() }
            ?: phoneNumber?.takeIf { it.isNotBlank() }
            ?: "مكالمة"
        val safeLabel = rawLabel
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .take(32)
            .ifBlank { "مكالمة" }
        val formattedDate = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(startedAtMs))
        return "CallRec_${safeLabel}_${formattedDate}.m4a"
    }

    /**
     * Exports [encryptedFile] to [targetUri] without modifying or deleting [encryptedFile].
     * Any temporary decrypted file is guaranteed to be securely wiped in `finally`.
     */
    suspend fun exportToUri(
        context: Context,
        encryptedFile: File,
        targetUri: Uri
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!encryptedFile.exists() || !encryptedFile.isFile) {
            val msg = "ملف التسجيل الأصلي غير موجود على الجهاز."
            AppLogger.w(TAG, "فشل التصدير: $msg (${encryptedFile.name})")
            return@withContext Result.failure(IOException(msg))
        }

        var decryptedTemp: File? = null
        try {
            decryptedTemp = RecordingCipher.decryptToTemp(
                encrypted = encryptedFile,
                cacheDir = context.cacheDir
            )

            val outputStream = context.contentResolver.openOutputStream(targetUri)
                ?: throw IOException("تعذر فتح مسار الحفظ المختار للكتابة.")

            outputStream.use { out ->
                BufferedInputStream(FileInputStream(decryptedTemp), COPY_BUFFER_BYTES).use { input ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) {
                            out.write(buffer, 0, read)
                        }
                    }
                    out.flush()
                }
            }

            AppLogger.i(TAG, "تم تصدير التسجيل بنجاح (${encryptedFile.name})")
            Result.success(Unit)
        } catch (error: GeneralSecurityException) {
            val msg = "تعذر فك تشفير التسجيل قبل التصدير (قد يكون الملف تالفاً)."
            AppLogger.e(TAG, "فشل التصدير (خطأ تشفير) لـ ${encryptedFile.name}", error)
            Result.failure(IOException(msg, error))
        } catch (error: SecurityException) {
            val msg = "لا توجد صلاحية للكتابة في المجلد المختار. اختر مجلداً آخر وحاول مجدداً."
            AppLogger.e(TAG, "فشل التصدير (SecurityException) لـ ${encryptedFile.name}", error)
            Result.failure(IOException(msg, error))
        } catch (error: FileNotFoundException) {
            val msg = "تعذر العثور على الملف الهدف أو إنشاؤه في المكان المختار."
            AppLogger.e(TAG, "فشل التصدير (FileNotFoundException) لـ ${encryptedFile.name}", error)
            Result.failure(IOException(msg, error))
        } catch (error: IOException) {
            val msg = error.message?.takeIf { it.isNotBlank() }
                ?: "حدث خطأ أثناء نسخ الملف إلى المكان المختار."
            AppLogger.e(TAG, "فشل التصدير (IOException) لـ ${encryptedFile.name}", error)
            Result.failure(IOException(msg, error))
        } catch (error: Exception) {
            val msg = "فشل تصدير التسجيل: ${error.message ?: error.javaClass.simpleName}"
            AppLogger.e(TAG, "فشل غير متوقع أثناء التصدير لـ ${encryptedFile.name}", error)
            Result.failure(IOException(msg, error))
        } finally {
            decryptedTemp?.let { temp ->
                RecordingCipher.secureDeleteTemp(temp)
            }
        }
    }
}
