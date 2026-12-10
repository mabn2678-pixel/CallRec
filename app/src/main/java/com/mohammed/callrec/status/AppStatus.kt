// app/src/main/java/com/mohammed/callrec/status/AppStatus.kt
package com.mohammed.callrec.status

/**
 * Unified snapshot of CallRec operational readiness shared between Home, Diagnostics, and ADB UI
 * so every screen always shows the exact same status.
 */
data class AppStatus(
    val missingLabels: List<String> = emptyList(),
    val shellAlive: Boolean = false,
    val shellDetail: String = "",
    val adbState: String = "IDLE",
    val adbDetail: String = "",
    val adbPaired: Boolean = false
) {
    val ready: Boolean
        get() = missingLabels.isEmpty() && shellAlive

    val connecting: Boolean
        get() = !shellAlive && (adbState == "CONNECTING" || adbState == "PAIRING")

    val problem: String
        get() = when {
            ready -> ""
            missingLabels.isNotEmpty() ->
                "نقص صلاحيات: ${missingLabels.joinToString("، ")}"
            connecting ->
                "جاري الربط بخدمة الشيل..."
            else ->
                "خدمة الشيل محتاجة تشغيل من شاشة ADB"
        }
}
