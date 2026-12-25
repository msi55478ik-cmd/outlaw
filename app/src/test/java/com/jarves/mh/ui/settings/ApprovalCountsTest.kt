package com.jarves.mh.ui.settings

import com.jarves.mh.hooks.ProjectApprovalMode.AUTO
import com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER
import com.jarves.mh.hooks.ProjectApprovalMode.PLAN
import org.junit.Assert.assertEquals
import org.junit.Test

/** « Demander · 3 · Auto · 1 »: safe modes first, unused modes left out, empty when there is no project. */
class ApprovalCountsTest {
    @Test fun countsInSafeFirstOrder() {
        assertEquals(listOf(DEMANDER to 3, AUTO to 1), approvalCounts(listOf(AUTO, DEMANDER, DEMANDER, DEMANDER)))
        assertEquals(listOf(DEMANDER to 1, PLAN to 1, AUTO to 1), approvalCounts(listOf(PLAN, AUTO, DEMANDER)))
    }

    @Test fun noProjectNoCounts() {
        assertEquals(emptyList<Pair<Any, Int>>(), approvalCounts(emptyList()))
    }

    @Test fun uiCountsFollowRows() {
        val ui = ProjectsApprovalsUi(rows = listOf(ProjectApprovalRow("a", "A", PLAN), ProjectApprovalRow("b", "B", PLAN)))
        assertEquals(listOf(PLAN to 2), ui.counts)
    }
}
