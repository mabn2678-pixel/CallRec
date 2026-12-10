// app/src/main/java/com/mohammed/callrec/telephony/CallStateReceiver.kt
package com.mohammed.callrec.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.recording.RecordingService
import com.mohammed.callrec.settings.AppSettings

/**
 * Receives `android.intent.action.PHONE_STATE`, resolves call direction (`RINGING -> OFFHOOK` =
 * incoming, `IDLE -> OFFHOOK` = outgoing), deduplicates Android's dual phone-state broadcasts,
 * and starts/stops [RecordingService] when [AppSettings.autoRecord] is enabled.
 */
class CallStateReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

        val stateExtra = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val newState = when (stateExtra) {
            TelephonyManager.EXTRA_STATE_RINGING -> CallState.RINGING
            TelephonyManager.EXTRA_STATE_OFFHOOK -> CallState.OFFHOOK
            TelephonyManager.EXTRA_STATE_IDLE -> CallState.IDLE
            else -> return
        }

        @Suppress("DEPRECATION")
        val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)?.trim().orEmpty()
        val nowMs = System.currentTimeMillis()

        val previous = LastNumberStore.snapshot()
        val prevState = previous.lastState

        // أندرويد يرسل بث PHONE_STATE مرتين (مرة بدون رقم ومرة بالرقم): نحدّث الرقم دون إعادة تشغيل التسجيل
        if (newState == prevState) {
            if (incomingNumber.isNotEmpty() && incomingNumber != previous.number) {
                LastNumberStore.updateNumberIfPresent(incomingNumber)
                CallEventStore.add("تم تحديث رقم المكالمة في حالة ${stateArabic(newState)}")
            } else {
                CallEventStore.add("تحديث حالة المكالمة: ${stateArabic(newState)}")
            }
            return
        }

        when (newState) {
            CallState.RINGING -> {
                LastNumberStore.updateState(
                    newState = CallState.RINGING,
                    number = incomingNumber,
                    direction = CallDirection.INCOMING,
                    startedAtMs = nowMs
                )
                CallEventStore.add("رنين مكالمة واردة")
                AppLogger.i(TAG, "تغيير حالة الهاتف: RINGING (مكالمة واردة)")
            }

            CallState.OFFHOOK -> {
                val direction = when (prevState) {
                    CallState.RINGING -> CallDirection.INCOMING
                    CallState.IDLE -> CallDirection.OUTGOING
                    CallState.OFFHOOK -> previous.direction
                }
                val updated = LastNumberStore.updateState(
                    newState = CallState.OFFHOOK,
                    number = incomingNumber.ifEmpty { if (prevState == CallState.IDLE) "" else previous.number },
                    direction = direction,
                    startedAtMs = nowMs
                )
                CallEventStore.add("بدء مكالمة (${direction.arabicLabel})")
                AppLogger.i(TAG, "تغيير حالة الهاتف: $prevState -> OFFHOOK (الاتجاه=${direction.name})")

                if (AppSettings.autoRecord) {
                    RecordingService.startRecording(
                        context = context.applicationContext,
                        phoneNumber = updated.number,
                        direction = direction,
                        startedAtMs = nowMs
                    )
                } else {
                    CallEventStore.add("التسجيل التلقائي متوقف من الإعدادات")
                    AppLogger.i(TAG, "تجاهل بدء التسجيل: autoRecord=false")
                }
            }

            CallState.IDLE -> {
                val wasOffhook = prevState == CallState.OFFHOOK
                LastNumberStore.updateState(newState = CallState.IDLE)
                CallEventStore.add(if (wasOffhook) "انتهاء المكالمة" else "إلغاء/فوات الرنين")
                AppLogger.i(TAG, "تغيير حالة الهاتف: $prevState -> IDLE")

                if (AppSettings.autoRecord && wasOffhook) {
                    RecordingService.stopRecording(context.applicationContext)
                }
            }
        }
    }

    private fun stateArabic(state: CallState): String = when (state) {
        CallState.IDLE -> "خامل (IDLE)"
        CallState.RINGING -> "رنين (RINGING)"
        CallState.OFFHOOK -> "مكالمة نشطة (OFFHOOK)"
    }

    companion object {
        private const val TAG = "CallStateReceiver"
    }
}
