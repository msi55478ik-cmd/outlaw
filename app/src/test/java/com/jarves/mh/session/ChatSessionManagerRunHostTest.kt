package com.jarves.mh.session

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.FileRunJournal
import com.jarves.mh.outlaw.run.RunHostImpl
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.run.RunState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * H6a: the session manager's turns are RunHost runs (scope from the host; every turn journaled and sequenced), and
 * RV-N3 SHOULD 2/3: an Undo puts the deleted mission's queued items back in their original place and drains the
 * restored chat itself.
 */
class ChatSessionManagerRunHostTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")
    private val other = Project(id = "p2", name = "autre", description = "", language = "ts")
    private val hostScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After fun tearDown() { hostScope.cancel() }

    private fun runHost() = RunHostImpl(FileRunJournal(File(tmp.root, "runs")), hostScope)

    private fun tracker(h: RunHostImpl) = object : RunTracker {
        override fun turnStarted(session: ChatSession): String = h.track(
            RunSpec("", EngineId.CLAUDE_CODE, session.project.id, session.chatId,
                session.state.value.messages.lastOrNull { it.fromUser }?.text.orEmpty(), ProjectApprovalMode.DEMANDER),
        )
        override fun event(runId: String, event: RuntimeEvent) = h.record(runId, event)
        override fun turnEnded(runId: String) = h.finishTracked(runId, completed = true)
    }

    private fun manager(host: FakeSessionHost, runs: RunTracker = RunTracker.NONE): ChatSessionManager {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        return ChatSessionManager(host, host, scope, runs = runs) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }.also { host.manager = it }
    }

    @Test fun everyTurnIsARunHostRun_journaledInOrder_andEndsWithTheTurn() {
        val fake = FakeSessionHost(tmp.root)
        val h = runHost()
        val m = manager(fake, tracker(h))
        val a = m.open(project, "c1", emptyList())
        a.startPrompt("Lance les tests", emptyList())
        fake.runtime.awaitPrompts(1)
        val runId = m.runIdOf("c1")!!
        m.dispatch(RuntimeEvent.SessionStarted("s1"))
        m.dispatch(RuntimeEvent.AssistantDelta("s1", "42 tests OK"))
        assertEquals(RunState.RUNNING, h.status(runId)!!.state)
        assertEquals("Lance les tests", h.status(runId)!!.spec.prompt)
        m.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertEquals(RunState.DONE, h.status(runId)!!.state)
        assertEquals(listOf(1L, 2L, 3L), h.journal.eventsAfterNow(runId, 0).map { it.seq })
        assertTrue(h.journal.loadEngine(runId).promptAcknowledged)
    }

    @Test fun undo_putsTheItemsBackInTheirOriginalPlace_notAtTheTail() {
        val fake = FakeSessionHost(tmp.root)
        fake.online = false
        val m = manager(fake)
        val c1 = m.open(project, "c1", emptyList())
        val c2 = m.open(project, "c2", emptyList())
        val c3 = m.open(project, "c3", emptyList())
        m.enqueue(c1, "A", emptyList(), null)
        m.enqueue(c2, "B", emptyList(), null)
        m.enqueue(c2, "C", emptyList(), null)
        m.enqueue(c1, "D", emptyList(), null)
        val taken = m.takeQueued("p1", "c2")
        assertEquals(listOf("A", "D"), m.queued.value.map { it.prompt })
        m.enqueue(c3, "E (pendant la fenêtre)", emptyList(), null)
        m.restoreQueued(taken)
        assertEquals(listOf("A", "B", "C", "D", "E (pendant la fenêtre)"), m.queued.value.map { it.prompt })
    }

    @Test fun undo_ofTheFirstItems_putsThemFirstAgain() {
        val fake = FakeSessionHost(tmp.root)
        fake.online = false
        val m = manager(fake)
        val c1 = m.open(project, "c1", emptyList())
        val c2 = m.open(project, "c2", emptyList())
        m.enqueue(c2, "B", emptyList(), null)
        m.enqueue(c1, "A", emptyList(), null)
        val taken = m.takeQueued("p1", "c2")
        m.enqueue(c1, "Z", emptyList(), null)
        m.restoreQueued(taken)
        assertEquals(listOf("B", "A", "Z"), m.queued.value.map { it.prompt })
    }

    @Test fun undo_drainsTheRestoredChat_evenWhenAnotherProjectIsOnScreen() {
        val fake = FakeSessionHost(tmp.root)
        val m = manager(fake)
        fake.online = false
        val restored = m.open(project, "c2", emptyList())
        m.enqueue(restored, "Reprends la mission", emptyList(), null)
        val taken = m.takeQueued("p1", "c2")
        m.open(other, "o1", emptyList()) // the person is on another project
        fake.online = true
        m.restoreQueued(taken)
        // RV-N3 SHOULD 2: preferred = the restored chat's session.
        m.drain(preferred = m.session("c2"), anyChat = true)
        assertEquals(listOf("Reprends la mission"), fake.runtime.awaitPrompts(1))
        assertEquals("c2", m.running.value?.chatId)
        assertEquals("o1", m.active.value?.chatId)
    }
}
