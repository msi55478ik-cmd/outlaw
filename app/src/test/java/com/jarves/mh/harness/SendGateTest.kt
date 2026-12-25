package com.jarves.mh.harness

import com.jarves.mh.harness.SendGate.Decision
import com.jarves.mh.runtime.ReachabilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** M3: offline sends queue, and leave in order once the agent is free and the network answers. */
class SendGateTest {
    @Test fun decisions() {
        assertEquals(Decision.START_NOW, SendGate.decide(online = true, busy = false))
        assertEquals(Decision.QUEUE_WHILE_BUSY, SendGate.decide(online = true, busy = true))
        assertEquals(Decision.QUEUE_WHILE_BUSY, SendGate.decide(online = false, busy = true))
        assertEquals(Decision.QUEUE_UNTIL_ONLINE, SendGate.decide(online = false, busy = false))
    }

    @Test fun drainOnlyWhenOnlineIdleAndNonEmpty() {
        assertTrue(SendGate.canDrain(online = true, busy = false, queued = 1))
        assertFalse(SendGate.canDrain(online = false, busy = false, queued = 3))
        assertFalse(SendGate.canDrain(online = true, busy = true, queued = 3))
        assertFalse(SendGate.canDrain(online = true, busy = false, queued = 0))
    }

    /** A tiny model of the view model's queue: what was sent, in which order, and when. */
    private class Sim {
        var online = false
        var busy = false
        val queue = ArrayDeque<String>()
        val started = mutableListOf<String>()
        fun send(text: String) {
            when (SendGate.decide(online, busy)) {
                Decision.START_NOW -> start(text)
                else -> queue.addLast(text)
            }
        }
        fun cancel(text: String) { queue.remove(text) }
        private fun start(text: String) { started += text; busy = true }
        fun drain() { if (SendGate.canDrain(online, busy, queue.size)) start(queue.removeFirst()) }
        fun finishTask() { busy = false; drain() }
        fun networkBack() { online = true; drain() }
    }

    @Test fun offlineMessagesLeaveInOrderOneAtATime() {
        val sim = Sim()
        sim.send("a"); sim.send("b"); sim.send("c")
        assertTrue(sim.started.isEmpty())
        sim.cancel("b")
        sim.networkBack()
        assertEquals(listOf("a"), sim.started)
        sim.finishTask()
        assertEquals(listOf("a", "c"), sim.started)
        sim.finishTask()
        assertTrue(sim.queue.isEmpty())
    }

    @Test fun lostNetworkMidQueueHoldsTheRest() {
        val sim = Sim()
        sim.online = true
        sim.send("a"); sim.send("b")
        sim.online = false
        sim.finishTask()
        assertEquals(listOf("a"), sim.started)
        assertEquals(listOf("b"), sim.queue.toList())
        sim.networkBack()
        assertEquals(listOf("a", "b"), sim.started)
    }

    @Test fun reachabilityRules() {
        // N-M2: an unvalidated network is still probed (VALIDATED is a hint); no network is not.
        assertTrue(ReachabilityPolicy.shouldProbe(hasInternet = true))
        assertFalse(ReachabilityPolicy.shouldProbe(hasInternet = false))
        assertEquals(5_000L, ReachabilityPolicy.backoffMillis(0))
        assertEquals(60_000L, ReachabilityPolicy.backoffMillis(50))
        assertTrue((0..5).map(ReachabilityPolicy::backoffMillis).zipWithNext().all { (a, b) -> b >= a })
    }
}
