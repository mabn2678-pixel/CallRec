// app/src/main/java/com/mohammed/callrec/security/AppLock.kt
package com.mohammed.callrec.security

import android.app.Activity
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.mohammed.callrec.BuildConfig
import com.mohammed.callrec.log.AppLogger
import com.mohammed.callrec.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * In-memory biometric/device-credential lock state and screenshot-protection controller.
 *
 * [unlocked] is intentionally stored ONLY in RAM (never in `rememberSaveable` or
 * `SharedPreferences`) so Android process death always requires re-authentication.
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

    fun markUnlocked() {
        unlocked.value = true
    }

    fun lock() {
        unlocked.value = false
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
                    "لا توجد بصمة أو قفل شاشة مفعّل على الجهاز. فعّل قفل الجهاز من إعدادات النظام أولاً."
                BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE ->
                    "الجهاز لا يدعم التحقق الحيوي أو قفل الجهاز المطلوب."
                BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE ->
                    "مستشعر البصمة غير متاح مؤقتاً. حاول مرة أخرى بعد لحظة."
                else ->
                    "تعذر بدء التحقق الحيوي على هذا الجهاز (رمز=$capability)."
            }
            AppLogger.w(TAG, "تعذر تشغيل BiometricPrompt: $message")
            onError(message)
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                unlocked.value = true
                AppLogger.i(TAG, "تم فك قفل CallRec بنجاح عبر التحقق الحيوي/قفل الجهاز")
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                val friendly = when (errorCode) {
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_CANCELED ->
                        "تم إلغاء التحقق. اضغط «فتح بالبصمة» للمحاولة مرة أخرى."
                    BiometricPrompt.ERROR_LOCKOUT ->
                        "محاولات كثيرة خاطئة — انتظر 30 ثانية أو استخدم قفل الجهاز."
                    BiometricPrompt.ERROR_LOCKOUT_PERMANENT ->
                        "تم قفل مستشعر البصمة مؤقتاً — استخدم رمز أو نمط قفل الجهاز."
                    else ->
                        errString.toString().ifBlank { "فشل التحقق الحيوي ($errorCode)." }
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
            .setTitle("فتح CallRec")
            .setSubtitle("تحقق بالبصمة أو قفل الجهاز للوصول إلى تسجيلاتك")
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
            .build()

        runCatching {
            BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
        }.onFailure { error ->
            val msg = "تعذر عرض نافذة البصمة: ${error.message ?: error.javaClass.simpleName}"
            AppLogger.e(TAG, msg, error)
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
