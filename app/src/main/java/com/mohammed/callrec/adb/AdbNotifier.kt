// app/src/main/java/com/mohammed/callrec/adb/AdbNotifier.kt
package com.mohammed.callrec.adb

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mohammed.callrec.MainActivity
import com.mohammed.callrec.R
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.permissions.AppPermission

/**
 * Manages local notification channels and status notifications for Wireless ADB pairing
 * and Shell Binder service health alerts.
 */
object AdbNotifier {

    private const val TAG = "AdbNotifier"

    const val CHANNEL_PAIRING: String = "callrec_adb_pairing"
    const val CHANNEL_STATUS: String = "callrec_adb_status"

    const val NOTIFICATION_ID_PAIR_PROMPT: Int = 4101
    const val NOTIFICATION_ID_PAIR_RESULT: Int = 4102
    const val NOTIFICATION_ID_SHELL_DOWN: Int = 4103

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val pairingChannel = NotificationChannel(
            CHANNEL_PAIRING,
            "اقتران Wireless ADB المحلي",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعارات إدخال كود الاقتران ونتيجة الربط المحلي بـ Wireless Debugging."
            enableVibration(true)
        }

        val statusChannel = NotificationChannel(
            CHANNEL_STATUS,
            "حالة خدمة التسجيل (Shell)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "تنبيهات توقف خدمة التسجيل الخلفية بعد إعادة تشغيل الجهاز."
            enableVibration(true)
        }

        manager.createNotificationChannel(pairingChannel)
        manager.createNotificationChannel(statusChannel)
    }

    fun showPairResult(context: Context, success: Boolean, message: String) {
        ensureChannels(context)
        val notifier = NotificationManagerCompat.from(context)
        // إغلاق إشعار إدخال الكود بمجرد وصول النتيجة
        notifier.cancel(NOTIFICATION_ID_PAIR_PROMPT)

        if (!AppPermission.POST_NOTIFICATIONS.isGranted(context)) {
            AppLogger.w(TAG, "تعذر عرض إشعار نتيجة الاقتران — صلاحية POST_NOTIFICATIONS غير ممنوحة")
            return
        }

        val title = if (success) "تم الاقتران بـ Wireless ADB بنجاح" else "فشل الاقتران بـ Wireless ADB"
        val notification = NotificationCompat.Builder(context, CHANNEL_PAIRING)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(context))
            .build()

        runCatching {
            notifier.notify(NOTIFICATION_ID_PAIR_RESULT, notification)
        }.onFailure { error ->
            AppLogger.e(TAG, "فشل إظهار إشعار نتيجة الاقتران", error)
        }
    }

    fun showDown(context: Context, reason: String? = null) {
        ensureChannels(context)
        if (!AppPermission.POST_NOTIFICATIONS.isGranted(context)) {
            AppLogger.w(TAG, "تعذر عرض تنبيه توقف خدمة الشيل — صلاحية POST_NOTIFICATIONS غير ممنوحة")
            return
        }

        val body = reason?.takeIf { it.isNotBlank() }
            ?: "توقفت خدمة تسجيل المكالمات (قد يكون بعد إعادة تشغيل الجهاز). افتح CallRec لإعادة تفعيلها بلمسة واحدة."

        val notification = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("خدمة التسجيل متوقفة")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent(context))
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_SHELL_DOWN, notification)
            AppLogger.w(TAG, "تم عرض تنبيه توقف خدمة الشيل للمستخدم")
        }.onFailure { error ->
            AppLogger.e(TAG, "فشل عرض تنبيه توقف خدمة الشيل", error)
        }
    }

    fun cancelDown(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_SHELL_DOWN)
        }
    }

    private fun openAppPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
