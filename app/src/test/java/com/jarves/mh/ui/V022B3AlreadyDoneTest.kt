package com.jarves.mh.ui

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.ui.obsidian.ToolFailure
import com.jarves.mh.ui.v022.StepSummary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 B3 item 5 (audit 3 A3-10): stopping a task that had already finished is « Déjà terminée » in grey, not an error. */
class V022B3AlreadyDoneTest {
    private val stop = ActivityItem(title = "Manage task", detail = "kill a1b2", tool = "task_stop", failed = true, output = "Error: no such task a1b2 (already finished)")

    @Test fun anAlreadyFinishedTaskIsNotAFailure() {
        assertTrue(ToolFailure.isAlreadyDone(stop.tool, stop.output, stop.detail))
        assertFalse(StepSummary.of(stop).failed)
    }

    @Test fun aRealFailureStaysOne() {
        val real = stop.copy(output = "permission denied")
        assertFalse(ToolFailure.isAlreadyDone(real.tool, real.output, real.detail))
        assertTrue(StepSummary.of(real).failed)
    }

    @Test fun theRawHookTextIsAPlainSentence() {
        val why = ToolFailure.explain("Bash", "JSON hook \"jsonhook__outlaw-app\" failed", "npm test")
        assertTrue(why.reason == ToolFailure.Reason.INTERRUPTED)
        assertTrue(ToolFailure.isInternal("JSON hook \"jsonhook__outlaw-app\" failed"))
    }
}
