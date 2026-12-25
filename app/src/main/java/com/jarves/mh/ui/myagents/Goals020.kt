package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentGoal
import com.jarves.mh.outlaw.agents.AgentGoalStore
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

const val AGENT_GOALS_TAG = "v020-agent-goals"
const val AGENT_GOAL_ROW_TAG = "v020-agent-goal-"
const val AGENT_GOAL_MORE_TAG = "v020-agent-goal-more"
const val AGENT_GOAL_LINE_TAG = "v020-agent-goal-line"

/** T1: the store and the agent a goal block in the chat belongs to (null = not an agent chat: the line is not drawn). */
class GoalSink(val store: AgentGoalStore, val agentId: String)

val LocalGoalSink = staticCompositionLocalOf<GoalSink?> { null }

/** « 14:30 » today, « hier », else « 12 nov. » — the date of a goal's state. */
@Composable
fun goalWhen(at: Long, now: Long = System.currentTimeMillis()): String {
    val zone = java.time.ZoneId.systemDefault()
    val d = java.time.Instant.ofEpochMilli(at).atZone(zone)
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (d.toLocalDate()) {
        today -> java.lang.String.format(java.util.Locale.ROOT, "%02d:%02d", d.hour, d.minute)
        today.minusDays(1) -> stringResource(R.string.v020_goal_yesterday)
        else -> java.time.format.DateTimeFormatter.ofPattern("d MMM", androidx.compose.ui.platform.LocalConfiguration.current.locales[0]).format(d)
    }
}

/**
 * T1: the agent page's « Objectifs » tab — « Suivi » then « Objectifs »; a row is a tick + the title + its concrete dated
 * state; 5 rows per section, then « Voir 8 de plus ». T2: « Avancer » on an open goal asks the agent for a small plan.
 */
@Composable
fun AgentGoalsSection(goals: List<AgentGoal>, onDone: (AgentGoal, Boolean) -> Unit, onAdvance: ((AgentGoal) -> Unit)?, now: Long = System.currentTimeMillis()) {
    Column(Modifier.testTag(AGENT_GOALS_TAG)) {
        val follow = goals.filter { it.follow }
        val own = goals.filter { !it.follow }
        if (follow.isNotEmpty()) GoalList(stringResource(R.string.v020_goals_follow), follow, onDone, null, now)
        if (own.isNotEmpty()) GoalList(stringResource(R.string.v020_goals_title), own, onDone, onAdvance, now)
    }
}

@Composable
private fun GoalList(header: String, list: List<AgentGoal>, onDone: (AgentGoal, Boolean) -> Unit, onAdvance: ((AgentGoal) -> Unit)?, now: Long) {
    val c = OutlawTheme.colors
    var all by rememberSaveable(header) { mutableStateOf(false) }
    val shown = if (all) list else list.take(AgentGoalStore.SHOWN)
    InsetGroupedSection(header = header) {
        shown.forEachIndexed { i, g ->
            val doneLabel = stringResource(R.string.v020_goal_done)
            val openLabel = stringResource(R.string.v020_goal_open)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 12.dp).testTag(AGENT_GOAL_ROW_TAG + g.key),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Checkbox) { onDone(g, !g.done) }
                        .semantics { contentDescription = g.title; stateDescription = if (g.done) doneLabel else openLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    if (g.done) Box(Modifier.size(22.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                        Icon(OutlawIcons.Check, null, tint = c.onAccent, modifier = Modifier.size(14.dp))
                    } else Box(Modifier.size(22.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.10f)))
                }
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(
                        g.title, style = IosType.body, color = if (g.done) c.textSecondary else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textDecoration = if (g.done) TextDecoration.LineThrough else null,
                    )
                    val state = listOf(g.state, goalWhen(g.updatedAt, now)).filter { it.isNotBlank() }.joinToString(com.jarves.mh.ui.design.joinSeparator())
                    Text(state, style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (onAdvance != null && !g.done) {
                    Text(
                        stringResource(R.string.v020_goal_advance), style = IosType.footnote, color = c.accent,
                        modifier = Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(role = Role.Button) { onAdvance(g) }.padding(horizontal = 8.dp, vertical = 15.dp),
                    )
                }
            }
            if (i < shown.lastIndex || (!all && list.size > shown.size)) Box(Modifier.padding(start = 52.dp).fillMaxWidth().heightIn(max = 0.5.dp).background(c.border))
        }
        if (!all && list.size > shown.size) {
            val more = list.size - shown.size
            InsetGroupedRow(
                title = pluralStringResource(R.plurals.v020_goals_more, more, more),
                modifier = Modifier.testTag(AGENT_GOAL_MORE_TAG),
                divider = false,
                onClick = { all = true },
            )
        }
    }
}

/** T1: a goal block in the chat — one quiet line (« Objectif · Réserver le resto — Table trouvée »), the page updated. */
@Composable
fun AgentGoalLine(goal: AgentGoal, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val sink = LocalGoalSink.current ?: return
    LaunchedEffect(goal.key, goal.state, goal.done) { runCatching { sink.store.upsert(sink.agentId, goal) } }
    Row(
        modifier.fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).padding(vertical = 4.dp)
            .clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f)).padding(horizontal = 12.dp, vertical = 8.dp).testTag(AGENT_GOAL_LINE_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Target, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        val head = stringResource(if (goal.follow) R.string.v020_goal_line_follow else R.string.v020_goal_line)
        Text(com.jarves.mh.ui.design.joinParts(head, goal.title) + (if (goal.state.isNotBlank()) " — " + goal.state else ""), style = IosType.footnote, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
