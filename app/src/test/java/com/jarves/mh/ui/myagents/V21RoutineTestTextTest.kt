package com.jarves.mh.ui.myagents

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.TaskSchedule
import org.junit.Assert.assertEquals
import org.junit.Test

/** STOP critic R2 N2 / R3 S4(d): « Tester » runs what was typed — as is for a v21 routine, split out for a beta2 one. */
class V21RoutineTestTextTest {
    private fun routine(prompt: String, agentId: String?) = TaskSchedule(
        id = "r1", projectId = "p1", chatId = "c1", title = "Relire", prompt = prompt,
        mode = ProjectApprovalMode.DEMANDER, hour = 9, minute = 0, repeat = ScheduleRepeat.DAILY, agentId = agentId,
    )

    @Test fun aV21RoutineRunsItsTextAsIs_evenWhenItContainsTheTaskMarker() {
        val typed = "Copie ce modèle :\nTâche :\nrelis le README"
        assertEquals(typed, routineTestText(routine(typed, agentId = "a1")))
    }

    @Test fun aBeta2RoutineRunsTheInstructionOfItsComposedBrief() {
        val composed = AgentBrief.compose(PersonalAgent(id = "a1", name = "Jules", role = "Relecteur"), "", "relis le README")
        assertEquals("relis le README", routineTestText(routine(composed, agentId = null)))
    }

    @Test fun aBlankTextFallsBackToTheTitle() {
        assertEquals("Relire", routineTestText(routine("  ", agentId = "a1")))
    }
}
