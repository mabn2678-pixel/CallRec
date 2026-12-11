// app/src/main/java/com/mohammed/callrec/CallRecApp.kt
package com.mohammed.callrec

import android.app.Application
import android.os.Build
import com.mohammed.callrec.adb.AdbController
import com.mohammed.callrec.crypto.RecordingCipher
import com.mohammed.callrec.data.RecordingRepository
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.log.CrashLogger
import com.mohammed.callrec.recovery.OrphanRecovery
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.status.StatusRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CallRecApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()

        AppSettings.init(this)
        AppLogger.init(this)
        runCatching { RecordingCipher.clearDecryptedTempDir(cacheDir) }
        CrashLogger.install()
        CrashLogger.logPreviousExitReasons(this)
        AdbController.attachBridgeListener(this)
        StatusRepository.init(this)

        AppLogger.i(
            tag = TAG,
            msg = buildString {
                append("تشغيل CallRec — ")
                append("الإصدار ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) | ")
                append("الجهاز: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}) | ")
                append("أندرويد: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            }
        )

        appScope.launch {
            runCatching { OrphanRecovery.run(this@CallRecApp) }
                .onFailure { error ->
                    AppLogger.e(TAG, "خطأ أثناء تشغيل OrphanRecovery عند بدء التطبيق", error)
                }

            val retentionDays = AppSettings.retentionDays
            if (retentionDays > 0) {
                runCatching {
                    RecordingRepository.getInstance(this@CallRecApp)
                        .purgeOlderThan(this@CallRecApp, retentionDays)
                }.onFailure { error ->
                    AppLogger.e(TAG, "خطأ أثناء التنظيف التلقائي للتسجيلات القديمة", error)
                }
            }
        }
    }

    companion object {
        private const val TAG = "CallRecApp"
    }
}
