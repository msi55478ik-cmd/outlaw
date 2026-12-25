package com.jarves.mh.session

import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Outlaw 0.1.1 B + C (Guest 2026-10-31, engine « antigravity », Stitch agent), through the real [ChatSession]:
 * B — a turn whose answer arrived is over: no « Continue la tâche exactement là où tu t'es arrêté… » 2 s later, however
 *     its stream closed (the 0.1 sent it 3–4 times in a row);
 * C — « le réseau du téléphone a coupé — bascule Wi-Fi/4G » only when the phone really is offline.
 */
class Outlaw011NoResumeAfterAnswerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "stitch", description = "", language = "ts")

    private fun agyChat(online: Boolean = true): Pair<FakeSessionHost, ChatSession> {
        val host = FakeSessionHost(tmp.root)
        host.online = online
        host.app = host.app.copy(agentKind = AgentKind.ANTIGRAVITY)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val m = ChatSessionManager(host, host, scope) { p, chatId, messages ->
            ChatSession(p, chatId, messages, host, scope, elapsed = { System.nanoTime() / 1_000_000 })
        }.also { host.manager = it }
        val chat = m.open(project, "c1", emptyList())
        chat.update { it.copy(agentKind = AgentKind.ANTIGRAVITY) }
        return host to chat
    }

    @Test fun anAnsweredTurnIsNeverResumed_howeverItsStreamClosed() {
        val (host, chat) = agyChat()
        chat.startPrompt("Fais l’écran d’accueil", emptyList())
        host.runtime.awaitPrompts(1)
        host.manager.dispatch(RuntimeEvent.SessionStarted("s1"))
        host.manager.dispatch(RuntimeEvent.AssistantDelta("s1", "Voilà l’écran d’accueil, avec le bouton « Commencer »."))
        host.manager.dispatch(RuntimeEvent.SessionFailed("s1", "Could not reach Antigravity's servers.", StopReason.UNREACHABLE, "read tcp: read: EOF"))
        // Past the network backoff (2 s) and the plain one (1.5 s).
        Thread.sleep(AgyDropRecovery.networkRetryDelayMs(0) + AgyDropRecovery.AUTO_RESUME_DELAY_MS + 800L)
        assertEquals("no resume prompt", 1, host.runtime.prompts.size)
        assertTrue(chat.state.value.messages.none { it.fromUser && it.autoKind == AutoKind.RESUME })
        assertTrue("the turn is over", !chat.state.value.isRunning)
    }

    @Test fun theRuleItself() {
        val (host, chat) = agyChat()
        chat.startPrompt("Fais l’écran d’accueil", emptyList())
        host.runtime.awaitPrompts(1)
        chat.stop()
        val answered = listOf(
            com.jarves.mh.model.ChatMessage(fromUser = true, text = "Fais l’écran d’accueil"),
            com.jarves.mh.model.ChatMessage(
                fromUser = false, text = "Voilà.",
                workItems = listOf(com.jarves.mh.model.ActivityItem("stop", "cut", kind = ActivityKind.STOPPED, stopReason = StopReason.UNREACHABLE)),
            ),
        )
        assertEquals(false, AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, answered))
    }

    @Test fun thePhonesNetworkIsBlamedOnlyWhenThePhoneIsOffline() {
        fun stopReasonWhen(online: Boolean): StopReason? {
            val (host, chat) = agyChat(online)
            chat.startPrompt("Lis les écrans", emptyList())
            host.runtime.awaitPrompts(1)
            host.manager.dispatch(RuntimeEvent.SessionStarted("s1"))
            host.manager.dispatch(RuntimeEvent.SessionFailed("s1", "The phone's network cut the connection.", StopReason.PHONE_NETWORK, "write: software caused connection abort"))
            val r = chat.state.value.messages.flatMap { it.workItems }.lastOrNull { it.kind == ActivityKind.STOPPED }?.stopReason
            chat.stop()
            return r
        }
        assertEquals("online: a local cut, not the phone's network", StopReason.NETWORK, stopReasonWhen(online = true))
        assertEquals("offline: the phone's network, as before", StopReason.PHONE_NETWORK, stopReasonWhen(online = false))
    }
}
