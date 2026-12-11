// app/src/main/java/com/mohammed/callrec/security/AppLock.kt
package com.mohammed.callrec.security

import android.app.Activity
import android.os.SystemClock
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.mohammed.callrec.BuildConfig
import com.mohammed.callrec.R
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.settings.AppSettings
import com.mohammed.callrec.settings.AutoLockTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * In-memory biometric/device-credential lock state, auto-lock timeout tracker, and
 * screenshot-protection controller.
 *
 * [unlocked] is intentionally stored ONLY in RAM (never in `rememberSaveable` or
 * `SharedPreferences`) so Android process death always requires re-authentication, and
 * [onAppBackgrounded] / [onAppForegrounded] enforce the user's [AutoLockTimeout] on `ON_STOP`.
 */
object AppLock {

    private const val TAG = "AppLock"
    private const val ALLOWED_AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

    /**
     * Kept strictly in memory so killing the app process always re-locks CallRec.
     */
    val unlocked: MutableStateFlow<Boolean> = MutableStateFlow(false)

    private val backgroundedAtMs = AtomicLong(0L)

    internal var elapsedClockMs: () -> Long = {
        runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
    }

    fun markUnlocked() {
        backgroundedAtMs.set(0L)
        unlocked.value = true
    }

    fun lock() {
        backgroundedAtMs.set(0L)
        unlocked.value = false
    }

    /**
     * Called when the activity receives `ON_STOP` (and is not undergoing a configuration change).
     * Immediately locks when [AutoLockTimeout.IMMEDIATE] is configured; otherwise records the
     * timestamp so [onAppForegrounded] locks automatically if the timeout elapsed.
     */
    fun onAppBackgrounded() {
        val lockEnabled = runCatching { AppSettings.appLockEnabled }.getOrDefault(false)
        if (!lockEnabled) {
            backgroundedAtMs.set(0L)
            return
        }
        val timeout = runCatching { AppSettings.autoLockTimeout }
            .getOrDefault(AutoLockTimeout.IMMEDIATE)
        if (timeout == AutoLockTimeout.IMMEDIATE) {
            backgroundedAtMs.set(0L)
            if (unlocked.value) {
                unlocked.value = false
                AppLogger.i(TAG, "تم قفل CallRec تلقائياً فور الخروج إلى الخلفية (ON_STOP)")
            }
        } else {
            backgroundedAtMs.set(elapsedClockMs())
        }
    }

    /**
     * Called when the activity returns to the foreground (`ON_START`).
     * Re-locks immediately if the elapsed background time reached or exceeded [AutoLockTimeout].
     */
    fun onAppForegrounded() {
        val lockEnabled = runCatching { AppSettings.appLockEnabled }.getOrDefault(false)
        val stoppedAt = backgroundedAtMs.getAndSet(0L)
        if (!lockEnabled || !unlocked.value || stoppedAt <= 0L) {
            return
        }
        val timeoutMs = runCatching { AppSettings.autoLockTimeout.millis }.getOrDefault(0L)
        val elapsed = (elapsedClockMs() - stoppedAt).coerceAtLeast(0L)
        if (elapsed >= timeoutMs) {
            unlocked.value = false
            AppLogger.i(TAG, "تم قفل CallRec تلقائياً بعد تجاوز مهلة القفل التلقائي (${elapsed / 1000}s)")
        }
    }

    internal fun resetForTesting() {
        backgroundedAtMs.set(0L)
        unlocked.value = false
        elapsedClockMs = {
            runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        val biometricManager = BiometricManager.from(activity)
        val capability = biometricManager.canAuthenticate(ALLOWED_AUTHENTICATORS)
        if (capability != BiometricManager.BIOMETRIC_SUCCESS) {
            val message = when (capability) {
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ->
                    activity.getString(R.string.lock_err_none_enrolled)
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                    activity.getString(R.string.lock_err_no_hardware)
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                    activity.getString(R.string.lock_err_hw_unavailable)
                else ->
                    activity.getString(R.string.lock_err_generic, capability)
            }
            AppLogger.w(TAG, "تعذر تشغيل BiometricPrompt (code=$capability)")
            onError(message)
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                markUnlocked()
                AppLogger.i(TAG, "تم فك قفل CallRec بنجاح عبر التحقق الحيوي/قفل الجهاز")
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                val friendly = when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED ->
                        activity.getString(R.string.lock_err_canceled)
                    BiometricPrompt.ERROR_LOCKOUT ->
                        activity.getString(R.string.lock_err_lockout)
                    BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                        activity.getString(R.string.lock_err_lockout_permanent)
                    else ->
                        errString.toString().ifBlank { activity.getString(R.string.lock_err_generic, errorCode) }
                }
                AppLogger.w(TAG, "فشل/إلغاء التحقق الحيوي (code=$errorCode)")
                onError(friendly)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                AppLogger.w(TAG, "لم تتطابق البصمة — بانتظار محاولة أخرى")
            }
        }

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.lock_prompt_title))
            .setSubtitle(activity.getString(R.string.lock_prompt_subtitle))
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
            .build()

        runCatching {
            BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
        }.onFailure { error ->
            val msg = activity.getString(
                R.string.lock_err_prompt_failed,
                error.message ?: error.javaClass.simpleName
            )
            AppLogger.e(TAG, "تعذر عرض نافذة البصمة", error)
            onError(msg)
        }
    }

    /**
     * Applies or clears [WindowManager.LayoutParams.FLAG_SECURE] based on [AppSettings.allowScreenshots].
     *
     * Honors Debug preview visibility (`!BuildConfig.DEBUG`) so development preview works cleanly
     * while Release builds enforce screenshot protection by default unless the user opts in.
     */
    fun applyWindowSecurity(activity: Activity) {
        AppSettings.init(activity)
        val shouldSecure = !BuildConfig.DEBUG && !AppSettings.allowScreenshots
        if (shouldSecure) {
            activity.window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}
