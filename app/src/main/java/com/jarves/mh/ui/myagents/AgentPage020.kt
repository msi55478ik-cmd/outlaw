package com.jarves.mh.ui.myagents

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.0 D2 (Muse / Dot profile pages): the agent's page under its mascot is four tabs — Activité · Permissions ·
 * Programmé · Mémoire — a segmented row of Lucide icons with their word; no sentence under any tab (AgentPageNoHelperB1R6Test).
 */
/** 0.2.0 T1: GOALS (« Objectifs ») shows only for an agent that has goals or things it follows. */
enum class AgentPageTab { ACTIVITY, GOALS, PERMISSIONS, SCHEDULED, MEMORY }

const val AGENT_PAGE_TABS_TAG = "v020-agent-page-tabs"
const val AGENT_PAGE_TAB_TAG = "v020-agent-page-tab-"
/** 0.2.2: the word (or glyph) of each segment (Sesame). */
const val AGENT_PAGE_TAB_CIRCLE_TAG = "v022f-agent-page-tab-circle-"
const val AGENT_ACTIVITY_TAG = "v020-agent-activity"
const val AGENT_ACTIVITY_LINE_TAG = "v020-agent-activity-line"
const val AGENT_ACTIVITY_STOP_TAG = "v020-agent-activity-stop"
const val AGENT_PERMISSIONS_TAG = "v020-agent-permissions"
const val AGENT_SCHEDULED_EMPTY_TAG = "v020-agent-scheduled-empty"

/** One connector the agent can use (the app's connectors are shared by every agent; the page shows them, read-only). */
data class AgentConnectorUi(val slot: String, val name: String, val remove: (() -> Unit)? = null)

private fun AgentPageTab.icon(): ImageVector = when (this) {
    AgentPageTab.ACTIVITY -> OutlawIcons.ListChecks
    AgentPageTab.GOALS -> OutlawIcons.Target
    AgentPageTab.PERMISSIONS -> OutlawIcons.Shield
    AgentPageTab.SCHEDULED -> OutlawIcons.Clock
    AgentPageTab.MEMORY -> OutlawIcons.Brain
}

private fun AgentPageTab.label(): Int = when (this) {
    AgentPageTab.ACTIVITY -> R.string.v020_tab_activity
    AgentPageTab.GOALS -> R.string.v020_tab_goals
    AgentPageTab.PERMISSIONS -> R.string.v020_tab_permissions
    AgentPageTab.SCHEDULED -> R.string.v020_tab_scheduled
    AgentPageTab.MEMORY -> R.string.v020_tab_memory
}

@Composable
fun AgentPageTabs(selected: AgentPageTab, goals: Boolean = false, onSelect: (AgentPageTab) -> Unit) {
    val c = OutlawTheme.colors
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    // OUTLAW 0.2.2 (Guest 5:28 AM: agent screens copy the agent apps — x-refs/a-agents/sesame-profile-01.jpg, Sesame's
    // « Activity | Apps | Agents »): ONE soft grey track of segments under the identity; the open one is a raised white pill
    // (lighter grey in dark), its word in the primary ink, the others grey. With five tabs (Objectifs) the words would cut
    // on a 360 dp phone, so the closed segments show their glyph and the open one, wider, keeps its word. 48 dp targets; TalkBack reads each name.
    val tabs = AgentPageTab.entries.filter { goals || it != AgentPageTab.GOALS }
    val words = tabs.size <= 4
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = IosMetrics.layoutMargin, vertical = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.textPrimary.copy(alpha = if (c.isDark) 0.10f else 0.055f))
            .padding(3.dp)
            .selectableGroup()
            .testTag(AGENT_PAGE_TABS_TAG),
    ) {
        tabs.forEach { tab ->
            val on = tab == selected
            val label = stringResource(tab.label())
            val fill by androidx.compose.animation.animateColorAsState(
                if (on) (if (c.isDark) c.textPrimary.copy(alpha = 0.16f) else c.background) else androidx.compose.ui.graphics.Color.Transparent,
                animationSpec = com.jarves.mh.ui.motion.M3Motion.colour(reduced), label = "agent-tab-fill",
            )
            // With five, the open segment is wider and keeps its word; the others show their glyph.
            val showWord = words || on
            Box(
                Modifier
                    // Each word gets the room it needs (« Permissions » is longer than « Mémoire »): no « Permiss… ».
                    .weight(if (words) label.length + 4f else if (on) 2.2f else 1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(fill)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(tab) })
                    .semantics { contentDescription = label }
                    .testTag(AGENT_PAGE_TAB_TAG + tab.name.lowercase()),
                contentAlignment = Alignment.Center,
            ) {
                if (showWord) Text(
                    label,
                    style = IosType.footnote.copy(fontWeight = if (on) FontWeight.W600 else FontWeight.W500),
                    color = if (on) c.textPrimary else c.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp).testTag(AGENT_PAGE_TAB_CIRCLE_TAG + tab.name.lowercase()),
                ) else Icon(tab.icon(), null, tint = if (on) c.send else c.textSecondary, modifier = Modifier.size(20.dp).testTag(AGENT_PAGE_TAB_CIRCLE_TAG + tab.name.lowercase()))
            }
        }
    }
}

/**
 * 0.2.0 D3: Activité — the running task on top (« Travaille sur … ») with a round 48 dp ■ « Arrêter » (the chat's own stop),
 * then past lines (« A travaillé sur … · hier »), each opening its chat; « Arrêté par toi » once stopped from here.
 */
@Composable
fun AgentActivitySection(
    lines: List<AgentActivity.Line>,
    stoppedByYou: Boolean,
    onStop: (() -> Unit)?,
    onOpen: (projectId: String, chatId: String) -> Unit,
    agent: com.jarves.mh.outlaw.agents.PersonalAgent? = null,
) {
    val c = OutlawTheme.colors
    if (lines.isEmpty() && !stoppedByYou) {
        EmptyTab(R.string.v022g_empty_activity_title, R.string.v022g_empty_activity)
        return
    }
    // 0.2.0 (carried): the task that runs is one compact card on top — its mascot (a soft pulse), what it does,
    // « depuis 2 min », ■ — and the journal below lists the rest.
    val live = lines.firstOrNull { it.running }?.takeIf { !stoppedByYou && agent != null }
    if (live != null && agent != null) {
        RunningTaskCard(agent, live, onStop, onOpen = { onOpen(live.projectId, live.chatId) })
        androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
    }
    val rest = if (live != null) lines - live else lines
    if (rest.isEmpty() && !stoppedByYou) return
    InsetGroupedSection(modifier = Modifier.testTag(AGENT_ACTIVITY_TAG)) {
        if (stoppedByYou) {
            InsetGroupedRow(
                title = stringResource(R.string.v020_activity_stopped),
                leading = { Icon(OutlawIcons.StopSquare, null, tint = c.textSecondary, modifier = Modifier.size(16.dp)) },
                divider = rest.isNotEmpty(),
                modifier = Modifier.testTag(AGENT_ACTIVITY_LINE_TAG),
            )
        }
        rest.forEachIndexed { i, line ->
            val running = line.running && !stoppedByYou
            InsetGroupedRow(
                title = stringResource(if (running) R.string.v020_activity_running else R.string.v020_activity_done, line.title),
                value = line.whenLabel.takeIf { !running && it.isNotBlank() },
                leading = {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (running) com.jarves.mh.ui.design.IosTileColors.green(c.isDark) else c.textTertiary))
                },
                trailing = if (running && onStop != null) ({ StopRound(onStop) }) else null,
                divider = i < rest.lastIndex,
                onClick = { onOpen(line.projectId, line.chatId) },
                modifier = Modifier.testTag(AGENT_ACTIVITY_LINE_TAG),
            )
        }
    }
}

const val RUNNING_CARD_TAG = "v020-running-card"
const val RUNNING_CARD_SINCE_TAG = "v020-running-card-since"

/** « depuis 2 min » / « à l’instant », updated once a minute (never every second). */
@Composable
internal fun sinceLabel(startedAt: Long): String? {
    val clock = com.jarves.mh.ui.LocalChatNow.current
    val minutes by androidx.compose.runtime.produceState(AgentActivity.sinceMinutes(startedAt, clock().toEpochMilli()), startedAt) {
        while (true) {
            kotlinx.coroutines.delay(AgentActivity.msToNextMinute(startedAt, clock().toEpochMilli()))
            value = AgentActivity.sinceMinutes(startedAt, clock().toEpochMilli())
        }
    }
    val m = minutes ?: return null
    if (m < 1) return stringResource(R.string.v020_since_now)
    // 0.2.2 polish A2 (MUST, Guest's capture « depuis 4227 min »): minutes, then hours, then days.
    val (unit, n) = com.jarves.mh.ui.design.RelativeTime.sinceUnit(m)
    return androidx.compose.ui.res.pluralStringResource(
        when (unit) {
            com.jarves.mh.ui.design.RelativeTime.Unit.MINUTES -> R.plurals.v020_since_minutes
            com.jarves.mh.ui.design.RelativeTime.Unit.HOURS -> R.plurals.v022e_since_hours
            com.jarves.mh.ui.design.RelativeTime.Unit.DAYS -> R.plurals.v022e_since_days
        },
        n, n,
    )
}

@Composable
fun RunningTaskCard(
    agent: com.jarves.mh.outlaw.agents.PersonalAgent,
    line: AgentActivity.Line,
    onStop: (() -> Unit)?,
    onOpen: () -> Unit,
) {
    val c = OutlawTheme.colors
    val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
    val pulse: androidx.compose.runtime.State<Float>? = if (reduced) null else {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "running-card").animateFloat(
            0f, 1f,
            androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1_000), androidx.compose.animation.core.RepeatMode.Reverse),
            label = "running-card-pulse",
        )
    }
    val since = if (line.startedAt > 0L) sinceLabel(line.startedAt) else null
    androidx.compose.foundation.layout.Row(
        Modifier
            .padding(horizontal = IosMetrics.layoutMargin)
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(com.jarves.mh.ui.design.ios.IosColors.groupedCell(c))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 12.dp, end = 4.dp)
            .testTag(RUNNING_CARD_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AgentAvatar(
            agent, 32.dp,
            Modifier.graphicsLayer { val k = 1f + 0.04f * (pulse?.value ?: 0f); scaleX = k; scaleY = k },
            running = false,
            state = com.jarves.mh.ui.agents.AgentMotion.State.WORKING,
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(line.title, style = IosType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W600), color = c.textPrimary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            since?.let { Text(it, style = IosType.footnote, color = c.textSecondary, maxLines = 1, modifier = Modifier.testTag(RUNNING_CARD_SINCE_TAG)) }
        }
        if (onStop != null) StopRound(onStop) else androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
    }
}

@Composable
private fun StopRound(onStop: () -> Unit) {
    val c = OutlawTheme.colors
    val label = stringResource(R.string.v020_activity_stop)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .selectable(selected = false, role = Role.Button, onClick = onStop)
            .semantics { contentDescription = label }
            .testTag(AGENT_ACTIVITY_STOP_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(c.textPrimary), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(c.background))
        }
    }
}

const val AGENT_NEVER_TAG = "v020-agent-never"

/**
 * 0.2.0 D4: Permissions — the connectors it can use (each: « Lit, demande avant d’agir » and « Retirer l’accès »), then
 * Internet and keys: « Demander à chaque fois », the only choice there is — never « Toujours » nor « 7 jours ».
 */
@Composable
fun AgentPermissionsSection(connectors: List<AgentConnectorUi>, never: List<String> = emptyList(), onAskRemove: (AgentConnectorUi) -> Unit) {
    Column(Modifier.testTag(AGENT_PERMISSIONS_TAG)) {
        // 0.2.0 Éclore EC2: what it never does, first — the person's own words, one line each.
        if (never.isNotEmpty()) {
            InsetGroupedSection(header = stringResource(R.string.v020_hatch_never), modifier = Modifier.testTag(AGENT_NEVER_TAG)) {
                never.forEachIndexed { i, line ->
                    InsetGroupedRow(
                        title = line,
                        leading = { Icon(com.jarves.mh.ui.design.OutlawIcons.Close, null, tint = OutlawTheme.colors.textSecondary, modifier = Modifier.size(18.dp)) },
                        divider = i < never.lastIndex,
                    )
                }
            }
        }
        if (connectors.isNotEmpty()) {
            InsetGroupedSection(header = stringResource(R.string.v020_perm_connectors)) {
                connectors.forEachIndexed { i, k ->
                    val id = com.jarves.mh.outlaw.connect.ConnectorId.of(k.slot)
                    InsetGroupedRow(
                        title = k.name,
                        value = stringResource(R.string.v020_perm_connector_value),
                        leading = id?.let { { com.jarves.mh.ui.connect.ConnectorTile(it, 29.dp) } },
                        divider = true,
                    )
                    if (k.remove != null) {
                        InsetGroupedRow(
                            title = stringResource(R.string.v020_perm_remove),
                            destructive = true,
                            divider = i < connectors.lastIndex,
                            onClick = { onAskRemove(k) },
                        )
                    }
                }
            }
        }
        // 0.2.3 (9, Phone Harness; AGENT_SCREENS_023 #26 after grokbot-permissions-03/-04): the phone control row — off until
        // the person turns it on in Android's accessibility settings (the row opens them); on, every action still asks.
        PhoneControlRow()
        InsetGroupedSection {
            InsetGroupedRow(title = stringResource(R.string.v020_perm_internet), value = stringResource(R.string.v020_perm_ask_each_time))
            InsetGroupedRow(title = stringResource(R.string.v020_perm_secrets), value = stringResource(R.string.v020_perm_ask_each_time), divider = false)
        }
    }
}

/**
 * A tab with nothing in it (x-refs/a-agents/sesame-profile-02.jpg, « Nothing scheduled »): one soft rounded card, a bold
 * title and ONE grey line under it, centred; nothing to tap.
 */
@Composable
fun EmptyTab(title: Int, line: Int) {
    val c = OutlawTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = IosMetrics.layoutMargin, vertical = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            // Light: a white card on the grey page (Sesame); dark: the raised grey.
            .background(if (c.isDark) c.surfaceRaised else c.background)
            .padding(horizontal = 24.dp, vertical = 28.dp)
            .testTag(AGENT_SCHEDULED_EMPTY_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(title), style = IosType.headline, color = c.textPrimary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(
            stringResource(line),
            style = IosType.subheadline,
            color = c.textSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

const val PHONE_CONTROL_ROW_TAG = "v023-phone-control-row"
const val PHONE_TURN_ON_TAG = "v024-phone-turn-on"

/** « Contrôle du téléphone · Activer › » (opens Android's accessibility settings) or « … · Demander à chaque fois ». */
@Composable
fun PhoneControlRow(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var on by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.jarves.mh.outlaw.connect.PhoneControlService.isOn(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        on = com.jarves.mh.outlaw.connect.PhoneControlService.isOn(context)
        onPauseOrDispose { }
    }
    InsetGroupedSection(header = stringResource(R.string.v023_phone_header), modifier = modifier.testTag(PHONE_CONTROL_ROW_TAG)) {
        val open = {
            runCatching {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Unit
        }
        InsetGroupedRow(
            title = stringResource(R.string.v023_phone_control),
            // 0.2.4 backlog 1: off, « Activer » is a real button in the app's one action colour (emerald), 48 dp; on, the state.
            value = if (on) stringResource(R.string.v020_perm_ask_each_time) else null,
            leading = { Icon(com.jarves.mh.ui.design.OutlawIcons.Phone, null, tint = OutlawTheme.colors.textSecondary, modifier = Modifier.size(18.dp)) },
            trailing = if (on) null else ({
                androidx.compose.material3.TextButton(
                    onClick = open,
                    modifier = Modifier.heightIn(min = 48.dp).testTag(PHONE_TURN_ON_TAG),
                    colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = OutlawTheme.colors.primary),
                ) {
                    Text(stringResource(R.string.v023_phone_turn_on), style = androidx.compose.material3.MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
                }
            }),
            divider = false,
            onClick = open,
        )
    }
}
