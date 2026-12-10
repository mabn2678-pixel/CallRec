// app/src/main/java/com/mohammed/callrec/permissions/AppPermissions.kt
package com.mohammed.callrec.permissions

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.mohammed.callrec.log.AppLogger

/**
 * Runtime permissions required by CallRec with Arabic labels, user-facing rationales,
 * and API-level checks (e.g., POST_NOTIFICATIONS is only required on Android 13+ / API 33).
 */
enum class AppPermission(
    val manifestPermission: String,
    val label: String,
    val description: String,
    val minRequiredApi: Int = Build.VERSION_CODES.R
) {
    RECORD_AUDIO(
        manifestPermission = Manifest.permission.RECORD_AUDIO,
        label = "الميكروفون",
        description = "مطلوب لالتقاط صوت المكالمة وحفظ التسجيل محلياً على جهازك فقط."
    ),
    READ_PHONE_STATE(
        manifestPermission = Manifest.permission.READ_PHONE_STATE,
        label = "حالة المكالمات",
        description = "مطلوب لاكتشاف بدء المكالمة ونهايتها تلقائياً لتشغيل وإيقاف التسجيل."
    ),
    READ_CALL_LOG(
        manifestPermission = Manifest.permission.READ_CALL_LOG,
        label = "سجل المكالمات",
        description = "مطلوب لتحديد رقم الهاتف ونوع المكالمة (واردة أو صادرة) وربطها بالتسجيل."
    ),
    READ_CONTACTS(
        manifestPermission = Manifest.permission.READ_CONTACTS,
        label = "جهات الاتصال",
        description = "مطلوب لعرض اسم المتصل المحفوظ بدلاً من الرقم فقط داخل قائمة التسجيلات."
    ),
    POST_NOTIFICATIONS(
        manifestPermission = Manifest.permission.POST_NOTIFICATIONS,
        label = "الإشعارات",
        description = "مطلوب على Android 13 فأحدث لإظهار إشعار الخدمة المستمرة أثناء التسجيل وحالة الربط.",
        minRequiredApi = Build.VERSION_CODES.TIRAMISU
    );

    fun isRequired(apiLevel: Int = Build.VERSION.SDK_INT): Boolean {
        return apiLevel >= minRequiredApi
    }

    fun isGranted(context: Context): Boolean {
        if (!isRequired()) return true
        return ContextCompat.checkSelfPermission(
            context,
            manifestPermission
        ) == PackageManager.PERMISSION_GRANTED
    }
}

private const val PERMISSIONS_TAG = "AppPermissions"

fun isBatteryOptimizationIgnored(context: Context): Boolean {
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        ?: return false
    return powerManager.isIgnoringBatteryOptimizations(context.packageName)
}

fun openAppSettings(context: Context) {
    AppLogger.i(PERMISSIONS_TAG, "فتح صفحة إعدادات التطبيق في النظام")
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching {
        context.startActivity(intent)
    }.onFailure { error ->
        AppLogger.e(PERMISSIONS_TAG, "تعذر فتح إعدادات التطبيق", error)
    }
}

@SuppressLint("BatteryLife")
fun requestIgnoreBatteryOptimization(context: Context) {
    AppLogger.i(PERMISSIONS_TAG, "طلب استثناء التطبيق من تحسينات توفير البطارية")
    val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val openedDirect = runCatching {
        context.startActivity(directIntent)
    }.isSuccess

    if (!openedDirect) {
        AppLogger.w(PERMISSIONS_TAG, "تعذر فتح نافذة الاستثناء المباشرة — التبديل إلى قائمة تحسين البطارية")
        val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            context.startActivity(fallbackIntent)
        }.onFailure { error ->
            AppLogger.e(PERMISSIONS_TAG, "تعذر فتح إعدادات توفير البطارية", error)
        }
    }
}

fun getMissingPermissions(context: Context): List<AppPermission> {
    return AppPermission.entries.filter { it.isRequired() && !it.isGranted(context) }
}
