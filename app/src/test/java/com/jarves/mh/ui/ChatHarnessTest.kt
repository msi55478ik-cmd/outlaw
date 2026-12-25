package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.ContextSummary
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.ReviewVerdict
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.harness.TurnReviewer
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.model.Project
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** "Résumer et continuer" and the reviewer pass, driven through [ChatHarness] with a fake agy. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ChatHarnessTest {
    private val project = Project(id = "p1", name = "site", description = "", language = "ts")
    private val user1 = ChatMessage(fromUser = true, text = "Crée la page")
    private val answer1 = ChatMessage(fromUser = false, text = "Page créée")
    private val card = ChatMessage(
        id = "diff-1", fromUser = false, text = "",
        changes = TurnChanges("b", "a", AgyMode.AUTO, listOf(TurnFileChange("src/a.ts", FileChangeKind.MODIFIED, 1, 1, "x", "y"))),
    )
    private val state = MutableStateFlow(
        ChatSessionState(project = project, chatId = "c1", agentKind = AgentKind.ANTIGRAVITY, messages = listOf(user1, answer1, card)),
    )
    private val conversations = mutableMapOf<String, String?>("c1" to "conv-old")
    private val prompts = mutableListOf<Pair<String, String?>>()
    private val sent = mutableListOf<String>()
    private val toasts = mutableListOf<String>()
    private var nextAnswer: suspend () -> String = { "## Objectif\nUne page." }
    private val tokens = mutableMapOf<String, Long?>()
    private val snoozes = mutableMapOf<String, Int?>()

    private val harness = ChatHarness(state, CoroutineScope(Dispatchers.Unconfined), object : HarnessHost {
        override fun french() = true
        override fun canUseAgy() = true
        override fun conversationId(projectId: String, chatId: String) = conversations[chatId]
        override fun saveConversationId(projectId: String, chatId: String, id: String?) { conversations[chatId] = id }
        override suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String {
            prompts += prompt to effortCap
            return nextAnswer()
        }
        override fun persistMessages() {}
        override fun contextTokens(projectId: String, chatId: String) = tokens[chatId]
        override fun saveContextTokens(projectId: String, chatId: String, tokens: Long?) { this@ChatHarnessTest.tokens[chatId] = tokens }
        override fun compactSnooze(projectId: String, chatId: String) = snoozes[chatId]
        override fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) { snoozes[chatId] = turns }
        override fun saveProjectSettings() {}
        override fun send(prompt: String) { sent += prompt }
        override fun toast(text: String) { toasts += text }
        override fun summaryFailed(reason: String) = "échec $reason"
        override suspend fun fileDiff(messageId: String, path: String) =
            listOf(DiffLine(DiffLineType.INFO, "@@ -1,1 +1,1 @@"), DiffLine(DiffLineType.DELETION, "a"), DiffLine(DiffLineType.ADDITION, "b"))
    }, clock = { 7L })

    @Test fun compactRunsAsASideConversationThenStartsANewOne() {
        harness.compact()
        // N-M5: a side call (transcript inline, never the chat's own conversation), effort pinned.
        val (prompt, effortCap) = prompts.single()
        assertEquals("medium", effortCap)
        assertTrue(prompt.startsWith("<earlier_conversation>"))
        assertTrue(prompt.contains("## Objectif"))
        val summary = state.value.messages.last()
        assertEquals("## Objectif\nUne page.", summary.text)
        assertEquals(ContextSummary("conv-old", 1, 7L), summary.contextSummary)
        assertNull(conversations["c1"])
        assertFalse(state.value.harness.compacting)
        // The next turn's preamble carries the summary, not the old turns.
        val preamble = freshConversationPreamble(state.value.messages)!!
        assertTrue(preamble.contains("Une page."))
        assertFalse(preamble.contains("Crée la page"))
    }

    @Test fun withoutConversationTheTurnsTravelInline() {
        conversations.remove("c1")
        harness.compact()
        val (prompt, effortCap) = prompts.single()
        assertEquals("medium", effortCap)
        assertTrue(prompt.startsWith("<earlier_conversation>"))
        assertTrue(prompt.contains("User: Crée la page"))
    }

    @Test fun undoRestoresTheConversationUntilANewTurn() {
        harness.compact()
        harness.undoCompaction()
        assertEquals("conv-old", conversations["c1"])
        assertTrue(state.value.messages.none { it.contextSummary != null })
        assertEquals(1, snoozes["c1"])

        harness.compact()
        state.update { it.copy(messages = it.messages + ChatMessage(fromUser = true, text = "suite")) }
        harness.undoCompaction()
        assertNotNull(state.value.messages.firstOrNull { it.contextSummary != null })
        assertNull(conversations["c1"])
    }

    @Test fun failedSummaryKeepsTheConversationAndSaysSo() {
        nextAnswer = { error("réseau") }
        harness.compact()
        assertEquals("conv-old", conversations["c1"])
        assertEquals(listOf("échec réseau"), toasts)
        assertFalse(state.value.harness.compacting)
        assertTrue(state.value.messages.none { it.contextSummary != null })
    }

    @Test fun nothingRunsBesideATurn() {
        state.update { it.copy(isRunning = true) }
        harness.compact()
        harness.review("diff-1")
        assertTrue(prompts.isEmpty())
    }

    @Test fun sendingCancelsARunningSummary() {
        val gate = CompletableDeferred<String>()
        nextAnswer = { gate.await() }
        harness.compact()
        assertTrue(state.value.harness.compacting)
        harness.onTurnStarting()
        assertFalse(state.value.harness.compacting)
        gate.complete("## Objectif\nTrop tard")
        assertTrue(state.value.messages.none { it.contextSummary != null })
        assertEquals("conv-old", conversations["c1"])
    }

    @Test fun reviewReadsTheTurnDiffInAFreshPlanConversation() {
        nextAnswer = { "VERDICT: FIX\nFINDINGS:\n- [high] src/a.ts:1 — b est faux" }
        harness.review("diff-1")
        val (prompt, effortCap) = prompts.single()
        assertEquals("medium", effortCap)
        assertTrue(prompt.contains("--- a/src/a.ts\n+++ b/src/a.ts\n@@ -1,1 +1,1 @@\n-a\n+b"))
        assertTrue(prompt.contains("\"Crée la page\""))
        val review = state.value.messages.first { it.id == "diff-1" }.review!!
        assertEquals(ReviewVerdict.FIX, review.verdict)
        assertNull(state.value.harness.reviewingMessageId)

        harness.fixFromReview("diff-1")
        assertEquals("Corrige ces points relevés par la relecture :\n- src/a.ts:1 — b est faux", sent.single())
    }

    @Test fun cancelledReviewLeavesNoCard() {
        val gate = CompletableDeferred<String>()
        nextAnswer = { gate.await() }
        harness.review("diff-1")
        assertEquals("diff-1", state.value.harness.reviewingMessageId)
        harness.cancelReview()
        gate.complete("VERDICT: OK")
        assertNull(state.value.harness.reviewingMessageId)
        assertNull(state.value.messages.first { it.id == "diff-1" }.review)
    }

    @Test fun failedReviewIsShownOnItsCard() {
        nextAnswer = { error("Antigravity did not answer.") }
        harness.review("diff-1")
        assertEquals("diff-1" to "Antigravity did not answer.", state.value.harness.reviewError)
    }

    @Test fun autoReviewOnlyWhenOnAndNotForPlanTurns() {
        nextAnswer = { "VERDICT: OK" }
        harness.afterTurn(planTurn = false)
        assertTrue(prompts.isEmpty())
        harness.setAutoReview(true)
        harness.afterTurn(planTurn = true)
        assertTrue(prompts.isEmpty())
        harness.afterTurn(planTurn = false)
        assertEquals(1, prompts.size)
        assertEquals(ReviewVerdict.OK, state.value.messages.first { it.id == "diff-1" }.review!!.verdict)
    }

    @Test fun autoReviewWaitsForTheVerifyRun() {
        harness.setAutoReview(true)
        state.update { it.copy(verifyRunning = "npm test") }
        nextAnswer = { "VERDICT: OK" }
        harness.afterTurn(planTurn = false)
        assertTrue(prompts.isEmpty())
        state.update { it.copy(verifyRunning = null) }
        assertEquals(1, prompts.size)
    }

    @Test fun usageAndSnoozeArePerChat() {
        harness.onUsage("p1", 125_000)
        assertEquals(125_000L, tokens["c1"])
        assertEquals(125_000L, state.value.harness.contextTokens)
        harness.snoozeCompactHint()
        assertEquals(1, snoozes["c1"])
        state.update { it.copy(chatId = "c2") }
        harness.onChatChanged()
        assertNull(state.value.harness.contextTokens)
        assertEquals("c2", state.value.harness.chatId)
    }

    /** Process death: the summary and the review are part of the saved chat. */
    @Test fun summaryAndReviewSurviveASaveAndReload() {
        val prefs = AppPreferences(ApplicationProvider.getApplicationContext())
        val review = TurnReviewer.parse("VERDICT: FIX\nFINDINGS:\n- src/a.ts:3 — x", 5L)
        val messages = listOf(
            user1,
            ChatMessage(fromUser = false, text = "## Objectif\nX", contextSummary = ContextSummary("conv-9", 3, 11L)),
            card.copy(review = review),
        )
        prefs.saveMessages("p1", "c1", messages)
        val loaded = prefs.loadMessages("p1", "c1")
        assertEquals(ContextSummary("conv-9", 3, 11L), loaded[1].contextSummary)
        assertEquals("## Objectif\nX", loaded[1].text)
        assertEquals(review, loaded[2].review)
        prefs.saveChatContextTokens("p1", "c1", 99_000)
        prefs.saveCompactSnooze("p1", "c1", 12)
        val again = AppPreferences(ApplicationProvider.getApplicationContext())
        assertEquals(99_000L, again.chatContextTokens("p1", "c1"))
        assertEquals(12, again.compactSnooze("p1", "c1"))
    }
}
