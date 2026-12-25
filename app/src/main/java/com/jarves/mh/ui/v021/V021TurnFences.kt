package com.jarves.mh.ui.v021

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jarves.mh.ui.v021.turn.PlanBlock
import com.jarves.mh.ui.v021.turn.PlanParse
import com.jarves.mh.ui.v021.turn.ReportCard
import com.jarves.mh.ui.v021.turn.TasksBlock
import com.jarves.mh.ui.v021.turn.TurnFenceParse

/**
 * OUTLAW 0.2.1 — the turn-structure lane (T)'s in-thread blocks (see [V021Fences]). Owned by that lane only:
 * ```outlaw-tasks (the live task list), ```outlaw-report (« Compte rendu »), ```outlaw-plan (the plan to review).
 * A block that does not parse stays an ordinary code box (never an empty card).
 */
object V021TurnFences : FenceRenderer {
    const val TASKS = "outlaw-tasks"
    const val REPORT = "outlaw-report"
    const val PLAN = "outlaw-plan"

    override fun handles(language: String, code: String): Boolean = when (language) {
        TASKS -> TurnFenceParse.tasks(code) != null
        REPORT -> TurnFenceParse.report(code) != null
        PLAN -> PlanParse.parse(code) != null
        else -> false
    }

    @Composable
    override fun Render(language: String, code: String, scope: String?) {
        when (language) {
            TASKS -> remember(code) { TurnFenceParse.tasks(code) }?.let { TasksBlock(it) }
            REPORT -> remember(code) { TurnFenceParse.report(code) }?.let { ReportCard(it) }
            PLAN -> remember(code) { PlanParse.parse(code) }?.let { PlanBlock(it, scope ?: ("plan:" + code.hashCode())) }
        }
    }
}
