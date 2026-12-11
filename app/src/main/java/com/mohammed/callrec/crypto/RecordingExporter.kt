// app/src/main/java/com/mohammed/callrec/crypto/RecordingExporter.kt
package com.mohammed.callrec.crypto

import android.content.Context
import android.net.Uri
import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKey

/**
 * Exports an encrypted `.enc` call recording to a user-selected [Uri] (e.g. via SAF
 * `ActivityResultContracts.CreateDocument("audio/mp4")`).
 *
 * Uses zero-disk streaming decryption via `CipherInputStream` directly into
 * `contentResolver.openOutputStream(targetUri)` so no plaintext temporary file is ever written
 * to device storage, while leaving the original encrypted file untouched.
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
     * Streams decrypted audio directly from [encryptedFile] to [targetUri] without writing any
     * temporary plaintext file to disk and without modifying [encryptedFile].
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

        try {
            val outputStream = context.contentResolver.openOutputStream(targetUri)
                ?: throw IOException("تعذر فتح مسار الحفظ المختار للكتابة.")

            outputStream.use { out ->
                RecordingCipher.openDecryptedInputStream(encryptedFile).use { cipherStream ->
                    copyStream(cipherStream, out)
                }
            }

            AppLogger.i(TAG, "تم تصدير التسجيل بالبث المباشر بنجاح (${encryptedFile.name})")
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
            val msg = if (error.cause is GeneralSecurityException) {
                "تعذر فك تشفير التسجيل أثناء البث (قد يكون الملف تالفاً)."
            } else {
                error.message?.takeIf { it.isNotBlank() }
                    ?: "حدث خطأ أثناء نسخ الملف إلى المكان المختار."
            }
            AppLogger.e(TAG, "فشل التصدير (IOException) لـ ${encryptedFile.name}", error)
            Result.failure(IOException(msg, error))
        } catch (error: Exception) {
            val msg = "فشل تصدير التسجيل: ${error.message ?: error.javaClass.simpleName}"
            AppLogger.e(TAG, "فشل غير متوقع أثناء التصدير لـ ${encryptedFile.name}", error)
            Result.failure(IOException(msg, error))
        }
    }

    internal fun exportStreamingWithKey(
        encryptedFile: File,
        secretKey: SecretKey,
        outputStream: OutputStream
    ) {
        RecordingCipher.openDecryptedInputStreamWithKey(encryptedFile, secretKey).use { cipherStream ->
            copyStream(cipherStream, outputStream)
        }
    }

    private fun copyStream(input: java.io.InputStream, output: OutputStream) {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) {
                output.write(buffer, 0, read)
            }
        }
        output.flush()
    }
}
