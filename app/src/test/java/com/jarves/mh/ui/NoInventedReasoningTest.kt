package com.jarves.mh.ui

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.session.ChatSessionState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * F4 (audit C #32): the « Réflexion » line carries the engine's own reasoning or nothing. Red on 7e937c75: each send seeded
 * « L’utilisateur demande : « … ». Claude Code choisit la prochaine étape utile. » and « Compréhension de ta demande ·
 * Préparation d’un plan sûr », and a reasoning-progress tick re-seeded the same template.
 */
class NoInventedReasoningTest {
    private val reducer = AgentTurnReducer(object : TurnStrings {
        override fun str(id: Int, vararg args: Any) = "s$id"
        override fun agentTitle(kind: AgentKind) = kind.name
        override fun providerTitle(kind: ProviderKind) = kind.name
    }) { 10_000L }

    private fun src(path: String) = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve(path).readText()

    @Test fun aSendSeedsAThinkLineWithNoText() {
        val send = src("com/jarves/mh/session/ChatSession.kt")
        assertFalse("vm_preparing_safe_plan" in send)
        assertFalse("requestPlanningSummary" in send)
    }

    @Test fun reasoningProgressDoesNotWriteATemplate() {
        val running = ChatSessionState(isRunning = true, activeSessionId = "s1", currentTaskRequest = "Corrige le bug",
            liveProcess = listOf(ActivityItem("Think", "", false, kind = ActivityKind.THINK)))
        val s = reducer.reduce(running, RuntimeEvent.ReasoningProgress("s1", 128), false)
        assertEquals("", s.liveProcess.single { it.kind == ActivityKind.THINK }.detail)
    }

    @Test fun theEnginesOwnSummaryIsWhatTheLineShows() {
        val running = ChatSessionState(isRunning = true, activeSessionId = "s1",
            liveProcess = listOf(ActivityItem("Think", "", false, kind = ActivityKind.THINK)))
        val s = reducer.reduce(running, RuntimeEvent.ReasoningSummary("s1", "Je lis le test qui échoue.", blockId = 1L, startsNewBlock = true, isFinal = false), false)
        assertEquals("Je lis le test qui échoue.", s.liveProcess.single { it.kind == ActivityKind.THINK }.detail)
    }
}
