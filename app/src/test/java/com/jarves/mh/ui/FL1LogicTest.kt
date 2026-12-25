package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lane L fix chunk FL1: logic that is not tied to one harness class. */
class FL1LogicTest {
    @Test fun expiredCheckpointIsNotOfferedAsARestore() {
        val user = ChatMessage(fromUser = true, text = "do it", checkpointId = "0000000000001-abcd", checkpointExpired = true)
        val answer = ChatMessage(fromUser = false, text = "done", changes = null, verify = null, workItems = emptyList(), auto = false)
            .copy(workedMillis = 1)
        val facts = replacedTurnFacts(listOf(user, answer.copy(auto = false), ChatMessage(fromUser = true, text = "x", auto = true)), 0)
        assertTrue(facts.didWork)
        assertFalse(facts.hasCheckpoint)
        assertTrue(facts.checkpointExpired)
    }

    @Test fun sendingWithPendingChangesKeepsThemAndSaysHowMany() {
        fun f(p: String, d: com.jarves.mh.harness.FileDecision) =
            com.jarves.mh.harness.TurnFileChange(p, com.jarves.mh.harness.FileChangeKind.MODIFIED, 1, 0, "a", "b", decision = d)
        val changes = com.jarves.mh.harness.TurnChanges(
            "b", "a", com.jarves.mh.harness.AgyMode.REVIEW,
            listOf(f("x", com.jarves.mh.harness.FileDecision.PENDING), f("y", com.jarves.mh.harness.FileDecision.PENDING), f("z", com.jarves.mh.harness.FileDecision.REVERTED)),
        )
        val kept = changes.keptBySending()
        assertEquals(2, kept.keptOnSend)
        assertFalse(kept.pending)
        assertEquals(com.jarves.mh.harness.FileDecision.REVERTED, kept.files[2].decision)
        assertEquals(2, com.jarves.mh.harness.TurnChanges.fromJson(kept.toJson())!!.keptOnSend)
        // Nothing waiting: unchanged, no note.
        assertEquals(0, kept.keptBySending().keptOnSend.minus(2))
    }

    @Test fun liveCheckpointIsARestore() {
        val user = ChatMessage(fromUser = true, text = "do it", checkpointId = "0000000000001-abcd")
        val facts = replacedTurnFacts(listOf(user, ChatMessage(fromUser = true, text = "fix", auto = true)), 0)
        assertEquals(ReplacedTurnFacts(didWork = true, isPlan = false, hasCheckpoint = true, checkpointExpired = false), facts)
    }
}
