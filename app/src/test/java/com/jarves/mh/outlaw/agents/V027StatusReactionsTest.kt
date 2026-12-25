package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 0.2.7 item 2: Buzz's lifecycle reactions on the person's message (👀 seen → 💬 working → ✅ / ❌, ✋ waiting). */
class V027StatusReactionsTest {
    private fun u(id: String) = ChatMessage(id = id, fromUser = true, text = "go")
    private fun a(id: String, stop: StopReason? = null) = ChatMessage(id = id, fromUser = false, text = "ok",
        workItems = if (stop == null) emptyList() else listOf(ActivityItem(title = "Arrêt", detail = "", kind = ActivityKind.STOPPED, stopReason = stop)))

    @Test fun pickedUp_eyesAtOnce_beforeAnyWord() {
        assertEquals(mapOf("u1" to "👀"), AgentStatusReactions.of(listOf(u("u1")), running = true))
    }

    @Test fun working_thenDone() {
        assertEquals("💬", AgentStatusReactions.of(listOf(u("u1")), running = true, working = true)["u1"])
        assertEquals(mapOf("u1" to "✅"), AgentStatusReactions.of(listOf(u("u1"), a("a1")), running = false))
    }

    @Test fun failed_isACross_stoppedByThePerson_isNot() {
        assertEquals("❌", AgentStatusReactions.of(listOf(u("u1"), a("a1", StopReason.QUOTA)), running = false)["u1"])
        assertEquals("✅", AgentStatusReactions.of(listOf(u("u1"), a("a1", StopReason.USER)), running = false)["u1"])
    }

    @Test fun theLoopsThreeFailureQuestion_isAHand() {
        val ask = com.jarves.mh.outlaw.agent.LoopGuards.FailStreak().ask("bash", "error: permission denied")
        assertEquals("✋", AgentStatusReactions.of(listOf(u("u1"), ChatMessage(id = "a1", fromUser = false, text = ask)), running = false)["u1"])
        assert(!ask.contains("error:")) { ask }
    }

    @Test fun waitingForTheGoAhead_isAHand() {
        assertEquals("✋", AgentStatusReactions.of(listOf(u("u1"), a("a1"), u("u2")), running = true, waiting = true)["u2"])
    }

    @Test fun theAgentsOwnEmojiWinsOverDone_notOverLiveStates() {
        assertEquals("🔥", AgentStatusReactions.shown("🔥", "✅"))
        assertEquals("👀", AgentStatusReactions.shown("🔥", "👀"))
        assertNull(AgentStatusReactions.shown(null, null))
    }

    @Test fun anUnansweredOldMessage_hasNoReaction_whenNothingRuns() {
        assertEquals(emptyMap<String, String>(), AgentStatusReactions.of(listOf(u("u1")), running = false))
    }

    @Test fun allAreAllowListedAgentReactions() {
        AgentStatusReactions.ALL.forEach { assert(AgentReactions.valid(it)) { it } }
    }
}
