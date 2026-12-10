// app/src/main/java/com/mohammed/callrec/log/CrashLogger.kt
package com.mohammed.callrec.log

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ProcessExitRecord(
    val reasonCode: Int,
    val reasonName: String,
    val arabicLabel: String,
    val status: Int,
    val timestampMillis: Long,
    val formattedTimestamp: String,
    val description: String,
    val isCritical: Boolean
)

/**
 * Captures uncaught JVM exceptions and historical Android 11+ (API 30+) process exit reasons
 * and persists them through [AppLogger].
 */
object CrashLogger {

    private const val TAG = "CrashLogger"
    private const val MAX_EXIT_REASONS = 3
    private const val TIMESTAMP_PATTERN = "yyyy-MM-dd HH:mm:ss"

    private val lock = Any()

    @Volatile
    private var isInstalled: Boolean = false

    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun install() {
        synchronized(lock) {
            if (isInstalled) return
            val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
            previousHandler = defaultHandler

            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    AppLogger.e(
                        tag = TAG,
                        msg = "FATAL UNCAUGHT EXCEPTION on thread [${thread.name}] (id=${thread.id})",
                        throwable = throwable
                    )
                }
                defaultHandler?.uncaughtException(thread, throwable)
            }

            isInstalled = true
            AppLogger.i(TAG, "تم تثبيت معالج الأعطال CrashLogger بنجاح")
        }
    }

    internal fun resetForTesting() {
        synchronized(lock) {
            if (isInstalled) {
                Thread.setDefaultUncaughtExceptionHandler(previousHandler)
                previousHandler = null
                isInstalled = false
            }
        }
    }

    fun logPreviousExitReasons(context: Context) {
        val reasons = getPreviousExitReasons(context)
        if (reasons.isEmpty()) {
            AppLogger.i(TAG, "لا توجد أسباب إغلاق تاريخية سابقة مسجلة من النظام")
            return
        }

        reasons.forEachIndexed { index, record ->
            val summary = buildString {
                append("سبب الإغلاق السابق #${index + 1}: ")
                append("${record.reasonName} (${record.arabicLabel})")
                append(" | status=${record.status}")
                append(" | time=${record.formattedTimestamp}")
                if (record.description.isNotBlank()) {
                    append(" | desc=${record.description}")
                }
            }
            if (record.isCritical) {
                AppLogger.w(TAG, summary)
            } else {
                AppLogger.i(TAG, summary)
            }
        }
    }

    fun getPreviousExitReasons(context: Context): List<ProcessExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return emptyList()
        }

        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return emptyList()

        val exitInfos = runCatching {
            activityManager.getHistoricalProcessExitReasons(
                context.packageName,
                0,
                MAX_EXIT_REASONS
            )
        }.getOrElse { error ->
            AppLogger.e(TAG, "تعذر قراءة أسباب إغلاق العملية من ActivityManager", error)
            emptyList()
        }

        val formatter = SimpleDateFormat(TIMESTAMP_PATTERN, Locale.US)

        return exitInfos.take(MAX_EXIT_REASONS).map { info ->
            val meta = describeExitReason(info.reason)
            ProcessExitRecord(
                reasonCode = info.reason,
                reasonName = meta.constantName,
                arabicLabel = meta.arabicLabel,
                status = info.status,
                timestampMillis = info.timestamp,
                formattedTimestamp = formatter.format(Date(info.timestamp)),
                description = info.description.orEmpty(),
                isCritical = meta.isCritical
            )
        }
    }

    private data class ExitReasonMeta(
        val constantName: String,
        val arabicLabel: String,
        val isCritical: Boolean
    )

    private fun describeExitReason(reason: Int): ExitReasonMeta = when (reason) {
        ApplicationExitInfo.REASON_EXIT_SELF -> ExitReasonMeta(
            constantName = "REASON_EXIT_SELF",
            arabicLabel = "إغلاق ذاتي طبيعي",
            isCritical = false
        )
        ApplicationExitInfo.REASON_SIGNALED -> ExitReasonMeta(
            constantName = "REASON_SIGNALED",
            arabicLabel = "إنهاء بإشارة نظام (Signal)",
            isCritical = true
        )
        ApplicationExitInfo.REASON_LOW_MEMORY -> ExitReasonMeta(
            constantName = "REASON_LOW_MEMORY",
            arabicLabel = "إغلاق بسبب انخفاض الذاكرة (LMK)",
            isCritical = true
        )
        ApplicationExitInfo.REASON_CRASH -> ExitReasonMeta(
            constantName = "REASON_CRASH",
            arabicLabel = "توقف غير متوقع (Java/Kotlin Crash)",
            isCritical = true
        )
        ApplicationExitInfo.REASON_CRASH_NATIVE -> ExitReasonMeta(
            constantName = "REASON_CRASH_NATIVE",
            arabicLabel = "توقف حرج في الطبقة الأصلية (Native Crash)",
            isCritical = true
        )
        ApplicationExitInfo.REASON_ANR -> ExitReasonMeta(
            constantName = "REASON_ANR",
            arabicLabel = "عدم استجابة التطبيق (ANR)",
            isCritical = true
        )
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> ExitReasonMeta(
            constantName = "REASON_INITIALIZATION_FAILURE",
            arabicLabel = "فشل تهيئة العملية",
            isCritical = true
        )
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> ExitReasonMeta(
            constantName = "REASON_PERMISSION_CHANGE",
            arabicLabel = "إعادة تشغيل بعد تغيير الصلاحيات",
            isCritical = false
        )
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> ExitReasonMeta(
            constantName = "REASON_EXCESSIVE_RESOURCE_USAGE",
            arabicLabel = "إيقاف بسبب استهلاك مفرط للموارد",
            isCritical = true
        )
        ApplicationExitInfo.REASON_USER_REQUESTED -> ExitReasonMeta(
            constantName = "REASON_USER_REQUESTED",
            arabicLabel = "إغلاق بطلب من المستخدم",
            isCritical = false
        )
        ApplicationExitInfo.REASON_USER_STOPPED -> ExitReasonMeta(
            constantName = "REASON_USER_STOPPED",
            arabicLabel = "إيقاف قسري من المستخدم",
            isCritical = false
        )
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> ExitReasonMeta(
            constantName = "REASON_DEPENDENCY_DIED",
            arabicLabel = "توقف خدمة أو مزود مرتبط",
            isCritical = true
        )
        ApplicationExitInfo.REASON_OTHER -> ExitReasonMeta(
            constantName = "REASON_OTHER",
            arabicLabel = "سبب آخر من النظام",
            isCritical = false
        )
        ApplicationExitInfo.REASON_FREEZER -> ExitReasonMeta(
            constantName = "REASON_FREEZER",
            arabicLabel = "إنهاء أثناء تجميد العملية",
            isCritical = false
        )
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> ExitReasonMeta(
            constantName = "REASON_PACKAGE_STATE_CHANGE",
            arabicLabel = "تغيير حالة الحزمة",
            isCritical = false
        )
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> ExitReasonMeta(
            constantName = "REASON_PACKAGE_UPDATED",
            arabicLabel = "إعادة تشغيل بعد تحديث التطبيق",
            isCritical = false
        )
        else -> ExitReasonMeta(
            constantName = "REASON_UNKNOWN($reason)",
            arabicLabel = "سبب غير معروف ($reason)",
            isCritical = false
        )
    }
}
