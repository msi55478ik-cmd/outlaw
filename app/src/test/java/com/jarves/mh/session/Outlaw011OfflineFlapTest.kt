package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.runtime.antigravityFailure
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Outlaw 0.1.1 E (Guest 2026-10-31): offline, a dropped task says « Hors ligne — je reprends dès que le réseau revient »
 * and resumes by itself once Android says the network is back — exactly once — never a raw error. A fake network flap
 * (online → offline mid-turn → online) through the real [ChatSession].
 */
class Outlaw011OfflineFlapTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun agyChat(): Pair<FakeSessionHost, ChatSession> {
        val host = FakeSessionHost(tmp.root)
        host.app = host.app.copy(agentKind = AgentKind.ANTIGRAVITY)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val m = ChatSessionManager(host, host, scope) { project, chatId, messages ->
            ChatSession(project, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }.also { host.manager = it }
        val chat = m.open(project, "c1", emptyList())
        chat.update { it.copy(agentKind = AgentKind.ANTIGRAVITY) }
        return host to chat
    }

    @Test fun aFlapWaitsOfflineThenResumesOnce() {
        val (host, chat) = agyChat()
        host.networkWaitCapMs = 20_000L
        chat.startPrompt("Ajoute le panier", emptyList())
        host.runtime.awaitPrompts(1)
        host.online = false
        val failure = antigravityFailure("dial tcp: lookup generativelanguage.googleapis.com: connect: network is unreachable")
        host.manager.dispatch(RuntimeEvent.SessionFailed("s1", failure.message, failure.reason, failure.raw))
        val until = System.currentTimeMillis() + 3_000L
        while (!chat.state.value.networkResuming && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue("waiting for the network", chat.state.value.networkResuming)
        Thread.sleep(AgyDropRecovery.networkRetryDelayMs(0) + 800L)
        assertEquals("nothing sent while offline", 1, host.runtime.prompts.size)
        host.online = true
        val prompts = host.runtime.awaitPrompts(2)
        assertEquals("one resume once the network is back", 2, prompts.size)
        val resumes = chat.state.value.messages.filter { it.fromUser && it.autoKind == AutoKind.RESUME }
        assertEquals(1, resumes.size)
        // The resumed turn answers: the turn is over, nothing more is sent by itself.
        host.manager.dispatch(RuntimeEvent.AssistantDelta("s1", "Panier ajouté."))
        host.manager.dispatch(RuntimeEvent.SessionCompleted("s1"))
        Thread.sleep(AgyDropRecovery.AUTO_RESUME_DELAY_MS + 1_000L)
        assertEquals(2, host.runtime.prompts.size)
        assertFalse(chat.state.value.networkResuming)
    }

    @Test fun theOfflineWordsArePlainInEveryLanguage() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val fr = File(res, "values-fr").listFiles()!!.joinToString("\n") { it.readText() }
        assertEquals("Hors ligne — je reprends dès que le réseau revient", Regex("<string name=\"o11_offline_resuming\">([^<]*)</string>").find(fr)?.groupValues?.get(1))
        for (d in listOf("values", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = File(res, d).listFiles()!!.joinToString("\n") { it.readText() }
            assertTrue("$d/o11_offline_resuming", xml.contains("name=\"o11_offline_resuming\""))
        }
        val chat = listOf(File("src/main/java/com/jarves/mh/ui/ChatScreen.kt"), File("app/src/main/java/com/jarves/mh/ui/ChatScreen.kt")).first { it.exists() }.readText()
        assertTrue("the waiting line says « Hors ligne » when the phone is offline", chat.contains("if (offline) R.string.o11_offline_resuming"))
    }
}
