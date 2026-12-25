package com.jarves.mh.ui.myagents

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.outlaw.ux.AgentDailyBudget
import com.jarves.mh.outlaw.ux.BudgetCaps
import com.jarves.mh.outlaw.ux.EngineTexts
import com.jarves.mh.ui.OutlawBudgetCapEditor
import com.jarves.mh.ui.UxLive
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection

const val AGENT_DAY_BUDGET_TAG = "v025-agent-day-budget"

/**
 * 0.2.5 ROOT STEER 1 — the agent's own daily budget on its page (Approbations tab, beside what it may use): today's
 * spend in the meter's words and its cap; « Plafond » opens the project-cap editor (thousands of tokens, dollars,
 * megabytes; blank = none). Past the cap the agent is paused with the same « continuer ? » card as a project's cap.
 */
@Composable
fun AgentDayBudgetSection(agentId: String, budget: AgentDailyBudget? = UxLive.agentBudget.collectAsState().value) {
    if (budget == null) return
    val caps by budget.caps.collectAsState()
    val days by budget.days.collectAsState()
    val cap = caps[agentId] ?: BudgetCaps()
    val today = remember(days, agentId) { budget.line(agentId) }
    var edit by remember(agentId) { mutableStateOf(false) }
    InsetGroupedSection(header = stringResource(R.string.v025_agent_budget_title), modifier = Modifier.testTag(AGENT_DAY_BUDGET_TAG)) {
        InsetGroupedRow(title = stringResource(R.string.v025_agent_budget_today), value = today, divider = true)
        InsetGroupedRow(
            title = stringResource(R.string.v025_agent_budget_cap),
            value = if (cap.none) stringResource(R.string.v025_agent_budget_none) else capLine(cap),
            chevron = true,
            divider = false,
            onClick = { edit = true },
            modifier = Modifier.testTag(AGENT_DAY_BUDGET_TAG + "-cap"),
        )
        if (edit) OutlawBudgetCapEditor(cap, onSave = { budget.setCap(agentId, it) }, onClose = { edit = false })
    }
}

/** The cap in the meter's own words, only the axes the person set (« 50 k jetons », « 2,00 $ »). */
@Composable
internal fun capLine(cap: BudgetCaps, t: EngineTexts = EngineTexts.current): String {
    // The meter's pattern has one part per axis (tokens · Mo · $), each with its own positional argument.
    val parts = t.meter.split(" · ")
    val k = cap.maxTokens?.let { n -> if (n >= 1000) t.fmt(t.tokensK, n / 1000.0) else "$n" }
    val shown = listOfNotNull(
        k?.let { parts.getOrNull(0)?.let { p -> t.fmt(p, it, 0.0, 0.0) } },
        cap.maxMegabytes?.let { mb -> parts.getOrNull(1)?.let { p -> t.fmt(p, "", mb, 0.0) } },
        cap.maxCostMicros?.let { c -> parts.getOrNull(2)?.let { p -> t.fmt(p, "", 0.0, c / 1_000_000.0) } },
    )
    return com.jarves.mh.ui.design.joinParts(*shown.toTypedArray())
}
