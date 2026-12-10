// app/src/main/java/com/mohammed/callrec/adb/PairingCodeReceiver.kt
package com.mohammed.callrec.adb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.mohammed.callrec.log.AppLogger

/**
 * Receives the 6-digit Wireless Debugging pairing code submitted via [PairingNotifier] RemoteInput,
 * validates it, and delegates pairing to [AdbController.pair].
 */
class PairingCodeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PairingNotifier.ACTION_PAIR_CODE) return

        val remoteResults = RemoteInput.getResultsFromIntent(intent)
        val rawCode = remoteResults?.getCharSequence(PairingNotifier.KEY_PAIR_CODE)?.toString()?.trim().orEmpty()

        if (!SIX_DIGIT_REGEX.matches(rawCode)) {
            AppLogger.w(TAG, "تم استلام كود اقتران غير صالح (الطول=${rawCode.length})")
            AdbNotifier.showPairResult(
                context = context,
                success = false,
                message = "كود الاقتران غير صالح — يجب إدخال 6 أرقام بالضبط."
            )
            return
        }

        AppLogger.i(TAG, "تم استلام كود اقتران صالح (6 أرقام) عبر الإشعار — جاري تنفيذ الاقتران")
        val pendingResult = goAsync()
        AdbController.pair(
            context = context.applicationContext,
            code = rawCode,
            onFinished = { pendingResult.finish() }
        )
    }

    companion object {
        private const val TAG = "PairingCodeReceiver"
        private val SIX_DIGIT_REGEX = Regex("^\\d{6}$")
    }
}
