// app/src/main/java/com/mohammed/callrec/adb/AdbLinkService.kt
package com.mohammed.callrec.adb

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mohammed.callrec.MainActivity
import com.mohammed.callrec.log.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Short-lived `dataSync` Foreground Service used solely while establishing the local Wireless ADB
 * connection and launching the detached UID-2000 shell daemon.
 *
 * Automatically stops itself as soon as [AdbController.healthy] becomes true (zero background drain).
 */
class AdbLinkService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var linkJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            AppLogger.i(TAG, "إيقاف AdbLinkService بطلب صريح")
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        val isManual = intent?.getBooleanExtra(EXTRA_MANUAL, false) == true
        promoteToForeground()

        if (AdbController.healthy()) {
            AppLogger.i(TAG, "خدمة الشيل جاهزة بالفعل — إنهاء AdbLinkService فوراً")
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        if (linkJob?.isActive != true) {
            linkJob = serviceScope.launch {
                try {
                    AdbController.ensureReady(applicationContext, isManual = isManual)
                } finally {
                    stopForegroundAndSelf()
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onDestroy() {
        linkJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground() {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("جاري تفعيل خدمة تسجيل CallRec")
            .setContentText("يتم الربط المحلي بـ Wireless Debugging ثم الإغلاق التلقائي فور الجاهزية.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setContentIntent(pendingOpen)
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
    }

    private fun stopForegroundAndSelf() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "تفعيل الربط المحلي (ADB)",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "إشعار مؤقت يظهر فقط أثناء تفعيل خدمة الشيل ثم يختفي تلقائياً."
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "AdbLinkService"
        private const val CHANNEL_ID = "callrec_adb_link_fg"
        private const val NOTIFICATION_ID = 4120

        private const val ACTION_START = "com.mohammed.callrec.adb.ACTION_START_LINK"
        private const val ACTION_STOP = "com.mohammed.callrec.adb.ACTION_STOP_LINK"
        private const val EXTRA_MANUAL = "extra_manual"

        fun start(context: Context, manual: Boolean = false) {
            if (AdbController.healthy()) {
                AppLogger.i(TAG, "تجاهل تشغيل AdbLinkService لأن خدمة الشيل متصلة بالفعل")
                return
            }
            val intent = Intent(context, AdbLinkService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MANUAL, manual)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { error ->
                AppLogger.e(TAG, "تعذر تشغيل AdbLinkService في المقدمة", error)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, AdbLinkService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.stopService(intent)
            }
        }
    }
}
