package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.hooks.ApprovalHistory
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File

/**
 * OUTLAW 0.2.5 item 4 (ORDERS_025; Guest's « Bluey » screenshots, inspi/x-refs/guest-bluey-1257/1-5.jpg): the agent's page.
 * Top: ✕ and share in two round buttons; the round avatar with a pencil; the name; « en ligne ». Then ONE white pill of five
 * icon tabs — Activité · Approbations · Ordinateur · Tâches planifiées · Identité — the open one a soft grey disc. Each tab
 * shows what already exists: the agent's runs, the approvals log (hooks/ApprovalHistory), its browser (the live card's
 * frame, « Ouvrir le navigateur ↗ » → the full-screen « Ordinateur »), its routines grouped Quotidien / Intervalle /
 * Hebdomadaire, and its soul and memory as two tall cards « ACCÉDER AVEC SOIN ».
 */
enum class AgentTab025 { ACTIVITY, APPROVALS, COMPUTER, SCHEDULED, IDENTITY }

const val P25_HEADER_TAG = "v025-agent-header"
const val P25_STATE_TAG = "v025-agent-state"
const val P25_CLOSE_TAG = "v025-agent-close"
const val P25_SHARE_TAG = "v025-agent-share"
const val P25_EDIT_TAG = "v025-agent-edit"
const val P25_TABS_TAG = "v025-agent-tabs"
const val P25_TAB_TAG = "v025-agent-tab-"
const val P25_ACTIVITY_ROW_TAG = "v025-agent-activity-row"
const val P25_APPROVAL_ROW_TAG = "v025-agent-approval-row"
const val P25_COMPUTER_TAG = "v025-agent-computer"
const val P25_OPEN_BROWSER_TAG = "v025-agent-open-browser"
const val P25_ROUTINE_ROW_TAG = "v025-agent-routine-row"
const val P25_NEW_ROUTINE_TAG = "v025-agent-new-routine"
const val P25_MODIFY_TAG = "v025-agent-modify"
const val P25_SOUL_TAG = "v025-agent-soul"
const val P25_MEMORY_TAG = "v025-agent-memory"

object AgentPage025 {
    enum class Group { DAILY, INTERVAL, WEEKLY, ONCE }

    fun groupOf(r: ScheduleRepeat): Group = when (r) {
        ScheduleRepeat.DAILY, ScheduleRepeat.WEEKDAYS -> Group.DAILY
        ScheduleRepeat.HOURLY -> Group.INTERVAL
        ScheduleRepeat.WEEKLY -> Group.WEEKLY
        ScheduleRepeat.ONCE -> Group.ONCE
    }

    /** Quotidien, Intervalle, Hebdomadaire, Une fois — in that order, empty groups left out, each group's routines by time. */
    fun routineGroups(routines: List<AgentRoutineUi>): List<Pair<Group, List<AgentRoutineUi>>> =
        Group.entries.mapNotNull { g ->
            routines.filter { groupOf(it.repeat) == g }.sortedWith(compareBy({ it.hour }, { it.minute })).takeIf { it.isNotEmpty() }?.let { g to it }
        }

    /** The agent's own answers on its cards (its space is its project slug), newest first, at most [max]. */
    fun approvals(dir: File, slug: String, max: Int = 50): List<ApprovalHistory.Entry> =
        ApprovalHistory.recent(dir, slug).take(max)

    /** Across the projects the agent worked in (an agent's chat answers its cards under its task's project). */
    fun approvals(dir: File, slugs: Collection<String>, max: Int = 50): List<ApprovalHistory.Entry> {
        val wanted = slugs.filter { it.isNotBlank() }.toSet()
        if (wanted.isEmpty()) return emptyList()
        return ApprovalHistory.recent(dir).filter { it.slug in wanted }.take(max)
    }

    fun isToday(at: Long, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Boolean =
        java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate() == java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    /** « 29 oct. » in the device's language. */
    fun day(at: Long, locale: java.util.Locale = java.util.Locale.getDefault()): String =
        java.time.format.DateTimeFormatter.ofPattern("d MMM", locale).format(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()))

    fun clock(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)
}

private fun AgentTab025.icon(): ImageVector = when (this) {
    AgentTab025.ACTIVITY -> OutlawIcons.Activity
    AgentTab025.APPROVALS -> OutlawIcons.ShieldCheck
    AgentTab025.COMPUTER -> OutlawIcons.Monitor
    AgentTab025.SCHEDULED -> OutlawIcons.Clock
    AgentTab025.IDENTITY -> OutlawIcons.User
}

private fun AgentTab025.label(): Int = when (this) {
    AgentTab025.ACTIVITY -> R.string.v025_page_tab_activity
    AgentTab025.APPROVALS -> R.string.v025_page_tab_approvals
    AgentTab025.COMPUTER -> R.string.v025_page_tab_computer
    AgentTab025.SCHEDULED -> R.string.v025_page_tab_scheduled
    AgentTab025.IDENTITY -> R.string.v025_page_tab_identity
}

/** A 44 dp round button (soft fill, hairline) inside a 48 dp target. */
@Composable
internal fun AgentPage025RoundButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        // 0.2.6 polish (root): 48 × 48 dp even in the 44 dp top bar (requiredSize: the bar does not squeeze the target).
        Modifier.requiredSize(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (c.isDark) c.surfaceRaised else Color.White).border(0.5.dp, c.border, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = c.textPrimary, modifier = Modifier.size(20.dp)) }
    }
}

@Composable
fun AgentPage025Header(agent: PersonalAgent, running: Boolean, onClose: () -> Unit, onShare: (() -> Unit)?, onEdit: (() -> Unit)?, buttons: Boolean = true) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).testTag(P25_HEADER_TAG), horizontalAlignment = Alignment.CenterHorizontally) {
        // In the agent screen the ✕ and share ride the top bar (buttons = false), so they stay put while the page scrolls.
        if (buttons) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AgentPage025RoundButton(OutlawIcons.Close, stringResource(R.string.v025_page_close), P25_CLOSE_TAG, onClose)
            Spacer(Modifier.weight(1f))
            if (onShare != null) AgentPage025RoundButton(OutlawIcons.Share, stringResource(R.string.v025_page_share), P25_SHARE_TAG, onShare)
        }
        Box(Modifier.size(104.dp).testTag(AGENT_PAGE_MASCOT_TAG), contentAlignment = Alignment.Center) {
            Box(Modifier.size(96.dp).clip(CircleShape).background(c.accentContainer), contentAlignment = Alignment.Center) {
                AgentAvatar(
                    agent, 88.dp, running = running,
                    state = if (running) com.jarves.mh.ui.agents.AgentMotion.State.WORKING else com.jarves.mh.ui.agents.AgentMotion.State.IDLE,
                )
            }
            if (onEdit != null) {
                val label = stringResource(R.string.v025_page_edit_avatar, agent.name)
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = 8.dp, y = 4.dp).size(48.dp).clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onEdit).semantics { contentDescription = label }.testTag(P25_EDIT_TAG),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(if (c.isDark) c.surfaceRaised else Color.White).border(0.5.dp, c.border, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(OutlawIcons.Pencil, null, tint = c.textPrimary, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            agent.name, style = IosType.title2.copy(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.W700, textAlign = TextAlign.Center),
            color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().semantics { heading() }.testTag(AGENT_HEADER_NAME_TAG),
        )
        Text(
            stringResource(if (running) R.string.v025_page_working else R.string.v025_page_online),
            style = IosType.subheadline, color = c.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 2.dp).testTag(P25_STATE_TAG),
        )
    }
}

@Composable
fun AgentPage025Tabs(selected: AgentTab025, onSelect: (AgentTab025) -> Unit) {
    val c = OutlawTheme.colors
    val track = RoundedCornerShape(30.dp)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = 12.dp)
            .clip(track).background(if (c.isDark) c.surfaceRaised else Color.White).border(0.5.dp, c.border, track)
            .padding(4.dp).selectableGroup().testTag(P25_TABS_TAG),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        AgentTab025.entries.forEach { tab ->
            val on = tab == selected
            val label = stringResource(tab.label())
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(26.dp))
                    .background(if (on) c.textPrimary.copy(alpha = if (c.isDark) 0.14f else 0.07f) else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(tab) })
                    .semantics { contentDescription = label }
                    .testTag(P25_TAB_TAG + tab.name.lowercase()),
                contentAlignment = Alignment.Center,
            ) { Icon(tab.icon(), null, tint = if (on) c.textPrimary else c.textSecondary, modifier = Modifier.size(22.dp)) }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = IosType.title3.copy(fontWeight = FontWeight.W700), color = OutlawTheme.colors.textPrimary,
        modifier = Modifier.fillMaxWidth().padding(start = IosMetrics.layoutMargin, end = IosMetrics.layoutMargin, top = 8.dp, bottom = 6.dp).semantics { heading() },
    )
}

@Composable
private fun QuietLine(text: String) {
    Text(text, style = IosType.subheadline, color = OutlawTheme.colors.textSecondary, modifier = Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = 12.dp))
}

/** A row: a round tinted icon, the title, a grey line, the time / status at the end. */
@Composable
private fun PageRow(icon: ImageVector, title: String, sub: String?, trailing: String?, tag: String, tint: Color? = null, chevron: Boolean = false, onClick: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = IosMetrics.layoutMargin, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background((tint ?: c.accent).copy(alpha = if (c.isDark) 0.22f else 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = tint ?: c.accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = IosType.body.copy(fontWeight = FontWeight.W600, textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) Text(sub, style = IosType.subheadline.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) Text(trailing, style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(start = 8.dp))
        if (chevron) Icon(OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.padding(start = 4.dp).size(18.dp))
    }
}

const val P25_LINEAGE_TAG = "v025-agent-lineage"
const val P25_ROUTINE_PANEL_TAG = "v025-routine-panel"
const val P25_ROUTINE_PAUSE_TAG = "v025-routine-pause"
const val P25_ROUTINE_TEST_TAG = "v025-routine-test"
const val P25_ROUTINE_DELETE_TAG = "v025-routine-delete"

/** One line of the lineage: a name and its state (threebot m-bot.webp: the agent, then its subagents, a dot each). */
data class Lineage025(val name: String, val state: State) { enum class State { WORKING, DONE, IDLE } }

/**
 * 0.2.5 (threebot merge, root 12:23 UTC): « Lignée » on Activité — the agent itself with its state dot, then its subagents
 * (indented, a dot each) when its engine reports any.
 */
@Composable
fun AgentLineage025(agent: PersonalAgent, running: Boolean, subagents: List<Lineage025> = emptyList()) {
    SectionTitle(stringResource(R.string.v025_page_lineage))
    Column(Modifier.fillMaxWidth().testTag(P25_LINEAGE_TAG)) {
        LineageRow(agent.name, if (running) Lineage025.State.WORKING else Lineage025.State.IDLE, indent = false, agent = agent)
        subagents.forEach { LineageRow(it.name, it.state, indent = true, agent = null) }
    }
}

@Composable
private fun LineageRow(name: String, state: Lineage025.State, indent: Boolean, agent: PersonalAgent?) {
    val c = OutlawTheme.colors
    val (word, dot) = when (state) {
        Lineage025.State.WORKING -> stringResource(R.string.v025_page_state_working) to c.success
        Lineage025.State.DONE -> stringResource(R.string.v025_page_state_done) to c.accent
        Lineage025.State.IDLE -> stringResource(R.string.v025_page_state_idle) to c.textTertiary
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = IosMetrics.layoutMargin + if (indent) 28.dp else 0.dp, end = IosMetrics.layoutMargin)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (agent != null) AgentAvatar(agent, 32.dp) else Box(Modifier.size(32.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
            Icon(OutlawIcons.Bot, null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(name, style = IosType.body.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(6.dp))
        Text(word, style = IosType.footnote, color = c.textSecondary)
    }
}

/** Activité — « Aujourd'hui » then « Plus tôt »: the agent's runs, a tap opens the task's chat. */
@Composable
fun AgentActivity025(lines: List<AgentActivity.Line>, onOpen: (projectId: String, chatId: String) -> Unit, now: Long = System.currentTimeMillis()) {
    val today = lines.filter { it.running || it.startedAt <= 0L || AgentPage025.isToday(it.startedAt, now) }
    val earlier = lines - today.toSet()
    SectionTitle(stringResource(R.string.v025_page_today))
    if (today.isEmpty()) QuietLine(stringResource(R.string.v025_page_activity_empty))
    val running = stringResource(R.string.v025_page_running)
    today.forEach { l ->
        PageRow(if (l.running) OutlawIcons.Loader else OutlawIcons.CheckCircle, l.title, if (l.running) running else null, l.whenLabel, P25_ACTIVITY_ROW_TAG) { onOpen(l.projectId, l.chatId) }
    }
    if (earlier.isNotEmpty()) {
        SectionTitle(stringResource(R.string.v025_page_earlier))
        earlier.take(20).forEach { l -> PageRow(OutlawIcons.CheckCircle, l.title, null, l.whenLabel, P25_ACTIVITY_ROW_TAG) { onOpen(l.projectId, l.chatId) } }
    }
}

/** Approbations — « Historique des approbations »: the question, « Approuvé · 29 oct. ». */
@Composable
fun AgentApprovals025(entries: List<ApprovalHistory.Entry>) {
    val c = OutlawTheme.colors
    SectionTitle(stringResource(R.string.v025_page_approvals_title))
    if (entries.isEmpty()) QuietLine(stringResource(R.string.v025_page_approvals_empty))
    entries.forEach { e ->
        val (word, tint) = when (e.outcome) {
            ApprovalHistory.Outcome.ALLOWED -> stringResource(R.string.v025_page_outcome_allowed) to c.success
            ApprovalHistory.Outcome.ALWAYS -> stringResource(R.string.v025_page_outcome_always) to c.success
            ApprovalHistory.Outcome.REFUSED -> stringResource(R.string.v025_page_outcome_refused) to c.danger
            ApprovalHistory.Outcome.EXPIRED -> stringResource(R.string.v025_page_outcome_expired) to c.textSecondary
        }
        val icon = when (e.category.lowercase()) {
            "network", "web", "browser" -> OutlawIcons.Globe
            "mail" -> OutlawIcons.Mail
            "exec", "command", "shell" -> OutlawIcons.Terminal
            "file", "write" -> OutlawIcons.File
            else -> OutlawIcons.ShieldCheck
        }
        PageRow(icon, e.what, stringResource(R.string.v025_page_outcome_line, word, AgentPage025.day(e.at)), null, P25_APPROVAL_ROW_TAG, tint = tint)
    }
}

/** Ordinateur — the agent's browser in a light accent-tint panel; « Ouvrir le navigateur ↗ » opens the full screen. */
@Composable
fun AgentComputer025(agent: PersonalAgent, onOpenBrowser: () -> Unit) {
    val c = OutlawTheme.colors
    val screen by com.jarves.mh.outlaw.devtools.LiveComputer.screen.collectAsState()
    val panel = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = 8.dp)
            .clip(panel).background(c.accentContainer.copy(alpha = if (c.isDark) 0.55f else 1f)).padding(16.dp).testTag(P25_COMPUTER_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 11f).clip(RoundedCornerShape(16.dp)).background(if (c.isDark) c.surface else Color.White).border(0.5.dp, c.border, RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val frame = screen?.frame?.takeIf { it.isFile }
            val bmp = remember(frame?.path, screen?.frameAt) { frame?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmapCompat() }.getOrNull() } }
            if (bmp != null) {
                androidx.compose.foundation.Image(bmp, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                    AgentAvatar(agent, 56.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.v025_page_computer_idle, agent.name), style = IosType.subheadline, color = c.textSecondary, textAlign = TextAlign.Center)
                }
            }
        }
        // The site under the page, never over it (in Arabic a chip at the start covered the page's title).
        screen?.host?.let { host ->
            Text(host, style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(c.primary)
                .clickable(role = Role.Button, onClick = onOpenBrowser).padding(horizontal = 22.dp).testTag(P25_OPEN_BROWSER_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.v025_page_open_browser), style = IosType.body.copy(fontWeight = FontWeight.W600), color = c.onPrimary)
            Spacer(Modifier.width(8.dp))
            Icon(OutlawIcons.ExternalLink, null, tint = c.onPrimary, modifier = Modifier.size(16.dp))
        }
    }
}

/** Tâches planifiées — Quotidien / Intervalle / Hebdomadaire, one row per routine (its time, its days). */
@Composable
fun AgentScheduled025(routines: List<AgentRoutineUi>, actions: AgentRoutineActions? = null, onNew: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    var panel by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val onOpen: ((AgentRoutineUi) -> Unit)? = actions?.let { { r: AgentRoutineUi -> panel = r.id } }
    routines.firstOrNull { it.id == panel }?.let { r ->
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { panel = null }, mediumDetent = true) {
            RoutinePanel025(r, actions!!, onDone = { panel = null })
        }
    }
    val groups = AgentPage025.routineGroups(routines)
    if (groups.isEmpty()) QuietLine(stringResource(R.string.v025_page_scheduled_empty))
    val days = java.time.format.TextStyle.FULL
    groups.forEach { (g, list) ->
        SectionTitle(stringResource(when (g) {
            AgentPage025.Group.DAILY -> R.string.v025_page_group_daily
            AgentPage025.Group.INTERVAL -> R.string.v025_page_group_interval
            AgentPage025.Group.WEEKLY -> R.string.v025_page_group_weekly
            AgentPage025.Group.ONCE -> R.string.v025_page_group_once
        }))
        list.forEach { r ->
            val sub = when (r.repeat) {
                ScheduleRepeat.DAILY -> stringResource(R.string.v025_page_every_day)
                ScheduleRepeat.WEEKDAYS -> stringResource(R.string.v025_page_weekdays)
                ScheduleRepeat.HOURLY -> stringResource(R.string.v025_page_every_hour)
                ScheduleRepeat.WEEKLY -> java.time.DayOfWeek.of(r.dayOfWeek.coerceIn(1, 7)).getDisplayName(days, java.util.Locale.getDefault()).replaceFirstChar { it.titlecase() }
                ScheduleRepeat.ONCE -> r.nextAt?.let { AgentPage025.day(it) }.orEmpty()
            }
            PageRow(
                OutlawIcons.Clock, r.name, sub, if (r.repeat == ScheduleRepeat.HOURLY) null else AgentPage025.clock(r.hour, r.minute), P25_ROUTINE_ROW_TAG,
                tint = if (r.enabled) null else c.textTertiary, chevron = onOpen != null, onClick = onOpen?.let { o -> { o(r) } },
            )
        }
    }
    if (onNew != null) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onNew).padding(horizontal = IosMetrics.layoutMargin).testTag(P25_NEW_ROUTINE_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(OutlawIcons.Plus, null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.v025_page_new_task), style = IosType.body, color = c.accent)
        }
    }
}

/** threebot routine-panel.webp: the routine, when it runs, then « Pause » / « Supprimer » and « Tester » (run now). */
@Composable
fun RoutinePanel025(r: AgentRoutineUi, actions: AgentRoutineActions, onDone: () -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp).testTag(P25_ROUTINE_PANEL_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(c.accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Icon(OutlawIcons.Clock, null, tint = c.accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = IosType.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val group = stringResource(when (AgentPage025.groupOf(r.repeat)) {
                    AgentPage025.Group.DAILY -> R.string.v025_page_group_daily
                    AgentPage025.Group.INTERVAL -> R.string.v025_page_group_interval
                    AgentPage025.Group.WEEKLY -> R.string.v025_page_group_weekly
                    AgentPage025.Group.ONCE -> R.string.v025_page_group_once
                })
                Text(
                    if (!r.enabled) stringResource(R.string.v025_routine_paused)
                    else if (r.repeat == ScheduleRepeat.HOURLY) stringResource(R.string.v025_page_every_hour)
                    else stringResource(R.string.v025_routine_at, group, AgentPage025.clock(r.hour, r.minute)),
                    style = IosType.subheadline, color = c.textSecondary,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PanelButton(stringResource(if (r.enabled) R.string.v025_routine_pause else R.string.v025_routine_resume), if (r.enabled) OutlawIcons.Pause else OutlawIcons.Play, P25_ROUTINE_PAUSE_TAG, tonal = true, modifier = Modifier.weight(1f)) {
                actions.onToggle(r.id, !r.enabled); onDone()
            }
            PanelButton(stringResource(R.string.v025_routine_delete), OutlawIcons.Trash, P25_ROUTINE_DELETE_TAG, tonal = true, danger = true, modifier = Modifier.weight(1f)) {
                actions.onDelete(r.id); onDone()
            }
            PanelButton(stringResource(R.string.v025_routine_test), OutlawIcons.Play, P25_ROUTINE_TEST_TAG, tonal = false, modifier = Modifier.weight(1f)) {
                actions.onTest(r.id); onDone()
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PanelButton(label: String, icon: ImageVector, tag: String, tonal: Boolean, modifier: Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val fill = if (tonal) c.textPrimary.copy(alpha = if (c.isDark) 0.12f else 0.06f) else c.primary
    val ink = if (!tonal) c.onPrimary else if (danger) c.danger else c.textPrimary
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(fill).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp).testTag(tag),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Identité — the name, « Modifier », then SOUL and SOUVENIR side by side: tall cards « ACCÉDER AVEC SOIN ». */
@Composable
fun AgentIdentity025(agent: PersonalAgent, onModify: () -> Unit, onOpenSoul: () -> Unit, onOpenMemory: () -> Unit, soulAt: Long? = null, memoryAt: Long? = null) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin, vertical = 8.dp)) {
        Text(agent.name, style = IosType.title3.copy(fontWeight = FontWeight.W700), color = c.textPrimary, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(c.textPrimary.copy(alpha = if (c.isDark) 0.12f else 0.06f))
                .clickable(role = Role.Button, onClick = onModify).testTag(P25_MODIFY_TAG),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.v025_page_modify), style = IosType.body.copy(fontWeight = FontWeight.W600), color = c.textPrimary) }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CareCard(
                stringResource(R.string.v025_page_soul), soulAt, OutlawIcons.Star,
                Brush.verticalGradient(listOf(Color(0xFFF6D2DC), Color(0xFFB98A7A))), Color(0xFF3B1F1A), P25_SOUL_TAG, onOpenSoul, Modifier.weight(1f),
            )
            CareCard(
                stringResource(R.string.v025_page_memory), memoryAt, OutlawIcons.Brain,
                Brush.verticalGradient(listOf(Color(0xFFD6EFC9), Color(0xFF6E9E5C))), Color(0xFF15301A), P25_MEMORY_TAG, onOpenMemory, Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun CareCard(title: String, at: Long?, icon: ImageVector, fill: Brush, ink: Color, tag: String, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.aspectRatio(0.62f).clip(shape).background(fill).clickable(role = Role.Button, onClick = onClick).padding(16.dp).testTag(tag),
    ) {
        Text(title, style = IosType.title2.copy(fontWeight = FontWeight.W800, letterSpacing = 1.sp), color = ink)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.v025_page_handle_with_care), style = IosType.caption2.copy(fontWeight = FontWeight.W700, letterSpacing = 0.8.sp), color = ink.copy(alpha = 0.75f))
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(at?.let { AgentPage025.day(it) }.orEmpty(), style = IosType.footnote, color = ink.copy(alpha = 0.8f), modifier = Modifier.weight(1f))
            Box(Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = ink, modifier = Modifier.size(16.dp))
            }
        }
    }
}

private fun android.graphics.Bitmap.asImageBitmapCompat(): androidx.compose.ui.graphics.ImageBitmap = asImageBitmap()
