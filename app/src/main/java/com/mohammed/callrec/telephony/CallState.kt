// app/src/main/java/com/mohammed/callrec/telephony/CallState.kt
package com.mohammed.callrec.telephony

enum class CallState {
    IDLE,
    RINGING,
    OFFHOOK
}

enum class CallDirection(val arabicLabel: String) {
    INCOMING("واردة"),
    OUTGOING("صادرة"),
    UNKNOWN("غير محددة")
}
