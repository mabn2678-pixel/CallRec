// app/src/main/java/com/mohammed/callrec/telephony/CallEventStore.kt
package com.mohammed.callrec.telephony

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CallEvent(
    val id: Long,
    val baseMessage: String,
    val timestampMs: Long,
    val formattedTime: String,
    val repeatCount: Int = 1
) {
    val displayMessage: String
        get() = if (repeatCount > 1) {
            "$baseMessage (متكرر $repeatCount مرات)"
        } else {
            baseMessage
        }
}

/**
 * Thread-safe in-memory store keeping the latest 100 Arabic call events and coalescing
 * back-to-back identical events occurring in the same moment as `"(متكرر N مرات)"`.
 */
object CallEventStore {

    const val MAX_EVENTS: Int = 100
    const val DEDUP_WINDOW_MS: Long = 1_500L

    private val lock = Any()
    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val items = ArrayDeque<CallEvent>(MAX_EVENTS)
    private var nextId: Long = 1L

    private val _events = MutableStateFlow<List<CallEvent>>(emptyList())
    val events: StateFlow<List<CallEvent>> = _events.asStateFlow()

    fun add(message: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = message.trim()
        if (clean.isEmpty()) return

        synchronized(lock) {
            val latest = items.firstOrNull()
            if (latest != null &&
                latest.baseMessage == clean &&
                (nowMs - latest.timestampMs) in 0L..DEDUP_WINDOW_MS
            ) {
                items.removeFirst()
                items.addFirst(
                    latest.copy(
                        timestampMs = nowMs,
                        formattedTime = timeFormatter.format(Date(nowMs)),
                        repeatCount = latest.repeatCount + 1
                    )
                )
            } else {
                val event = CallEvent(
                    id = nextId++,
                    baseMessage = clean,
                    timestampMs = nowMs,
                    formattedTime = timeFormatter.format(Date(nowMs)),
                    repeatCount = 1
                )
                items.addFirst(event)
                while (items.size > MAX_EVENTS) {
                    items.removeLast()
                }
            }
            _events.value = items.toList()
        }
    }

    fun recent(): List<CallEvent> = synchronized(lock) { items.toList() }

    fun clear() = synchronized(lock) {
        items.clear()
        _events.value = emptyList()
    }
}
