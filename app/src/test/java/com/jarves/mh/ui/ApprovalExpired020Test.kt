package com.jarves.mh.ui

import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.ToolRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** OUTLAW 0.2.0: an in-chat card that leaves without the person's answer is « Expirée · refusée » — never an allow. */
class ApprovalExpired020Test {
    private fun req(id: String) = ToolRequest(approvalId = id, sessionId = "s", toolName = "Bash", explanation = "", commandPreview = "npm install", risk = RiskLevel.REVIEW)

    @Test fun goneWithoutAnAnswerIsExpired() {
        assertEquals(InlineApproval.Outcome.EXPIRED, InlineApproval.outcomeWhenGone(req("a"), null, emptyMap()))
        assertEquals(InlineApproval.Outcome.EXPIRED, InlineApproval.outcomeWhenGone(req("a"), req("b"), emptyMap()))
    }

    @Test fun answeredCardsKeepThePersonsAnswer() {
        assertEquals(InlineApproval.Outcome.ALLOWED, InlineApproval.outcomeWhenGone(req("a"), null, mapOf("a" to InlineApproval.Outcome.ALLOWED)))
        assertEquals(InlineApproval.Outcome.MYSELF, InlineApproval.outcomeWhenGone(req("a"), null, mapOf("a" to InlineApproval.Outcome.MYSELF)))
        assertNull("still on screen", InlineApproval.outcomeWhenGone(req("a"), req("a"), emptyMap()))
        assertNull("nothing before", InlineApproval.outcomeWhenGone(null, req("a"), emptyMap()))
        assertEquals("npm install", InlineApproval.shortWhat(req("a")))
    }
}
