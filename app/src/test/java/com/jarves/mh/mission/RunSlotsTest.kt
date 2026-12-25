package com.jarves.mh.mission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane N acceptance (ADR 0003, DESIGN_DOC §4.6): one slot; Parked holds it; "answer parked X while Y is queued →
 * never 2 Running"; same with the 600 s timeout.
 */
class RunSlotsTest {
    private var now = 0L
    private val slots = RunSlots({ now })
    private val queue = mutableListOf("Y")
    private val gate = SlotGatedQueue<String>(slots) { it }

    /** What the app's runner does on every event: start the next queued mission only through the gate. */
    private fun drain(): String? = gate.next(queue, online = true)?.also { next ->
        assertTrue(slots.acquire(next)); queue.remove(next)
    }

    private fun running(): Int = if (slots.slot.value is RunSlots.Slot.Held) 1 else 0

    @Test fun oneSlotOnly() {
        assertTrue(slots.acquire("X"))
        assertFalse(slots.acquire("Y"))
        assertTrue(slots.acquire("X")) // idempotent for the holder
        assertEquals("X", slots.holder)
    }

    @Test fun parkedHoldsTheSlot() {
        slots.acquire("X")
        assertTrue(slots.park("X", "ask-1"))
        assertFalse(slots.isFree)
        assertNull(drain())
        assertEquals(listOf("Y"), queue)
        assertEquals(MissionState.Parked("ask-1"), slots.stateOf("X"))
        assertEquals("X", gate.waitingOnAnswer("Y"))
        assertFalse(slots.canStart("Y"))
        assertFalse(slots.canStart("X")) // a parked mission does not start a second turn either
    }

    @Test fun answerParkedXWhileYIsQueuedNeverGivesTwoRunning() {
        slots.acquire("X"); slots.park("X", "ask-1")
        assertNull(drain())
        assertTrue(slots.answer("X", "ask-1", allowed = true))
        assertEquals(MissionState.Running(), slots.stateOf("X"))
        // The answer resumed X in the SAME slot; Y still waits.
        assertNull(drain())
        assertEquals(1, running())
        assertEquals(listOf("Y"), queue)
        slots.release("X")
        assertEquals("Y", drain())
        assertEquals("Y", slots.holder)
        assertEquals(1, running())
    }

    @Test fun refusingIsTheSameAsAnswering() {
        slots.acquire("X"); slots.park("X", "ask-1")
        assertTrue(slots.answer("X", "ask-1", allowed = false))
        assertNull(drain())
        assertEquals("X", slots.holder)
    }

    @Test fun theSixHundredSecondTimeoutResumesTheSameMissionNeverASecondOne() {
        // 0.2.2 B2 (Top 20 n°8): a card waits ApprovalProtocol.WAIT_SECONDS (30 min, was 600 s), then the mission resumes.
        slots.acquire("X"); slots.park("X", "ask-1")
        now += com.jarves.mh.hooks.ApprovalProtocol.WAIT_SECONDS * 1000L - 1
        assertNull(slots.tick())
        assertNull(drain())
        now += 1
        assertEquals("X", slots.tick())
        assertEquals(MissionState.Running(), slots.stateOf("X"))
        assertNull(drain())
        assertEquals(listOf("Y"), queue)
        assertTrue(slots.history().last().contains("TimedOut"))
        slots.release("X")
        assertEquals("Y", drain())
    }

    @Test fun answeringAStaleOrForeignAskDoesNothing() {
        slots.acquire("X"); slots.park("X", "ask-2")
        assertFalse(slots.answer("X", "ask-1", allowed = false))
        assertFalse(slots.answer("Y", "ask-2", allowed = false))
        assertFalse(slots.release("Y"))
        assertEquals(MissionState.Parked("ask-2"), slots.stateOf("X"))
    }

    @Test fun offlineNeverDrains() {
        assertNull(gate.next(queue, online = false))
        assertEquals("Y", gate.next(queue, online = true))
    }

    /** Random event storm: whatever the order, at most one mission is ever live and the holder is consistent. */
    @Test fun neverTwoLiveUnderRandomEvents() {
        val rnd = java.util.Random(42)
        val ids = listOf("A", "B", "C", "D")
        val live = HashSet<String>()
        repeat(20_000) {
            val id = ids[rnd.nextInt(ids.size)]
            when (rnd.nextInt(6)) {
                0 -> if (slots.acquire(id)) live += id
                1 -> slots.park(id, "ask-$it")
                2 -> slots.answer(id, allowed = rnd.nextBoolean())
                3 -> { now += 700_000; slots.tick() }
                4 -> if (slots.release(id)) live -= id
                else -> now += rnd.nextInt(10_000)
            }
            assertTrue("live=$live", live.size <= 1)
            assertEquals(live.firstOrNull(), slots.holder)
        }
    }
}
