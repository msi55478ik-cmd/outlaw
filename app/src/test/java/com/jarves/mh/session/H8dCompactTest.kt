package com.jarves.mh.session

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.ui.AppUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * RV-H8b MUST 1: /compact on the native « Outlaw » engine goes through the REAL ChatSession -> ChatHarness path (no fake
 * ChatHarnessActions): the side call is made and a summary message is appended (the next native turn starts at it:
 * H8dMustTest.theNextNativeTurnStartsAtTheChatSummary). On f813f9d it was a silent no-op (canUseAgy = Antigravity only).
 */
class H8dCompactTest {
    @get:Rule val tmp = TemporaryFolder()
    private val project = Project(id = "p1", name = "boutique", description = "", language = "ts")

    private fun session(host: FakeSessionHost) = ChatSession(
        project, "c1",
        listOf(ChatMessage(fromUser = true, text = "Crée la page panier"), ChatMessage(fromUser = false, text = "La page panier est faite.")),
        host, CoroutineScope(Dispatchers.Unconfined), elapsed = { 0L },
    )

    private fun waitUntil(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(10)
    }

    @Test fun compactOnTheOutlawEngineSummarizesTheChatForReal() {
        val host = FakeSessionHost(tmp.root)
        host.app = AppUiState(agentKind = AgentKind.OUTLAW)
        host.sideAnswer = { "## Objectif\nLa page panier." }
        val s = session(host)
        s.harnessActions.compact()
        waitUntil { s.state.value.messages.any { it.contextSummary != null } }
        assertEquals("the summary side call ran once", 1, host.sidePrompts.size)
        assertTrue("the transcript travels inline", host.sidePrompts.single().contains("Crée la page panier"))
        val last = s.state.value.messages.last()
        assertTrue("a summary message is appended", last.contextSummary != null)
        assertEquals("## Objectif\nLa page panier.", last.text)
        assertTrue(host.toasts.isEmpty())
    }

    @Test fun compactThatCannotRunSaysSoInsteadOfASilentNoOp() {
        val host = FakeSessionHost(tmp.root)
        host.app = AppUiState(agentKind = AgentKind.ANTIGRAVITY) // agy not ready: nothing can summarize
        val s = session(host)
        s.harnessActions.compact()
        assertTrue(host.sidePrompts.isEmpty())
        assertTrue(s.state.value.messages.none { it.contextSummary != null })
        assertEquals("the person is told, never a silent swallow", 1, host.toasts.size)
    }
}
