package com.jarves.mh.session

import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * F5 R3 N-M3 (CRITIC_F5_R2): the reverse guard sat only on the send gate and the drain, so five paths that call
 * ChatSession.startPrompt directly — the verify loop's automatic fix, Renvoyer/Modifier and the three Reprendre — still
 * opened a second session on a bridge a routine held. Red on cffdb3b7: startPrompt started the engine at once.
 */
class F5R3ChatStartWaitsForRoutineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun manager(host: FakeSessionHost): ChatSessionManager {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        return ChatSessionManager(host, host, scope) { project, chatId, messages ->
            ChatSession(project, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }.also { host.manager = it }
    }

    /** The verify loop's fix turn right after a routine took the bridge: it waits, keeps its kind, then runs. */
    @Test fun anAutomaticFixTurnWaitsForTheRoutine_thenRunsOnce() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val chat = m.open(project, "c1", emptyList())
        var routine = true
        m.engineHeldByRoutine = { routine }
        chat.startPrompt("Corrige l’erreur du build", emptyList(), auto = true, autoKind = AutoKind.VERIFY_FIX, autoAttempt = 1, autoMax = 2)
        m.drain(anyChat = true)
        assertTrue("no second session on the routine's bridge", host.runtime.prompts.isEmpty())

        routine = false
        m.drain(anyChat = true)
        assertEquals(listOf("Corrige l’erreur du build"), host.runtime.awaitPrompts(1))
        m.drain(anyChat = true)
        assertEquals("started once", 1, host.runtime.prompts.size)
    }

    /** Renvoyer / Modifier (a turn the person asked for) waits on the visible send queue like a typed message. */
    @Test fun aResendWaitsOnTheSendQueue_thenRuns() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val chat = m.open(project, "c1", emptyList())
        var routine = true
        m.engineHeldByRoutine = { routine }
        chat.startPrompt("Refais le panier", emptyList())
        assertTrue("no second session on the routine's bridge", host.runtime.prompts.isEmpty())
        assertEquals("shown in the queue", listOf("Refais le panier"), m.queued.value.map { it.prompt })

        routine = false
        m.drain(anyChat = true)
        assertEquals(listOf("Refais le panier"), host.runtime.awaitPrompts(1))
    }

    /** A Reprendre (automatic resume) is held the same way. */
    @Test fun aResumeWaitsForTheRoutine() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val chat = m.open(project, "c1", emptyList())
        var routine = true
        m.engineHeldByRoutine = { routine }
        chat.startPrompt("Reprends", emptyList(), auto = true, autoKind = AutoKind.RESUME)
        assertTrue(host.runtime.prompts.isEmpty())
        routine = false
        m.drain(anyChat = true)
        assertEquals(listOf("Reprends"), host.runtime.awaitPrompts(1))
    }

    /** CRITIC_F5_R3 MUST-R3-1: Stop in that chat drops its held automatic start — Stop means stop. */
    @Test fun stopDropsAHeldAutomaticStart() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val chat = m.open(project, "c1", emptyList())
        var routine = true
        m.engineHeldByRoutine = { routine }
        chat.startPrompt("Corrige l’erreur du build", emptyList(), auto = true, autoKind = AutoKind.VERIFY_FIX, autoAttempt = 1, autoMax = 2)
        m.clearQueue(chat)
        routine = false
        m.drain(anyChat = true)
        Thread.sleep(200)
        assertTrue("nothing starts after Stop", host.runtime.prompts.isEmpty())
    }

    /** CRITIC_F5_R3 MUST-R3-1: a chat deleted meanwhile never runs its held start (RV-N2: a deleted mission never runs). */
    @Test fun aDeletedChatNeverRunsItsHeldStart() {
        val host = FakeSessionHost(tmp.root)
        val m = manager(host)
        val chat = m.open(project, "c1", emptyList())
        var routine = true
        m.engineHeldByRoutine = { routine }
        chat.startPrompt("Reprends", emptyList(), auto = true, autoKind = AutoKind.RESUME)
        host.deleted += "c1"
        routine = false
        m.drain(anyChat = true)
        m.drain(anyChat = true)
        Thread.sleep(200)
        assertTrue("a deleted chat never runs", host.runtime.prompts.isEmpty())
    }
}
