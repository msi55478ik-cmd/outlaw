package com.jarves.mh.ui.f5

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.model.Project
import com.jarves.mh.session.ChatSessionState
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.ChatHarness
import com.jarves.mh.ui.HarnessHost
import com.jarves.mh.ui.canReview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P0 #3: « Relire » returned silently when the side call could not run (Antigravity not signed in) and when no
 * person file was left. Red on beta 3: no reviewError was set in either case, and Outlaw could never review.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F5ReviewTest {
    private val project = Project(id = "p1", name = "site", description = "", language = "ts")
    private fun card(decision: FileDecision = FileDecision.KEPT) = ChatMessage(
        id = "diff-1", fromUser = false, text = "",
        changes = TurnChanges("b", "a", AgyMode.AUTO, listOf(TurnFileChange("src/a.ts", FileChangeKind.MODIFIED, 1, 1, "x", "y", decision = decision))),
    )

    private class Host(val agy: Boolean, val compact: Boolean) : HarnessHost {
        val prompts = mutableListOf<String>()
        override fun french() = true
        override fun canUseAgy() = agy
        override fun canCompact() = compact
        override fun reviewUnavailable() = "indisponible"
        override fun reviewNothing() = "rien"
        override fun conversationId(projectId: String, chatId: String): String? = null
        override fun saveConversationId(projectId: String, chatId: String, id: String?) {}
        override suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String { prompts += prompt; return "VERDICT: OK\nFINDINGS:\n" }
        override fun persistMessages() {}
        override fun contextTokens(projectId: String, chatId: String): Long? = null
        override fun saveContextTokens(projectId: String, chatId: String, tokens: Long?) {}
        override fun compactSnooze(projectId: String, chatId: String): Int? = null
        override fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) {}
        override fun saveProjectSettings() {}
        override fun send(prompt: String) {}
        override fun toast(text: String) {}
        override fun summaryFailed(reason: String) = reason
        override suspend fun fileDiff(messageId: String, path: String) = listOf(DiffLine(DiffLineType.DELETION, "a"), DiffLine(DiffLineType.ADDITION, "b"))
    }

    private fun run(host: Host, kind: AgentKind, card: ChatMessage = card()): ChatSessionState {
        val state = MutableStateFlow(ChatSessionState(project = project, chatId = "c1", agentKind = kind, messages = listOf(ChatMessage(fromUser = true, text = "Crée la page"), card)))
        ChatHarness(state, CoroutineScope(Dispatchers.Unconfined), host, clock = { 7L }).review("diff-1")
        return state.value
    }

    @Test fun aTapThatCannotRunSaysWhy() {
        val host = Host(agy = false, compact = false)
        val s = run(host, AgentKind.CLAUDE_CODE)
        assertEquals("diff-1" to "indisponible", s.harness.reviewError)
        assertTrue(host.prompts.isEmpty())
    }

    @Test fun outlawReviewsWithItsOwnSideCall() {
        val host = Host(agy = false, compact = true)
        val s = run(host, AgentKind.OUTLAW)
        assertEquals(1, host.prompts.size)
        assertNotNull(s.messages.first { it.id == "diff-1" }.review)
    }

    @Test fun nothingLeftToReadSaysSo() {
        val host = Host(agy = true, compact = true)
        val s = run(host, AgentKind.ANTIGRAVITY, card(FileDecision.REVERTED))
        assertEquals("diff-1" to "rien", s.harness.reviewError)
        assertTrue(host.prompts.isEmpty())
    }

    @Test fun theButtonShowsOnlyWhereTheSideCallRuns() {
        assertTrue(AppUiState(agentKind = AgentKind.OUTLAW).canReview())
        assertFalse(AppUiState(agentKind = AgentKind.CLAUDE_CODE).canReview())
        assertFalse(AppUiState(agentKind = AgentKind.CURSOR).canReview())
        assertFalse("Antigravity not signed in", AppUiState(agentKind = AgentKind.ANTIGRAVITY).canReview())
    }
}
