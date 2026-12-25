package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.AppUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * v21 — hf2 critic S3 (second half, CRITIC_STOP_R1 S3): after a process death, an agent turn that never reached the engine
 * is resent with its brief (VmRunHost.resumeInChat) while the interrupted wrapped bubble is still in the chat. Engines that
 * replay the history got the brief twice. The brief now goes once per context.
 */
class V21BriefOnceRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", glyph = AgentGlyph.BOT.name, hue = AgentHue.INDIGO.name)
    private val wrap = AgentBrief.wrap(jules, "Aime les listes courtes.", connect = "Connecteurs d’Outlaw : aucun\n")
    private val marker = "Tu es l’agent « Jules »"
    private fun String.count(s: String) = windowed(s.length).count { it == s }

    private fun open(messages: List<ChatMessage>): Pair<Hf2Host, ChatSession> {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = AgentKind.CLAUDE_CODE)
        val host = Hf2Host(inner, Hf2RecordingRuntime(), preStartHangs = false)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, msgs ->
            ChatSession(p, chatId, msgs, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }
        inner.manager = manager
        return host to manager.open(project, "c1", messages)
    }

    @Test fun aRecoveredAgentTurn_sendsTheBriefOnce_promptAndReplayedHistoryTogether() {
        val interrupted = ChatMessage(fromUser = true, text = "salut", brief = wrap)
        val (host, chat) = open(listOf(interrupted))
        // What resumeInChat enqueues for an unacknowledged agent turn: the typed text with the bubble's own brief.
        chat.startPrompt("salut", emptyList(), wrap = wrap)
        val call = host.rt.await(1).single()
        assertEquals("the engine's prompt carries the brief", wrap.around("salut"), call.prompt)
        // The history includes the current message (Claude/dsh/ACP fingerprint it; Outlaw drops it itself): what a
        // history-replaying engine gets is this turn's prompt plus the earlier messages.
        val replayed = call.history.dropLast(1).joinToString("\n") { it.text }
        assertEquals("brief once across prompt + replayed history", 1, (call.prompt + "\n" + replayed).count(marker))
        assertEquals("the interrupted bubble is replayed as typed", "salut", call.history.first { it.id == interrupted.id }.text)
        assertEquals(listOf("salut", "salut"), chat.state.value.messages.filter { it.fromUser }.map { it.text })
    }

    @Test fun theEngineHistoryOfEarlierMessagesIsStableWhenATurnIsAdded_resumeFingerprintsStillMatch() {
        val first = ChatMessage(fromUser = true, text = "salut", brief = wrap)
        val answer = ChatMessage(fromUser = false, text = "Salut !")
        val atTurnStart = ChatSession.engineHistoryOf(listOf(first, answer))
        val atNextTurn = ChatSession.engineHistoryOf(listOf(first, answer, ChatMessage(fromUser = true, text = "relis le README")))
        assertEquals(atTurnStart.map { it.text }, atNextTurn.dropLast(1).map { it.text })
        assertEquals(wrap.around("salut"), atTurnStart.first().text)
        // A recovery adds a later bubble with the same brief: the earlier one becomes plain, and stays plain after.
        val recovered = listOf(first, ChatMessage(fromUser = true, text = "salut", brief = wrap))
        val withAnswer = recovered + ChatMessage(fromUser = false, text = "ok") + ChatMessage(fromUser = true, text = "merci")
        assertEquals(ChatSession.engineHistoryOf(recovered).map { it.text }, ChatSession.engineHistoryOf(withAnswer).take(2).map { it.text })
        assertEquals(listOf("salut", wrap.around("salut")), ChatSession.engineHistoryOf(recovered).map { it.text })
    }

    @Test fun twoDifferentBriefsInOneChat_bothReachTheEngine() {
        val other = AgentBrief.wrap(jules, "Autre mémoire.")
        val h = ChatSession.engineHistoryOf(listOf(ChatMessage(fromUser = true, text = "a", brief = wrap), ChatMessage(fromUser = true, text = "b", brief = other)))
        assertEquals(listOf(wrap.around("a"), other.around("b")), h.map { it.text })
    }
}
