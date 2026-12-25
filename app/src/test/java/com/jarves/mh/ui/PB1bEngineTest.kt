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

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.AgentKind as Kind
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.ux.BudgetCaps
import com.jarves.mh.outlaw.ux.BudgetGuard
import com.jarves.mh.outlaw.ux.BudgetParkedException
import com.jarves.mh.outlaw.ux.EngineTexts
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * Lane PB1b: PB1-5 (RV-H8c S1) /compact typed during a run is never swallowed; PB1-12 (RV-H8c S2) a budget park during
 * the summary side call says « Budget atteint », and the side call routes to the native engine on OUTLAW; PB1-9 (RV-W1 S3)
 * the « meilleur point » notice is per project and cleared by the next run; PB1-13 (RV-W1 S5/S6) the sixth bridge and the
 * resumed run's mode rule are pinned.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PB1bEngineTest {
    private val project = Project(id = "p1", name = "site", description = "", language = "ts")
    private val state = MutableStateFlow(
        ChatSessionState(
            project = project, chatId = "c1", agentKind = AgentKind.OUTLAW,
            messages = listOf(ChatMessage(fromUser = true, text = "Crée la page"), ChatMessage(fromUser = false, text = "Page créée")),
        ),
    )
    private val prompts = mutableListOf<String>()
    private val toasts = mutableListOf<String>()
    private var nextAnswer: suspend () -> String = { "## Objectif\nUne page." }

    private val harness = ChatHarness(state, CoroutineScope(Dispatchers.Unconfined), object : HarnessHost {
        override fun french() = true
        override fun canUseAgy() = false
        override fun canCompact() = true
        override fun conversationId(projectId: String, chatId: String): String? = null
        override fun saveConversationId(projectId: String, chatId: String, id: String?) {}
        override suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String { prompts += prompt; return nextAnswer() }
        override fun persistMessages() {}
        override fun contextTokens(projectId: String, chatId: String): Long? = null
        override fun saveContextTokens(projectId: String, chatId: String, tokens: Long?) {}
        override fun compactSnooze(projectId: String, chatId: String): Int? = null
        override fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) {}
        override fun saveProjectSettings() {}
        override fun send(prompt: String) {}
        override fun toast(text: String) { toasts += text }
        override fun summaryFailed(reason: String) = "échec $reason"
        // As ChatSession maps a failure (agy's typed reasons): a budget park must not become this generic line.
        override fun failureText(e: Throwable) = "erreur générique"
        override suspend fun fileDiff(messageId: String, path: String) = emptyList<DiffLine>()
    }, clock = { 7L })

    @Test fun compactTypedWhileARunIsGoingTellsThePersonAndRunsNothing() {
        state.update { it.copy(isRunning = true) }
        harness.compact()
        assertTrue("no summary call during a run", prompts.isEmpty())
        assertTrue(state.value.messages.none { it.contextSummary != null })
        assertEquals("never a silent swallow", listOf(EngineTexts.current.compactBusy), toasts)
    }

    @Test fun budgetParkDuringTheSummaryShowsTheParkLineNotAGenericFailure() {
        nextAnswer = { throw BudgetParkedException("Budget atteint · continuer ? (jetons : 1 k)") }
        harness.compact()
        assertEquals(1, prompts.size)
        assertEquals(listOf("échec Budget atteint · continuer ? (jetons : 1 k)"), toasts)
        assertTrue(state.value.messages.none { it.contextSummary != null })
    }

    private fun provider(vararg events: ModelEvent) = object : ModelProvider {
        override val config: ProviderConfig get() = error("unused")
        override fun stream(request: ModelRequest) = flowOf<ModelEvent>(*events)
    }

    @Test fun nativeSummaryOverTheCapThrowsTheParkLine_belowItReturnsTheSummary() = runBlocking {
        val guard = BudgetGuard({ BudgetCaps(maxTokens = 1_000) })
        val ok = provider(ModelEvent.TextDelta("## Objectif\nUne page."), ModelEvent.Finished(FinishReason.END_TURN))
        assertEquals("## Objectif\nUne page.", OutlawEngineWiring.budgetedSummary(guard, ok, "p1", "résume", 100, model = "m"))
        guard.record("p1", "m", usage = UsageTotals(inputTokens = 5_000, outputTokens = 10))
        val e = runCatching { OutlawEngineWiring.budgetedSummary(guard, ok, "p1", "résume", 100, model = "m") }.exceptionOrNull()
        assertTrue("the guard parked the summary: $e", e is BudgetParkedException)
        assertTrue(e!!.message!!.startsWith(EngineTexts.current.park))
        assertTrue(guard.meter("p1").parked)
        // A provider failure under the cap stays a plain failure (not reported as a budget park).
        val other = BudgetGuard({ BudgetCaps() })
        val failed = runCatching {
            OutlawEngineWiring.budgetedSummary(other, provider(ModelEvent.Finished(FinishReason.MAX_TOKENS)), "p2", "résume", 100, model = "m")
        }.exceptionOrNull()
        assertTrue(failed is IllegalStateException && failed !is BudgetParkedException)
    }

    @Test fun theSideCallRoutesToTheNativeEngineOnOutlaw_elseToAgy() = runBlocking {
        assertEquals("outlaw", routeSideQuery(Kind.OUTLAW, outlaw = { "outlaw" }, agy = { "agy" }))
        assertEquals("agy", routeSideQuery(Kind.ANTIGRAVITY, outlaw = { "outlaw" }, agy = { "agy" }))
    }

    @Test fun theBestPointNoticeBelongsToOneProjectAndItsNextRunClearsIt() {
        val board = RunNoticeBoard()
        board.post("p1", "3 fichiers restaurés")
        val shown = board.notice.value
        assertEquals("3 fichiers restaurés", board.forProject("p1", shown))
        assertNull("never under another project's chat", board.forProject("p2", shown))
        assertNull(board.forProject(null, shown))
        board.clear("p2") // another project's run: p1's notice stays
        assertEquals("3 fichiers restaurés", board.notice.value)
        board.clear("p1") // p1's next run
        assertNull(board.notice.value)
        assertNull(board.forProject("p1", board.notice.value))
    }

    @Test fun aResumedSubmittedRunNeverStartsLaxerThanItsSubmittedMode() {
        val all = ProjectApprovalMode.values()
        for (submitted in all) for (live in all) {
            val m = OutlawEngineWiring.resumedStartMode(submitted, live)
            assertTrue("$submitted/$live -> $m", m == submitted || m == live)
            assertTrue("$submitted/$live -> $m is never laxer than either", m == com.jarves.mh.outlaw.tool.ToolPolicy.stricter(m, submitted) && m == com.jarves.mh.outlaw.tool.ToolPolicy.stricter(m, live))
        }
        assertEquals(ProjectApprovalMode.DEMANDER, OutlawEngineWiring.resumedStartMode(ProjectApprovalMode.AUTO, ProjectApprovalMode.DEMANDER))
        assertEquals(ProjectApprovalMode.DEMANDER, OutlawEngineWiring.resumedStartMode(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.AUTO))
        assertEquals(ProjectApprovalMode.PLAN, OutlawEngineWiring.resumedStartMode(ProjectApprovalMode.PLAN, ProjectApprovalMode.AUTO))
    }

    @Test fun theNativeBridgeIsAmongTheBridgesWhoseEventsReachTheChats() {
        // RV-W1 S5: the sixth collected bridge (W1b's real bug) — pinned at its one collection site in VmRunHost.start().
        val src = listOf(File("src/main/java/com/jarves/mh/ui/VmRunHost.kt"), File("app/src/main/java/com/jarves/mh/ui/VmRunHost.kt")).first { it.exists() }.readText()
        val line = src.lines().single { it.contains("listOf(") && it.contains(".forEach { bridge ->") }
        for (b in listOf("vm.claudeRuntime", "vm.dshRuntime", "vm.antigravityRuntime", "vm.cursorRuntime", "vm.copilotRuntime", "vm.outlaw.bridge")) {
            assertTrue("$b is collected into sessions.dispatch", line.contains(b))
        }
        // v22-ag: each event is dispatched first; Antigravity's end of turn then refreshes its /usage rows.
        // F5 R3 N-M4 (CRITIC_F5_R2): the one thing allowed before the dispatch is dropping a routine's own events — always,
        // never only « when no chat turn is live » (that let a Claude Code routine's text into a live Outlaw chat).
        val collect = src.substringAfter(".forEach { bridge ->").substringBefore("// Lane N's slot")
        assertTrue(collect, Regex("""bridge\.events\.collect \{ event ->\s*(//[^\n]*\s*)*if \(routineOwns\(bridge\.engine\)\) return@collect\s*sessions\.dispatch\(event\)""").containsMatchIn(collect))
        assertTrue("a routine's events are dropped whatever the chats do", !collect.contains("turnOwner"))
        val owns = src.substringAfter("fun routineOwns(").substringBefore("\n    }")
        assertTrue(owns, owns.contains("ownsBridge()"))
    }
}
