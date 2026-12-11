// app/src/main/java/com/mohammed/callrec/telephony/CallStateReceiver.kt
package com.mohammed.callrec.telephony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.recording.RecordingService

/**
 * Receives `android.intent.action.PHONE_STATE`, resolves call direction (`RINGING -> OFFHOOK` =
 * incoming, `IDLE -> OFFHOOK` = outgoing), deduplicates Android's dual phone-state broadcasts,
 * and forwards ringing, offhook, number updates, and idle transitions to [RecordingService] so
 * interactive Start/Stop Recording notification controls are available for every call.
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
        val appContext = context.applicationContext

        val previous = LastNumberStore.snapshot()
        val prevState = previous.lastState

        // أندرويد يرسل بث PHONE_STATE مرتين (مرة بدون رقم ومرة بالرقم): نحدّث الرقم والإشعار دون إعادة تشغيل التسجيل
        if (newState == prevState) {
            if (incomingNumber.isNotEmpty() && incomingNumber != previous.number) {
                LastNumberStore.updateNumberIfPresent(incomingNumber)
                CallEventStore.add("تم تحديث رقم المكالمة في حالة ${stateArabic(newState)}")
                if (newState == CallState.RINGING || newState == CallState.OFFHOOK) {
                    RecordingService.updateCallNumber(appContext, incomingNumber)
                }
            } else {
                CallEventStore.add("تحديث حالة المكالمة: ${stateArabic(newState)}")
            }
            return
        }

        when (newState) {
            CallState.RINGING -> {
                val updated = LastNumberStore.updateState(
                    newState = CallState.RINGING,
                    number = incomingNumber,
                    direction = CallDirection.INCOMING,
                    startedAtMs = nowMs
                )
                CallEventStore.add("رنين مكالمة واردة")
                AppLogger.i(TAG, "تغيير حالة الهاتف: RINGING (مكالمة واردة)")
                RecordingService.onCallRinging(
                    context = appContext,
                    phoneNumber = updated.number,
                    startedAtMs = nowMs
                )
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

                RecordingService.onCallOffhook(
                    context = appContext,
                    phoneNumber = updated.number,
                    direction = direction,
                    startedAtMs = nowMs
                )
            }

            CallState.IDLE -> {
                val wasOffhook = prevState == CallState.OFFHOOK
                LastNumberStore.updateState(newState = CallState.IDLE)
                CallEventStore.add(if (wasOffhook) "انتهاء المكالمة" else "إلغاء/فوات الرنين")
                AppLogger.i(TAG, "تغيير حالة الهاتف: $prevState -> IDLE")

                RecordingService.onCallEnded(appContext)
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
