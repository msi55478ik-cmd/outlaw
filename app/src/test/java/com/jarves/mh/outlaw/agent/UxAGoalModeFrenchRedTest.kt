package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.tool.ToolGate
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UxA FA-1 (FEATURE_AUDIT #74), red-first on 3f049946: the goal check speaks French like the rest of the app. On
 * 3f049946 a goal with no checker came back as « no way to check … here » and the verifier's failures as « the goal
 * checker did not finish » — English text shown in a French chat.
 */
class UxAGoalModeFrenchRedTest {
    @Test fun aGoalWithNoCheckerIsExplainedInFrench() = runBlocking {
        val v = GoalMode(RecordingExec(), ToolGate(H4Port(), 2_000), { ProjectApprovalMode.AUTO }, null)
            .check(H4.ctx(), GoalSpec("le site est joli", 3))
        assertTrue(v.toString(), v is GoalVerdict.NotMet)
        val text = (v as GoalVerdict.NotMet).evidence
        assertTrue(text, text.startsWith("impossible de vérifier « le site est joli » ici"))
    }

    /** Source guard over the real file: no English verdict left (the verifier paths need a live sub-agent run). */
    @Test fun noEnglishVerdictLeft() {
        val src = File("src/main/java/com/jarves/mh/outlaw/agent/GoalMode.kt")
        assertTrue("run from the app module: ${src.absolutePath}", src.isFile)
        val hits = src.readLines().mapIndexedNotNull { i, l ->
            if (listOf("no way to check", "goal checker", "was not run").any { it in l }) "${i + 1}: ${l.trim()}" else null
        }
        assertEquals("English verdicts: $hits", emptyList<String>(), hits)
    }
}
