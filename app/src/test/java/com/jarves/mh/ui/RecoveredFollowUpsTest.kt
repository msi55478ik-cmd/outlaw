package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** RV-H6a2 SHOULD 2: « Arrêter » on a recovered chat turn drops its queued resume turn by id, whatever its prompt. */
class RecoveredFollowUpsTest {
    private fun fu(prompt: String, chat: String) = QueuedFollowUp(projectId = "p", prompt = prompt, attachments = emptyList(), chatId = chat)

    @Test fun rvH6a2Should2_stopDropsTheRecoveryFollowUpById_alsoWhenItCarriesTheOriginalPrompt() {
        val r = RecoveredFollowUps()
        val resumed = fu("Ajoute un test", "c1") // unacknowledged recovery: the ORIGINAL prompt, not RESUME_PROMPT
        val typedByThePerson = fu("Ajoute un test", "c1")
        val otherChat = fu("x", "c2")
        r.remember("c1", resumed.id)
        val queued = listOf(typedByThePerson, resumed, otherChat).map { it.id }
        assertEquals(listOf(resumed.id), r.dropFor("c1", queued))
        assertEquals("dropped once", emptyList<String>(), r.dropFor("c1", queued))
        assertEquals("another chat keeps its turns", emptyList<String>(), r.dropFor("c2", queued))
    }

    @Test fun rvH6a2Should2_aResumePromptFollowUpIsDroppedTooButNotAnotherResumePromptTurn() {
        val r = RecoveredFollowUps()
        val resumed = fu(com.jarves.mh.outlaw.run.adapters.CliEngineAdapter.RESUME_PROMPT, "c1")
        val older = fu(com.jarves.mh.outlaw.run.adapters.CliEngineAdapter.RESUME_PROMPT, "c1")
        r.remember("c1", resumed.id)
        assertEquals(listOf(resumed.id), r.dropFor("c1", listOf(older.id, resumed.id)))
    }
}
