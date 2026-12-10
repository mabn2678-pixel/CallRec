// app/src/main/java/com/mohammed/callrec/capture/CaptureBackend.kt
package com.mohammed.callrec.capture

import android.content.Context
import android.os.ParcelFileDescriptor
import android.provider.Settings
import com.mohammed.callrec.adb.AdbController
import com.mohammed.callrec.adb.AdbRecorderClient
import com.mohammed.callrec.adb.LocalHosts
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.shell.ShellBinderBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SelfTestResult(
    val success: Boolean,
    val state: String,
    val bytesWritten: Int,
    val fileSizeBytes: Long,
    val maxPeakLevel: Int,
    val filePath: String,
    val error: String,
    val summaryArabic: String
)

/**
 * High-level capture coordinator between CallRec app components and the UID-2000 shell recorder.
 *
 * Works seamlessly with Wi-Fi OFF whenever the shell daemon is alive, and automatically waits up to
 * 1,800 ms for the daemon's `pidof` rebirth watcher to re-push its binder after app wakeup.
 */
object CaptureBackend {

    private const val TAG = "CaptureBackend"
    private const val REBIND_WAIT_MS: Long = 1_800L
    private const val SELF_TEST_SECONDS: Int = 10
    private const val SELF_TEST_POLL_MS: Long = 250L

    fun isReady(): Boolean = AdbRecorderClient.isAlive()

    fun isCapturing(): Boolean = AdbRecorderClient.isCapturing()

    suspend fun prepare(context: Context): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext

        if (AdbRecorderClient.isAlive()) {
            return@withContext true
        }

        AppLogger.i(TAG, "البايندر غير متصل لحظياً — انتظار إعادة الربط التلقائي (${REBIND_WAIT_MS}ms)")
        if (ShellBinderBridge.awaitReady(REBIND_WAIT_MS) && AdbRecorderClient.isAlive()) {
            AppLogger.i(TAG, "تم استعادة اتصال Shell Binder تلقائياً")
            return@withContext true
        }

        val hasWifi = LocalHosts.wifiAddresses(appContext).isNotEmpty()
        val wirelessDebugEnabled = isWirelessDebuggingEnabled(appContext)
        if (hasWifi && wirelessDebugEnabled) {
            AppLogger.i(TAG, "الواي فاي وWireless Debugging مفعّلان — محاولة AdbController.ensureReady")
            AdbController.ensureReady(appContext, isManual = false)
            return@withContext AdbRecorderClient.isAlive()
        }

        AppLogger.w(
            TAG,
            "تعذر تجهيز التسجيل: الشيل غير متصل (wifi=$hasWifi, adb_wifi_enabled=$wirelessDebugEnabled)"
        )
        false
    }

    suspend fun start(
        context: Context,
        descriptor: ParcelFileDescriptor,
        seconds: Int,
        sampleRate: Int,
        container: String = "m4a"
    ): Boolean = withContext(Dispatchers.IO) {
        if (!prepare(context)) {
            AppLogger.w(TAG, "فشل بدء التسجيل: CaptureBackend غير جاهز")
            return@withContext false
        }
        AdbRecorderClient.start(
            seconds = seconds,
            sampleRate = sampleRate,
            container = container,
            descriptor = descriptor
        )
    }

    suspend fun stop(context: Context): Int = withContext(Dispatchers.IO) {
        if (!AdbRecorderClient.isAlive()) {
            return@withContext 0
        }
        AdbRecorderClient.stop()
        // مهلة قصيرة للسماح لـ MediaMuxer بكتابة آخر إطارات M4A وإغلاق الملف بنظافة
        delay(250L)
        AdbRecorderClient.bytesWritten()
    }

    /**
     * Temporary 10-second diagnostic self-test recording into `<filesDir>/recordings/self_test_*.m4a`
     * to verify two-way VOICE_CALL audio capture on Galaxy S20 FE with Wi-Fi OFF.
     */
    suspend fun runSelfTest(
        context: Context,
        durationSeconds: Int = SELF_TEST_SECONDS
    ): SelfTestResult = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val recordingsDir = File(appContext.filesDir, "recordings").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(recordingsDir, "self_test_$stamp.m4a")

        AppLogger.i(TAG, "بدء اختبار التسجيل الذاتي (${durationSeconds}s) في ${outFile.name}")

        if (!prepare(appContext)) {
            val err = "خدمة الشيل غير متصلة — فعّل خدمة الشيل مرة واحدة عبر Wireless Debugging ثم أعد الاختبار."
            AppLogger.w(TAG, "فشل اختبار التسجيل الذاتي: $err")
            return@withContext SelfTestResult(
                success = false,
                state = "DISCONNECTED",
                bytesWritten = 0,
                fileSizeBytes = 0L,
                maxPeakLevel = 0,
                filePath = outFile.absolutePath,
                error = err,
                summaryArabic = err
            )
        }

        val sampleRate = AppSettings.sampleRate
        val pfd = runCatching {
            ParcelFileDescriptor.open(
                outFile,
                ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE or
                    ParcelFileDescriptor.MODE_READ_WRITE
            )
        }.getOrElse { error ->
            val err = "تعذر فتح ملف الاختبار: ${error.message ?: error.javaClass.simpleName}"
            AppLogger.e(TAG, err, error)
            return@withContext SelfTestResult(
                success = false,
                state = "ERROR",
                bytesWritten = 0,
                fileSizeBytes = 0L,
                maxPeakLevel = 0,
                filePath = outFile.absolutePath,
                error = err,
                summaryArabic = err
            )
        }

        var maxPeak = 0
        var started = false

        try {
            started = AdbRecorderClient.start(
                seconds = durationSeconds,
                sampleRate = sampleRate,
                container = "m4a",
                descriptor = pfd
            )
        } finally {
            // نغلق النسخة المحلية من PFD بعد تسليمها عبر Binder (الخدمة نسختها عبر dup())
            runCatching { pfd.close() }
        }

        if (!started) {
            val err = AdbRecorderClient.lastError().ifBlank { "تعذر بدء التسجيل في خدمة الشيل" }
            return@withContext SelfTestResult(
                success = false,
                state = AdbRecorderClient.state(),
                bytesWritten = 0,
                fileSizeBytes = outFile.length(),
                maxPeakLevel = 0,
                filePath = outFile.absolutePath,
                error = err,
                summaryArabic = "فشل بدء الاختبار: $err"
            )
        }

        val deadline = System.currentTimeMillis() + (durationSeconds * 1_000L) + 1_200L
        while (System.currentTimeMillis() < deadline) {
            delay(SELF_TEST_POLL_MS)
            val peak = AdbRecorderClient.peakLevel()
            if (peak > maxPeak) maxPeak = peak
            val st = AdbRecorderClient.state()
            if (st == "ERROR" || (!AdbRecorderClient.isCapturing() && System.currentTimeMillis() > deadline - 2_000L)) {
                break
            }
        }

        val bytes = stop(appContext)
        val finalState = AdbRecorderClient.state()
        val finalErr = AdbRecorderClient.lastError()
        val fileSize = if (outFile.exists()) outFile.length() else 0L
        val success = finalErr.isBlank() && (bytes > 0 || fileSize > 0L)

        val summary = if (success) {
            "نجح الاختبار (${durationSeconds}ث) • الحالة: $finalState • البايتات: $bytes (حجم الملف: $fileSize B) • أعلى مستوى صوت (Peak): $maxPeak"
        } else {
            "فشل الاختبار • الحالة: $finalState • البايتات: $bytes • Peak: $maxPeak • الخطأ: ${finalErr.ifBlank { "لم تُكتب بيانات صوتية" }}"
        }

        AppLogger.i(TAG, "نتيجة اختبار التسجيل الذاتي: $summary")
        SelfTestResult(
            success = success,
            state = finalState,
            bytesWritten = bytes,
            fileSizeBytes = fileSize,
            maxPeakLevel = maxPeak,
            filePath = outFile.absolutePath,
            error = finalErr,
            summaryArabic = summary
        )
    }

    private fun isWirelessDebuggingEnabled(context: Context): Boolean {
        return runCatching {
            Settings.Global.getInt(context.contentResolver, "adb_wifi_enabled", 0) == 1
        }.getOrDefault(false)
    }
}
