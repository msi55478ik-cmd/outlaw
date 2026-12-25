package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project
import com.jarves.mh.model.PromptWrap
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.delegatedTask
import com.jarves.mh.outlaw.agents.delegatedWrap
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.QueuedFollowUp
import com.jarves.mh.ui.SendQueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** hf2: the agent's brief reaches the engine exactly once; the chat keeps only what the person typed. */
class Hf2BriefOnceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", glyph = AgentGlyph.BOT.name, hue = AgentHue.INDIGO.name)
    private val wrap = AgentBrief.wrap(jules, "Aime les listes courtes.", connect = "Connecteurs d’Outlaw : aucun\n")

    private fun setup(kind: AgentKind = AgentKind.CLAUDE_CODE): Triple<Hf2Host, ChatSessionManager, ChatSession> {
        val inner = FakeSessionHost(tmp.root)
        inner.app = AppUiState(agentKind = kind)
        val host = Hf2Host(inner, Hf2RecordingRuntime(), preStartHangs = false)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val manager = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }
        inner.manager = manager
        return Triple(host, manager, manager.open(project, "c1", emptyList()))
    }

    private fun Hf2RecordingRuntime.Call.everything(): String = prompt + "\n" + history.joinToString("\n") { it.text }
    private fun String.count(s: String) = windowed(s.length).count { it == s }

    @Test fun wrapIsComposeByteForByte() {
        val connect = "Connecteurs d’Outlaw : aucun\n"
        assertEquals(connect + AgentBrief.compose(jules, "Aime les listes courtes.", "salut"), wrap.around("salut"))
        assertEquals(AgentBrief.compose(jules, "", delegatedTask("Max", "Relis le devis")),
            PromptWrap(AgentBrief.wrap(jules, "").before + delegatedWrap("Max").before, delegatedWrap("Max").after).around("Relis le devis"))
        val (w, shown) = AgentBrief.splitComposed(connect + AgentBrief.compose(jules, "m", "fais  la liste\n\nTâche :\n2"))!!
        assertEquals("fais  la liste\n\nTâche :\n2", shown)
        assertEquals(connect + AgentBrief.compose(jules, "m", "fais  la liste\n\nTâche :\n2"), w.around(shown))
        assertNull(AgentBrief.splitComposed("salut, Tâche :\nrien"))
    }

    @Test fun salutToAnAgent_bubbleIsSalut_engineGetsTheBriefOnce_followUpSendsOnlyItsText() {
        val (host, manager, chat) = setup()
        chat.startPrompt("salut", emptyList(), wrap = wrap)
        val first = host.rt.await(1).single()
        val user = chat.state.value.messages.single { it.fromUser }
        assertEquals("salut", user.text)
        assertEquals(wrap, user.brief)
        assertEquals("salut", chat.state.value.currentTaskRequest)
        assertEquals(wrap.around("salut"), first.prompt)
        assertEquals(1, first.prompt.count("Tu es l’agent « Jules »"))
        // STOP critic R1 S5: once across the prompt AND the history a replaying engine gets (the history's last entry is
        // this very message: Claude/dsh/ACP fingerprint it, the Outlaw engine drops it).
        val replayedBefore = first.history.dropLast(1).joinToString("\n") { it.text }
        assertEquals(1, (first.prompt + "\n" + replayedBefore).count("Tu es l’agent « Jules »"))
        // The engine's history holds the message as sent (its own prompt is that message): the brief, once.
        assertEquals(wrap.around("salut"), first.history.last { it.fromUser }.text)
        assertTrue(host.inner.saved.getValue("c1").any { it.fromUser && it.text == "salut" && it.brief == wrap })

        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.AssistantDelta("s1", "Salut ! Que relis-je ?"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        assertFalse(chat.state.value.isRunning)
        assertEquals("the answer is shown", "Salut ! Que relis-je ?", chat.state.value.messages.last { !it.fromUser && it.text.isNotBlank() }.text)

        chat.startPrompt("relis le README", emptyList())
        val second = host.rt.await(2)[1]
        assertEquals("a follow-up sends only its own text", "relis le README", second.prompt)
        assertEquals("the brief reaches the engine once in the whole turn (history included)", 1, second.everything().count("Tu es l’agent « Jules »"))
        assertEquals(listOf("salut", "relis le README"), chat.state.value.messages.filter { it.fromUser }.map { it.text })
    }

    @Test fun modifierOnTheFirstMessage_keepsTheBrief_andShowsTheEditedText() {
        val (host, manager, chat) = setup()
        chat.startPrompt("salut", emptyList(), wrap = wrap)
        host.rt.await(1)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        chat.resend("bonjour, relis le devis")
        val call = host.rt.await(2)[1]
        assertEquals(wrap.around("bonjour, relis le devis"), call.prompt)
        val user = chat.state.value.messages.single { it.fromUser }
        assertEquals("bonjour, relis le devis", user.text)
        assertEquals(wrap, user.brief)
        // Renvoyer (no replacement): the same brief again, still once.
        manager.dispatch(RuntimeEvent.SessionStarted("s2"))
        manager.dispatch(RuntimeEvent.SessionCompleted("s2"))
        chat.resend(null)
        assertEquals(wrap.around("bonjour, relis le devis"), host.rt.await(3)[2].prompt)
    }

    @Test fun aQueuedAgentMessage_keepsItsBriefOnDiskAndWhenItLeaves() {
        val q = QueuedFollowUp(projectId = "p1", prompt = "salut", attachments = emptyList(), chatId = "c1", wrap = wrap)
        val back = SendQueueStore.decode(SendQueueStore.encode(listOf(q))).single()
        assertEquals(wrap, back.wrap)
        assertEquals("salut", back.prompt)
        assertNull("an older queue (no brief) still loads", SendQueueStore.decode(SendQueueStore.encode(listOf(q.copy(wrap = null)))).single().wrap)

        val (host, manager, chat) = setup()
        chat.startPrompt("premier", emptyList())
        host.rt.await(1)
        manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        manager.enqueue(chat, "salut", emptyList(), null, wrap)
        manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        val call = host.rt.await(2)[1]
        assertEquals(wrap.around("salut"), call.prompt)
        assertNotNull(chat.state.value.messages.lastOrNull { it.fromUser && it.text == "salut" && it.brief == wrap })
    }

    @Test fun anOrdinaryMessage_hasNoBrief_andTheEngineGetsItUnchanged() {
        val (host, _, chat) = setup()
        chat.startPrompt("Ajoute le panier", emptyList())
        val call = host.rt.await(1).single()
        assertEquals("Ajoute le panier", call.prompt)
        assertNull(chat.state.value.messages.single { it.fromUser }.brief)
    }
}
