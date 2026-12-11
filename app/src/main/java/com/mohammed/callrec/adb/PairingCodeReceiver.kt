// app/src/main/java/com/mohammed/callrec/adb/PairingCodeReceiver.kt
package com.mohammed.callrec.adb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives the 6-digit Wireless Debugging pairing code submitted via [PairingNotifier] RemoteInput.
 *
 * Returns from [onReceive] IMMEDIATELY (without `goAsync()` or blocking work) and dispatches
 * pairing to [AdbController.pair] on an independent background Coroutine so `REASON_ANR` can
 * never occur on `ACTION_PAIR_CODE`.
 */
class PairingCodeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PairingNotifier.ACTION_PAIR_CODE) return

        val appContext = context.applicationContext
        val remoteResults = RemoteInput.getResultsFromIntent(intent)
        val rawCode = remoteResults
            ?.getCharSequence(PairingNotifier.KEY_PAIR_CODE)
            ?.toString()
            ?.trim()
            .orEmpty()

        if (!SIX_DIGIT_REGEX.matches(rawCode)) {
            receiverScope.launch {
                AppLogger.w(TAG, "تم استلام كود اقتران غير صالح (الطول=${rawCode.length})")
                AdbNotifier.showPairResult(
                    context = appContext,
                    success = false,
                    message = "كود الاقتران غير صالح — يجب إدخال 6 أرقام بالضبط."
                )
            }
            return
        }

        // إطلاق الاقتران في Coroutine مستقل والرجوع من onReceive فوراً بدون goAsync لمنع أي ANR
        receiverScope.launch {
            AppLogger.i(TAG, "تم استلام كود اقتران صالح (6 أرقام) عبر الإشعار — جاري تنفيذ الاقتران في الخلفية")
            AdbController.pair(
                context = appContext,
                code = rawCode
            )
        }
    }

    companion object {
        private const val TAG = "PairingCodeReceiver"
        private val SIX_DIGIT_REGEX = Regex("^\\d{6}$")
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
