package com.jarves.mh.ui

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
import com.jarves.mh.outlaw.context.IdleCompactionPolicy
import com.jarves.mh.outlaw.run.DeviceConditions
import com.jarves.mh.session.ChatSessionState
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

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
/** IDEAS-1b (1) wiring: the chat compacts itself when idle, on Wi-Fi or charging only; a turn cancels the wait. */
class IdeasIdleCompactionWiringTest {
    private val project = Project(id = "p1", name = "site", description = "", language = "ts")
    private val user1 = ChatMessage(fromUser = true, text = "Crée la page")
    private val answer1 = ChatMessage(fromUser = false, text = "Page créée")
    private val card = ChatMessage(
        id = "diff-1", fromUser = false, text = "",
        changes = TurnChanges("b", "a", AgyMode.AUTO, listOf(TurnFileChange("src/a.ts", FileChangeKind.MODIFIED, 1, 1, "x", "y"))),
    )
    private val state = MutableStateFlow(ChatSessionState(project = project, chatId = "c1", agentKind = AgentKind.ANTIGRAVITY, messages = listOf(user1, answer1)))
    private val conditions = MutableStateFlow(DeviceConditions(online = true, unmetered = false, charging = false))
    private val prompts = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val toasts = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var clockCalls = 0
    private val harness = ChatHarness(state, CoroutineScope(Dispatchers.Unconfined), object : HarnessHost {
        override fun french() = true
        override fun canUseAgy() = true
        override fun conversationId(projectId: String, chatId: String): String? = "conv-old"
        override fun saveConversationId(projectId: String, chatId: String, id: String?) {}
        override suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String { prompts += prompt; return "## Objectif\nUne page." }
        override fun persistMessages() {}
        override fun contextTokens(projectId: String, chatId: String): Long? = null
        override fun saveContextTokens(projectId: String, chatId: String, tokens: Long?) {}
        override fun compactSnooze(projectId: String, chatId: String): Int? = null
        override fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) {}
        override fun saveProjectSettings() {}
        override fun send(prompt: String) {}
        override fun toast(text: String) { toasts += text }
        override fun summaryFailed(reason: String) = "échec $reason"
        override suspend fun fileDiff(messageId: String, path: String) = emptyList<DiffLine>()
        override fun deviceConditions() = conditions
        override fun idleCompactionEnabled() = true
        override fun idleCompactedNotice() = "compactée au repos"
    }, clock = { if (clockCalls++ == 0) 0L else IdleCompactionPolicy.IDLE_MS * 2 }, idleDelayMs = 1)

    private fun waitFor(ms: Long = 3_000, ok: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return true; Thread.sleep(10) }
        return ok()
    }

    @Test fun onFourGOnBatteryItWaitsThenCompactsOnceOnWifi() {
        harness.onUsage(project.id, 50_000L)
        Thread.sleep(300)
        assertTrue("never on 4G on battery", prompts.isEmpty())
        conditions.value = conditions.value.copy(unmetered = true)
        assertTrue(waitFor { toasts.isNotEmpty() })
        assertEquals(1, prompts.size)
        assertEquals(listOf("compactée au repos"), toasts.toList())
        assertTrue(state.value.messages.last().contextSummary != null)
    }

    @Test fun chargingOnFourGCompacts() {
        conditions.value = conditions.value.copy(charging = true)
        harness.onUsage(project.id, 50_000L)
        assertTrue(waitFor { prompts.size == 1 })
    }

    @Test fun aTurnStartingCancelsTheIdleWait() {
        harness.onUsage(project.id, 50_000L)
        harness.onTurnStarting()
        conditions.value = conditions.value.copy(unmetered = true)
        Thread.sleep(300)
        assertTrue(prompts.isEmpty())
    }

    @Test fun aShortHistoryIsNeverCompacted() {
        conditions.value = conditions.value.copy(unmetered = true)
        harness.onUsage(project.id, 1_000L)
        Thread.sleep(300)
        assertTrue(prompts.isEmpty())
    }
}
