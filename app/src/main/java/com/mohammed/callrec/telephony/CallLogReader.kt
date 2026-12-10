// app/src/main/java/com/mohammed/callrec/telephony/CallLogReader.kt
package com.mohammed.callrec.telephony

import android.annotation.SuppressLint
import android.content.Context
import android.provider.CallLog
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.permissions.AppPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class CallLogEntry(
    val number: String,
    val durationSeconds: Long,
    val type: Int,
    val dateMs: Long
)

/**
 * Reads the latest system [CallLog.Calls] entry written after a call ends, polling every 500 ms
 * up to [maxWaitMs] so Samsung/Android telephony has time to commit the log row.
 */
object CallLogReader {

    private const val TAG = "CallLogReader"
    private const val POLL_INTERVAL_MS: Long = 500L
    private const val START_TOLERANCE_MS: Long = 15_000L

    @SuppressLint("MissingPermission")
    suspend fun readLatestCallAfter(
        context: Context,
        callStartEpochMs: Long,
        maxWaitMs: Long = 4_500L
    ): CallLogEntry? = withContext(Dispatchers.IO) {
        if (!AppPermission.READ_CALL_LOG.isGranted(context)) {
            AppLogger.w(TAG, "تعذر قراءة سجل المكالمات: صلاحية READ_CALL_LOG غير ممنوحة")
            return@withContext null
        }

        val thresholdMs = (callStartEpochMs - START_TOLERANCE_MS).coerceAtLeast(0L)
        val deadline = System.currentTimeMillis() + maxWaitMs.coerceAtLeast(0L)

        var matched: CallLogEntry? = null
        while (true) {
            val found = queryLatestEntry(context, thresholdMs)
            if (found != null) {
                AppLogger.i(
                    TAG,
                    "تمت قراءة سطر سجل المكالمات بنجاح (المدة=${found.durationSeconds}ث، النوع=${found.type})"
                )
                matched = found
                break
            }

            if (System.currentTimeMillis() >= deadline) {
                AppLogger.w(TAG, "انتهت مهلة انتظار كتابة سجل المكالمات (${maxWaitMs}ms) دون العثور على سطر مطابق")
                break
            }

            delay(POLL_INTERVAL_MS)
        }
        matched
    }

    @SuppressLint("MissingPermission")
    private fun queryLatestEntry(context: Context, minDateMs: Long): CallLogEntry? {
        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.DURATION,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE
        )
        val selection = "${CallLog.Calls.DATE} >= ?"
        val selectionArgs = arrayOf(minDateMs.toString())
        val sortOrder = "${CallLog.Calls.DATE} DESC"

        return runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val numberIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                val durationIdx = cursor.getColumnIndex(CallLog.Calls.DURATION)
                val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)

                CallLogEntry(
                    number = if (numberIdx >= 0) cursor.getString(numberIdx).orEmpty().trim() else "",
                    durationSeconds = if (durationIdx >= 0) cursor.getLong(durationIdx) else 0L,
                    type = if (typeIdx >= 0) cursor.getInt(typeIdx) else CallLog.Calls.INCOMING_TYPE,
                    dateMs = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L
                )
            }
        }.onFailure { error ->
            AppLogger.e(TAG, "خطأ أثناء الاستعلام من CallLog.Calls.CONTENT_URI", error)
        }.getOrNull()
    }
}
