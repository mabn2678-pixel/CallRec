// app/src/main/java/com/mohammed/callrec/adb/PairingNotifier.kt
package com.mohammed.callrec.adb

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.permissions.AppPermission

/**
 * Displays an interactive notification with [RemoteInput] so the user can manually enter
 * the 6-digit Wireless Debugging pairing code directly from Android Developer Options
 * without needing NotificationListener access.
 */
object PairingNotifier {

    private const val TAG = "PairingNotifier"

    const val ACTION_PAIR_CODE: String = "com.mohammed.callrec.adb.ACTION_PAIR_CODE"
    const val KEY_PAIR_CODE: String = "callrec_pair_code"

    private const val REQUEST_CODE_PAIR_INPUT: Int = 4110

    fun show(context: Context) {
        AdbNotifier.ensureChannels(context)

        if (!AppPermission.POST_NOTIFICATIONS.isGranted(context)) {
            AppLogger.w(TAG, "لا يمكن عرض إشعار كود الاقتران — صلاحية POST_NOTIFICATIONS غير ممنوحة")
            return
        }

        val remoteInput = RemoteInput.Builder(KEY_PAIR_CODE)
            .setLabel("أدخل كود الاقتران المكون من 6 أرقام")
            .build()

        val receiverIntent = Intent(context, PairingCodeReceiver::class.java).apply {
            action = ACTION_PAIR_CODE
        }

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_PAIR_INPUT,
            receiverIntent,
            flags
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "إدخال كود الاقتران",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val notification = NotificationCompat.Builder(context, AdbNotifier.CHANNEL_PAIRING)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("جاهز للاقتران بـ Wireless Debugging")
            .setContentText("افتح «الإقران عبر رمز» ثم اضغط هنا وأدخل الكود المكون من 6 أرقام.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "افتح «تصحيح الأخطاء اللاسلكي ← إقران الجهاز برمز إقران» ثم أدخل الكود المكون من 6 أرقام مباشرة من هذا الإشعار."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setOngoing(true)
            .addAction(replyAction)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                AdbNotifier.NOTIFICATION_ID_PAIR_PROMPT,
                notification
            )
            AppLogger.i(TAG, "تم عرض إشعار RemoteInput لإدخال كود الاقتران (6 أرقام)")
        }.onFailure { error ->
            AppLogger.e(TAG, "فشل عرض إشعار كود الاقتران", error)
        }
    }

    fun cancel(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(AdbNotifier.NOTIFICATION_ID_PAIR_PROMPT)
        }
    }
}
