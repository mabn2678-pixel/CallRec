// app/src/main/java/com/mohammed/callrec/crypto/RecordingCipher.kt
package com.mohammed.callrec.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.mohammed.callrec.log.AppLogger
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AES-256-GCM file cipher using `AndroidKeyStore` (`alias = "callrec-recording-key"`).
 *
 * Encrypted file format:
 * - Bytes `0..11` (12 bytes): randomly generated GCM initialization vector (IV).
 * - Remaining bytes: AES-256-GCM ciphertext followed by the 128-bit authentication tag.
 *
 * Keys and IVs are never logged. Streaming chunked crypto ensures large multi-hour recordings
 * never exhaust heap memory while guaranteeing strict GCM authentication tag validation.
 */
object RecordingCipher {

    private const val TAG = "RecordingCipher"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "callrec-recording-key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val STREAM_BUFFER_BYTES = 64 * 1024
    internal const val DECRYPTED_TEMP_DIR = "decrypted_tmp"
    private const val LEGACY_DECRYPTED_TEMP_DIR = "decrypted_recordings"

    private val keyLock = Any()

    /**
     * Encrypts [plain] into `<plain.name>.enc` using the hardware-backed AndroidKeyStore key,
     * and deletes [plain] only after the encrypted file is safely written and finalized.
     */
    fun encryptFile(plain: File): File {
        val secretKey = getOrCreateKey()
        return encryptFileWithKey(plain = plain, secretKey = secretKey)
    }

    /**
     * Decrypts [encrypted] into a temporary `.m4a` file under [cacheDir] for local playback
     * or user-initiated export. Caller MUST call [secureDeleteTemp] once finished.
     */
    fun decryptToTemp(encrypted: File, cacheDir: File): File {
        val secretKey = getOrCreateKey()
        return decryptToTempWithKey(encrypted = encrypted, cacheDir = cacheDir, secretKey = secretKey)
    }

    /**
     * Opens a streaming [CipherInputStream] over [encrypted] without writing any plaintext
     * temporary file to disk. Caller MUST close the returned stream.
     */
    fun openDecryptedInputStream(encrypted: File): InputStream {
        val secretKey = getOrCreateKey()
        return openDecryptedInputStreamWithKey(encrypted = encrypted, secretKey = secretKey)
    }

    /**
     * Securely wipes and removes all leftover decrypted temporary files inside
     * `<cacheDir>/decrypted_tmp` (and legacy `decrypted_recordings`), called automatically
     * on app startup in `CallRecApp.onCreate()`.
     */
    fun clearDecryptedTempDir(cacheDir: File) {
        listOf(
            File(cacheDir, DECRYPTED_TEMP_DIR),
            File(cacheDir, LEGACY_DECRYPTED_TEMP_DIR)
        ).forEach { dir ->
            if (!dir.exists()) return@forEach
            dir.listFiles()?.forEach { child ->
                if (child.isFile) {
                    secureDeleteTemp(child)
                } else {
                    runCatching { child.deleteRecursively() }
                }
            }
            runCatching { dir.delete() }
        }
    }

    internal fun openDecryptedInputStreamWithKey(
        encrypted: File,
        secretKey: SecretKey
    ): InputStream {
        if (!encrypted.exists() || !encrypted.isFile) {
            throw IOException("الملف المشفر غير موجود: ${encrypted.name}")
        }
        val minValidSize = GCM_IV_LENGTH_BYTES + (GCM_TAG_LENGTH_BITS / 8)
        if (encrypted.length() < minValidSize) {
            throw IOException("الملف المشفر قصير جداً أو تالف: ${encrypted.name}")
        }

        val input = BufferedInputStream(FileInputStream(encrypted), STREAM_BUFFER_BYTES)
        return try {
            val iv = ByteArray(GCM_IV_LENGTH_BYTES)
            var ivOffset = 0
            while (ivOffset < GCM_IV_LENGTH_BYTES) {
                val read = input.read(iv, ivOffset, GCM_IV_LENGTH_BYTES - ivOffset)
                if (read < 0) {
                    throw IOException("نهاية غير متوقعة أثناء قراءة الترويسة المشفرة")
                }
                ivOffset += read
            }

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            CipherInputStream(input, cipher)
        } catch (error: Exception) {
            runCatching { input.close() }
            throw error
        }
    }

    /**
     * Overwrites temporary decrypted audio file bytes with zeros before deleting from disk.
     */
    fun secureDeleteTemp(file: File) {
        if (!file.exists()) return
        runCatching {
            val length = file.length()
            if (length > 0L) {
                RandomAccessFile(file, "rw").use { raf ->
                    val zeros = ByteArray(STREAM_BUFFER_BYTES)
                    var remaining = length
                    raf.seek(0L)
                    while (remaining > 0L) {
                        val toWrite = minOf(remaining, zeros.size.toLong()).toInt()
                        raf.write(zeros, 0, toWrite)
                        remaining -= toWrite
                    }
                    runCatching { raf.fd.sync() }
                }
            }
        }.onFailure { error ->
            AppLogger.w(TAG, "تعذر مسح محتوى الملف المؤقت قبل حذفه: ${error.javaClass.simpleName}")
        }
        runCatching {
            if (file.exists() && !file.delete()) {
                AppLogger.w(TAG, "تعذر حذف الملف المؤقت: ${file.name}")
            }
        }
    }

    internal fun encryptFileWithKey(plain: File, secretKey: SecretKey): File {
        if (!plain.exists() || !plain.isFile) {
            throw IOException("الملف المطلوب تشفيره غير موجود: ${plain.name}")
        }

        val parentDir = plain.parentFile
            ?: throw IOException("تعذر تحديد المجلد الأب للملف: ${plain.name}")
        val targetFile = File(parentDir, "${plain.name}.enc")
        val stagingFile = File(parentDir, "${plain.name}.enc.tmp")
        if (stagingFile.exists()) {
            runCatching { stagingFile.delete() }
        }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
            ?: throw IllegalStateException("فشل توليد متجه التهيئة (IV) للتشفير")
        if (iv.size != GCM_IV_LENGTH_BYTES) {
            throw IllegalStateException("طول متجه التهيئة غير متوقع: ${iv.size}")
        }

        try {
            BufferedInputStream(FileInputStream(plain), STREAM_BUFFER_BYTES).use { input ->
                BufferedOutputStream(FileOutputStream(stagingFile), STREAM_BUFFER_BYTES).use { output ->
                    // أول 12 بايت: IV
                    output.write(iv)

                    val readBuffer = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(readBuffer)
                        if (read < 0) break
                        if (read == 0) continue
                        val encryptedChunk = cipher.update(readBuffer, 0, read)
                        if (encryptedChunk != null && encryptedChunk.isNotEmpty()) {
                            output.write(encryptedChunk)
                        }
                    }

                    val finalBlock = cipher.doFinal()
                    if (finalBlock != null && finalBlock.isNotEmpty()) {
                        output.write(finalBlock)
                    }
                    output.flush()
                }
            }

            if (targetFile.exists()) {
                runCatching { targetFile.delete() }
            }
            if (!stagingFile.renameTo(targetFile)) {
                throw IOException("فشل نقل الملف المشفر المؤقت إلى ${targetFile.name}")
            }

            val deleted = plain.delete()
            if (!deleted && plain.exists()) {
                AppLogger.w(TAG, "تم التشفير بنجاح لكن تعذر حذف النسخة غير المشفرة: ${plain.name}")
            }

            AppLogger.i(TAG, "تم تشفير التسجيل بنجاح (${targetFile.name} • ${targetFile.length()} B)")
            return targetFile
        } catch (error: Exception) {
            runCatching { stagingFile.delete() }
            AppLogger.e(TAG, "فشل تشفير الملف ${plain.name}", error)
            throw error
        }
    }

    internal fun decryptToTempWithKey(
        encrypted: File,
        cacheDir: File,
        secretKey: SecretKey
    ): File {
        if (!encrypted.exists() || !encrypted.isFile) {
            throw IOException("الملف المشفر غير موجود: ${encrypted.name}")
        }
        val minValidSize = GCM_IV_LENGTH_BYTES + (GCM_TAG_LENGTH_BITS / 8)
        if (encrypted.length() < minValidSize) {
            throw IOException("الملف المشفر قصير جداً أو تالف: ${encrypted.name}")
        }

        val tempDir = File(cacheDir, DECRYPTED_TEMP_DIR).apply { mkdirs() }
        val tempFile = File.createTempFile("callrec_play_", ".m4a", tempDir)

        try {
            BufferedInputStream(FileInputStream(encrypted), STREAM_BUFFER_BYTES).use { input ->
                val iv = ByteArray(GCM_IV_LENGTH_BYTES)
                var ivOffset = 0
                while (ivOffset < GCM_IV_LENGTH_BYTES) {
                    val read = input.read(iv, ivOffset, GCM_IV_LENGTH_BYTES - ivOffset)
                    if (read < 0) {
                        throw IOException("نهاية غير متوقعة أثناء قراءة الترويسة المشفرة")
                    }
                    ivOffset += read
                }

                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))

                BufferedOutputStream(FileOutputStream(tempFile), STREAM_BUFFER_BYTES).use { output ->
                    val readBuffer = ByteArray(STREAM_BUFFER_BYTES)
                    while (true) {
                        val read = input.read(readBuffer)
                        if (read < 0) break
                        if (read == 0) continue
                        val plainChunk = cipher.update(readBuffer, 0, read)
                        if (plainChunk != null && plainChunk.isNotEmpty()) {
                            output.write(plainChunk)
                        }
                    }

                    // التحقق الصارم من GCM Authentication Tag
                    val finalBlock = cipher.doFinal()
                    if (finalBlock != null && finalBlock.isNotEmpty()) {
                        output.write(finalBlock)
                    }
                    output.flush()
                }
            }
            return tempFile
        } catch (error: Exception) {
            secureDeleteTemp(tempFile)
            AppLogger.e(TAG, "فشل فك تشفير الملف ${encrypted.name}", error)
            throw error
        }
    }

    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            return existing
        }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()

        keyGenerator.init(spec)
        val created = keyGenerator.generateKey()
        AppLogger.i(TAG, "تم إنشاء مفتاح التشفير داخل AndroidKeyStore بنجاح")
        created
    }
}
