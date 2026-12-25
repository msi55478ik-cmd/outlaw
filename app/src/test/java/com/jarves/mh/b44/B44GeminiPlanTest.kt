package com.jarves.mh.b44

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.runtime.acp.AcpEngineGemini
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.runtime.acp.AcpTurnRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B4.4 gap #6, plan mode for Gemini CLI. What 4.3 already had (GAPS.md missed it): Plan opens the CLI's own « plan »
 * session mode and Outlaw's gate refuses anything but workspace reads. What was missing: Gemini CLI 0.65.0's plan mode
 * writes its plan to a file in its own plans folder and then calls `exit_plan_mode`; Outlaw's admin policy refuses that
 * write in plan mode (read-only means read-only), so the plan never reached the chat and « Exécuter ce plan » had nothing
 * to run. A Plan turn now tells the CLI to answer with the plan itself; the other modes and engines are unchanged.
 */
class B44GeminiPlanTest {
    @Test fun aPlanTurnAsksForThePlanInTheAnswer() {
        val note = AcpEngineGemini.GEMINI.planTurnNote
        assertNotNull("Gemini CLI has a plan-turn note", note)
        assertTrue("no plan file, no exit_plan_mode: ${note}", "exit_plan_mode" in note!! && "write" in note.lowercase())
        val prompt = AcpTurnRunner.planPrompt(AcpEngineGemini.GEMINI, ProjectApprovalMode.PLAN, "Ajoute le panier")
        assertTrue(prompt.startsWith(note))
        assertTrue(prompt.endsWith("Ajoute le panier"))
    }

    @Test fun otherModesAndEnginesAreUnchanged() {
        assertEquals("Ajoute le panier", AcpTurnRunner.planPrompt(AcpEngineGemini.GEMINI, ProjectApprovalMode.AUTO, "Ajoute le panier"))
        assertEquals("Ajoute le panier", AcpTurnRunner.planPrompt(AcpEngineGemini.GEMINI, ProjectApprovalMode.DEMANDER, "Ajoute le panier"))
        assertEquals("x", AcpTurnRunner.planPrompt(AcpEngines.CURSOR, ProjectApprovalMode.PLAN, "x"))
    }

    @Test fun planStillOpensTheClisPlanModeReadOnly() {
        assertEquals("plan", AcpEngineGemini.GEMINI.planModeId)
        assertTrue(AcpEngineGemini.GEMINI.planReadOnly)
    }
}
