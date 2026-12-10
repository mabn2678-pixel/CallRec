// app/src/test/java/com/mohammed/callrec/telephony/TelephonyStoresUnitTest.kt
package com.mohammed.callrec.telephony

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TelephonyStoresUnitTest {

    @Before
    fun setUp() {
        LastNumberStore.clear()
        CallEventStore.clear()
    }

    @After
    fun tearDown() {
        LastNumberStore.clear()
        CallEventStore.clear()
    }

    @Test
    fun `last number store tracks state transitions and preserves number`() {
        val t1 = 1_700_000_000_000L
        LastNumberStore.updateState(
            newState = CallState.RINGING,
            number = "+201001234567",
            direction = CallDirection.INCOMING,
            startedAtMs = t1
        )
        val snap1 = LastNumberStore.snapshot()
        assertEquals(CallState.RINGING, snap1.lastState)
        assertEquals("+201001234567", snap1.number)
        assertEquals(CallDirection.INCOMING, snap1.direction)
        assertEquals(t1, snap1.startedAtMs)

        LastNumberStore.updateState(newState = CallState.OFFHOOK)
        val snap2 = LastNumberStore.snapshot()
        assertEquals(CallState.OFFHOOK, snap2.lastState)
        assertEquals("+201001234567", snap2.number)
        assertEquals(CallDirection.INCOMING, snap2.direction)
    }

    @Test
    fun `call event store merges rapid duplicate events and caps at 100`() {
        val baseTime = 1_700_000_000_000L
        CallEventStore.add("بدء مكالمة (واردة)", nowMs = baseTime)
        CallEventStore.add("بدء مكالمة (واردة)", nowMs = baseTime + 200L)
        CallEventStore.add("بدء مكالمة (واردة)", nowMs = baseTime + 400L)

        val merged = CallEventStore.recent()
        assertEquals(1, merged.size)
        assertEquals(3, merged.first().repeatCount)
        assertTrue(merged.first().displayMessage.contains("(متكرر 3 مرات)"))

        // Cap at MAX_EVENTS (100)
        CallEventStore.clear()
        repeat(130) { idx ->
            CallEventStore.add("حدث #$idx", nowMs = baseTime + (idx * 5_000L))
        }
        val capped = CallEventStore.recent()
        assertEquals(CallEventStore.MAX_EVENTS, capped.size)
        assertEquals("حدث #129", capped.first().baseMessage)
        assertEquals("حدث #30", capped.last().baseMessage)
    }
}
