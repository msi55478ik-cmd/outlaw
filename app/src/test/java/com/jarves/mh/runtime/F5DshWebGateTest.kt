package com.jarves.mh.runtime

import com.jarves.mh.hooks.ApprovalLevel
import com.jarves.mh.hooks.ApprovalLevels
import com.jarves.mh.hooks.ProjectApprovalMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * F1 critic (beta 4), in F5's approvals area: DeepSeek Harness's web UI was gated on the old engine « Auto » mode, which no
 * screen saves any more, so it could never open. Red on beta 3: refusal() took a ProjectApprovalMode and refused every
 * project whose level the person set to Libre (its mode is « Demander »).
 */
class F5DshWebGateTest {
    @Test fun aProjectTheyPutInLibreOpensIt() {
        // What a project set to Libre on the new screen resolves to: engine mode « Demander », stored level Libre.
        val level = ApprovalLevels.effective(ProjectApprovalMode.DEMANDER, ApprovalLevel.LIBRE, null)
        assertNull(DshWebServer.refusal(installed = true, projectId = "p", level = level))
    }

    @Test fun prudentTheNewAutoPlanAndAFreeChatNeverOpenIt() {
        listOf(
            ApprovalLevels.effective(ProjectApprovalMode.DEMANDER, ApprovalLevel.PRUDENT, null),
            ApprovalLevels.effective(ProjectApprovalMode.DEMANDER, ApprovalLevel.AUTO, null),
            ApprovalLevels.effective(ProjectApprovalMode.PLAN, ApprovalLevel.LIBRE, null),
            ApprovalLevels.effective(ProjectApprovalMode.DEMANDER, ApprovalLevel.LIBRE, null, freeChat = true),
        ).forEach { assertEquals("$it", DshWebFailure.NOT_AUTO, DshWebServer.refusal(true, "p", it)) }
    }
}
