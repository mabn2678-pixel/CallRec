// app/src/main/java/com/mohammed/callrec/adb/AdbBootReceiver.kt
package com.mohammed.callrec.adb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.shell.ShellBinderBridge

/**
 * Listens for device reboot (`ACTION_BOOT_COMPLETED`) and notifies the user that the standalone
 * UID-2000 shell daemon needs to be started again once Wireless Debugging is ready.
 */
class AdbBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        AppLogger.i(TAG, "استلام حدث النظام ($action) — فحص حالة خدمة الشيل")
        if (!ShellBinderBridge.isAlive()) {
            val message = if (action == Intent.ACTION_BOOT_COMPLETED) {
                "تمت إعادة تشغيل الجهاز. خدمة تسجيل المكالمات تحتاج إعادة تفعيل لمرة واحدة عبر CallRec."
            } else {
                "تم تحديث CallRec. افتح التطبيق لإعادة تفعيل خدمة التسجيل."
            }
            AdbNotifier.showDown(context = context.applicationContext, reason = message)
        }
    }

    companion object {
        private const val TAG = "AdbBootReceiver"
    }
}
