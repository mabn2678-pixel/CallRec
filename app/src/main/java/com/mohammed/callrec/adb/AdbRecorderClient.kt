// app/src/main/java/com/mohammed/callrec/adb/AdbRecorderClient.kt
package com.mohammed.callrec.adb

import android.os.ParcelFileDescriptor
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.shell.ShellBinderBridge

/**
 * Direct client for the UID-2000 shell recorder service via [ShellBinderBridge].
 *
 * Intentionally does NOT destroy the remote shell daemon inside [release], because the shell
 * daemon stays alive independently after Wireless ADB is disconnected and Wi-Fi is turned off.
 */
object AdbRecorderClient {

    private const val TAG = "AdbRecorderClient"

    fun isAlive(): Boolean = ShellBinderBridge.isAlive()

    fun isCapturing(): Boolean {
        val svc = ShellBinderBridge.service() ?: return false
        return runCatching { svc.isCapturing() }.getOrElse { error ->
            AppLogger.w(TAG, "تعذر قراءة isCapturing(): ${error.javaClass.simpleName}")
            false
        }
    }

    fun start(
        seconds: Int,
        sampleRate: Int,
        container: String = "m4a",
        descriptor: ParcelFileDescriptor
    ): Boolean {
        val svc = ShellBinderBridge.service()
        if (svc == null) {
            AppLogger.w(TAG, "تعذر بدء التسجيل: خدمة الشيل غير متصلة")
            return false
        }
        return runCatching {
            AppLogger.i(
                TAG,
                "إرسال أمر بدء التسجيل لخدمة الشيل (seconds=$seconds, rate=$sampleRate, container=$container)"
            )
            svc.startCaptureFormat(descriptor, seconds, sampleRate, container)
            true
        }.getOrElse { error ->
            AppLogger.e(TAG, "فشل إرسال أمر بدء التسجيل عبر Shell Binder", error)
            false
        }
    }

    fun stop(): Boolean {
        val svc = ShellBinderBridge.service()
        if (svc == null) {
            AppLogger.w(TAG, "تعذر إيقاف التسجيل: خدمة الشيل غير متصلة")
            return false
        }
        return runCatching {
            svc.stopCapture()
            AppLogger.i(TAG, "تم إرسال أمر إيقاف التسجيل إلى خدمة الشيل")
            true
        }.getOrElse { error ->
            AppLogger.e(TAG, "فشل إرسال أمر إيقاف التسجيل عبر Shell Binder", error)
            false
        }
    }

    fun peakLevel(): Int {
        val svc = ShellBinderBridge.service() ?: return 0
        return runCatching { svc.peakLevel }.getOrDefault(0)
    }

    fun bytesWritten(): Int {
        val svc = ShellBinderBridge.service() ?: return 0
        return runCatching { svc.bytesWritten }.getOrDefault(0)
    }

    fun state(): String {
        val svc = ShellBinderBridge.service() ?: return "DISCONNECTED"
        return runCatching { svc.state().orEmpty().ifBlank { "UNKNOWN" } }.getOrDefault("ERROR")
    }

    fun lastError(): String {
        val svc = ShellBinderBridge.service() ?: return "خدمة الشيل غير متصلة"
        return runCatching { svc.lastError().orEmpty() }.getOrElse { error ->
            "تعذر قراءة lastError: ${error.javaClass.simpleName}"
        }
    }

    fun describe(): String = ShellBinderBridge.describe()

    /**
     * Releases client-side references only — NEVER destroys the UID-2000 shell daemon.
     */
    fun release() {
        AppLogger.i(TAG, "تحرير عميل التسجيل محلياً مع إبقاء خدمة الشيل (UID 2000) قيد التشغيل")
    }
}
