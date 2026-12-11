// app/src/main/java/com/mohammed/callrec/telephony/LastNumberStore.kt
package com.mohammed.callrec.telephony

/**
 * Thread-safe in-memory store tracking the active/most recent call number, start time,
 * call direction, and telephony state.
 */
object LastNumberStore {

    data class Snapshot(
        val number: String = "",
        val startedAtMs: Long = 0L,
        val direction: CallDirection = CallDirection.UNKNOWN,
        val lastState: CallState = CallState.IDLE
    )

    private val lock = Any()
    private var current = Snapshot()

    fun snapshot(): Snapshot = synchronized(lock) { current }

    fun updateState(
        newState: CallState,
        number: String? = null,
        direction: CallDirection? = null,
        startedAtMs: Long? = null
    ): Snapshot = synchronized(lock) {
        val cleanedNumber = number?.trim().orEmpty()
        val startingNewCall = current.lastState == CallState.IDLE && newState != CallState.IDLE
        val resolvedNumber = when {
            cleanedNumber.isNotEmpty() -> cleanedNumber
            startingNewCall -> ""
            else -> current.number
        }
        val resolvedDirection = direction ?: current.direction
        val resolvedStart = startedAtMs ?: current.startedAtMs

        current = Snapshot(
            number = resolvedNumber,
            startedAtMs = resolvedStart,
            direction = resolvedDirection,
            lastState = newState
        )
        current
    }

    fun updateNumberIfPresent(number: String?): Snapshot = synchronized(lock) {
        val cleaned = number?.trim().orEmpty()
        if (cleaned.isNotEmpty()) {
            current = current.copy(number = cleaned)
        }
        current
    }

    fun clear() = synchronized(lock) {
        current = Snapshot()
    }
}
