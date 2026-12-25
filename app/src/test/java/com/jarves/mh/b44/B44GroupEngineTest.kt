package com.jarves.mh.b44

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.session.ChatSession
import com.jarves.mh.session.ChatSessionManager
import com.jarves.mh.session.FakeSessionHost
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.QueuedFollowUp
import com.jarves.mh.ui.SendQueueStore
import com.jarves.mh.ui.TurnEngine
import com.jarves.mh.ui.myagents.AgentEngineBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import com.jarves.mh.ui.TurnEngineKeeper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * B4.4 group fix (GROUPS_SPEC.md §1.1, commit 1): in a group, and in a delegation, each member runs on ITS engine. Until
 * 4.3 `sendToAgents` and `dispatchDelegation` never planned the member's engine, so every member ran on the app's
 * current one (« Opus en design » ignored); and a member queued behind the first one's turn could only ever run on the
 * engine that was current when it left the queue. Now the member's own engine is planned without the « busy » fallback
 * (it runs when the turn before it ends), travels with the queued message (kept across a process kill), and is switched
 * to just before that message starts.
 */
class B44GroupEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private val state = AppUiState(
        agentKind = AgentKind.ANTIGRAVITY,
        installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to "1", AgentKind.CLAUDE_CODE to "2", AgentKind.GEMINI_CLI to "0.65.0"),
        runningChatId = "other",
    )
    private val opal = PersonalAgent("o", "Opal", "Design", engine = AgentKind.CLAUDE_CODE.stableId)
    private val astra = PersonalAgent("a", "Astra", "Code", engine = AgentKind.GEMINI_CLI.stableId)
    private val plain = PersonalAgent("p", "Paul", "Tout")

    @Test fun eachMemberIsPlannedOnItsOwnEngine_evenWhileATurnRuns() {
        assertEquals(AgentKind.CLAUDE_CODE, AgentEngineBridge.memberPlan(opal, state).switchTo)
        assertEquals(AgentKind.GEMINI_CLI, AgentEngineBridge.memberPlan(astra, state).switchTo)
        assertNull("« Par défaut » keeps the app's engine", AgentEngineBridge.memberPlan(plain, state).switchTo)
        // The person-facing single task keeps its « busy » rule (one engine at a time while a run goes).
        assertNull(AgentEngineBridge.plan(opal, state).switchTo)
    }

    @Test fun aQueuedMessageKeepsItsEngineAcrossAProcessKill() {
        val item = QueuedFollowUp(projectId = "p1", prompt = "Maquette", attachments = emptyList(), chatId = "c1", engine = TurnEngine(AgentKind.GEMINI_CLI, "gemini-2.5-pro", AgentKind.GEMINI_CLI))
        val back = SendQueueStore.decode(SendQueueStore.encode(listOf(item))).single()
        assertEquals(item.engine, back.engine)
        val old = SendQueueStore.decode(SendQueueStore.encode(listOf(item.copy(engine = null)))).single()
        assertNull("an old item has no engine: the app's engine runs it, as before", old.engine)
    }

    @Test fun theQueueSwitchesToTheMembersEngineBeforeItsTurnStarts() {
        val host = FakeSessionHost(tmp.root)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val m = ChatSessionManager(host, host, scope) { p, c, msgs -> ChatSession(p, c, msgs, host, scope, elapsed = { System.nanoTime() / 1_000_000 }) }.also { host.manager = it }
        host.online = false
        val a = m.open(project, "c1", emptyList())
        m.enqueue(QueuedFollowUp(projectId = "p1", prompt = "Maquette", attachments = emptyList(), chatId = "c1", engine = TurnEngine(AgentKind.CLAUDE_CODE)))
        m.enqueue(QueuedFollowUp(projectId = "p1", prompt = "Sans moteur", attachments = emptyList(), chatId = "c1"))
        host.online = true
        m.drain(preferred = a)
        assertEquals(listOf("Maquette"), host.runtime.awaitPrompts(1))
        assertEquals(listOf("engine:CLAUDE_CODE", "start"), host.runtime.order.toList())
    }

    /**
     * Code review MUST 2: group [Astra on Gemini CLI, Paul on « Par défaut »]. Paul runs on the PERSON's engine, not on
     * Gemini left over from Astra; the switches are never saved (no Réglages change, no saved model written) and the
     * member's model is a per-turn override cleared afterwards.
     */
    @Test fun aDefaultMemberAfterAnotherEnginesMemberRunsOnThePersonsEngine_andNothingIsSaved() {
        var kind = AgentKind.CLAUDE_CODE
        val switches = mutableListOf<AgentKind>()
        val overrides = mutableMapOf<AgentKind, String?>()
        val keeper = TurnEngineKeeper({ kind }, { k -> switches += k; kind = k }, { e, m -> overrides[e] = m })
        val astraEngine = with(AgentEngineBridge) { AgentEngineBridge.memberPlan(astra, state).turnEngine() }
            .copy(model = "gemini-2.5-pro", modelEngine = AgentKind.GEMINI_CLI) // Astra's own model
        val paulEngine = with(AgentEngineBridge) { AgentEngineBridge.memberPlan(plain, state).turnEngine() }
        assertEquals(AgentKind.GEMINI_CLI, astraEngine.kind)
        assertEquals("« Par défaut » is the person's own engine", TurnEngine.PERSON, paulEngine)

        assertTrue(keeper.use(astraEngine))
        assertEquals(AgentKind.GEMINI_CLI, kind)
        assertEquals("Astra's model, for her turn only", "gemini-2.5-pro", overrides[AgentKind.GEMINI_CLI])
        assertTrue(keeper.use(paulEngine))
        assertEquals("Paul runs on the person's engine, not Astra's", AgentKind.CLAUDE_CODE, kind)
        assertTrue("no member model outlives its turn", overrides.values.all { it == null })
        // The queue emptied: restoring again changes nothing.
        assertTrue(keeper.use(null))
        assertEquals(listOf(AgentKind.GEMINI_CLI, AgentKind.CLAUDE_CODE), switches)

        // A switch that did not happen (an engine busy): the turn must not start on the wrong engine.
        val stuck = AgentKind.CLAUDE_CODE
        val refusing = TurnEngineKeeper({ stuck }, { /* refused */ }, { _, _ -> })
        assertFalse(refusing.use(astraEngine))
        // The person picked an engine themselves: nothing switches back over it.
        keeper.use(astraEngine)
        keeper.forget()
        assertTrue(keeper.use(null))
        assertEquals(AgentKind.GEMINI_CLI, kind)
    }

    /** Code review MUST 2: a member's message whose engine could not be switched to waits in the queue; it never starts. */
    @Test fun aMessageWhoseEngineSwitchFailedStaysQueued() {
        val host = FakeSessionHost(tmp.root)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val m = ChatSessionManager(host, host, scope) { p, c, msgs -> ChatSession(p, c, msgs, host, scope, elapsed = { System.nanoTime() / 1_000_000 }) }.also { host.manager = it }
        host.online = false
        val a = m.open(project, "c1", emptyList())
        m.enqueue(QueuedFollowUp(projectId = "p1", prompt = "Maquette", attachments = emptyList(), chatId = "c1", engine = TurnEngine(AgentKind.GEMINI_CLI)))
        host.online = true
        host.engineSwitchOk = false
        m.drain(preferred = a)
        assertTrue("nothing started on the wrong engine", host.runtime.order.none { it == "start" })
        assertEquals(1, SendQueueStore.decode(host.queueJson ?: "[]").size)
        host.engineSwitchOk = true
        m.drain(preferred = a)
        assertEquals(listOf("Maquette"), host.runtime.awaitPrompts(1))
        assertEquals(listOf("engine:GEMINI_CLI", "start"), host.runtime.order.toList())
    }
}
