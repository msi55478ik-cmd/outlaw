package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.ScheduleRunState
import com.jarves.mh.outlaw.run.TaskSchedule
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.motion.fadeInItem
import androidx.compose.material3.SegmentedButton
import androidx.compose.ui.graphics.compositeOver
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.theme.OutlawTheme

const val ROUTINE_DAYS_TAG = "f5_routine_days"
const val AGENT_ROUTINES_TAG = "ab2-agent-routines"

/** One routine of an agent as its page shows it (read from the app's schedules store). */
data class AgentRoutineUi(
    val id: String,
    val name: String,
    val repeat: ScheduleRepeat,
    val hour: Int,
    val minute: Int,
    val enabled: Boolean,
    /** The last runs, newest last: true = delivered, false = failed, null = still running. */
    val runs: List<Boolean?> = emptyList(),
    /** F5 (AUDIT A P1 #17): the day of a weekly routine (1 = Monday … 7 = Sunday). */
    val dayOfWeek: Int = 1,
    /** 0.2.0 J1: when it runs next (epoch ms), null when off or done. */
    val nextAt: Long? = null,
    /** 0.2.0 X3: runs only when a new mail matches these words (null = always). */
    val mailMatch: String? = null,
)

/** What a routine row and the « Nouvelle routine » sheet do (all real: the app's schedules, the agent's own run). */
class AgentRoutineActions(
    /**
     * name, instruction, hour, minute, repeat, day of week (1 = Monday … 7 = Sunday, used by « Chaque semaine ») → null
     * when created, else the reason it was not (shown in the sheet).
     */
    val onAdd: ((String, String, Int, Int, ScheduleRepeat, Int) -> String?)? = null,
    val onToggle: (id: String, on: Boolean) -> Unit = { _, _ -> },
    val onTest: (id: String) -> Unit = {},
    val onDelete: (id: String) -> Unit = {},
    /** 0.2.0 X3: like [onAdd] with the words a new mail must contain; null when no mailbox is connected. */
    val onAddMail: ((String, String, Int, Int, ScheduleRepeat, Int, String) -> String?)? = null,
)

/** 0.2.0 J1: the « Prochaine fois … » line of a routine. */
const val AGENT_ROUTINE_NEXT_TAG = "v020-routine-next"
/** 0.2.0 X1: the « En pause » line of a paused routine. */
/** 0.2.0 X3: the « Nouveau mail qui contient » field of the routine sheet. */
const val ROUTINE_MAIL_TAG = "v020-routine-mail"
const val AGENT_ROUTINE_PAUSED_TAG = "v020-routine-paused"

/** The routine's name without the « Agent · » prefix its schedule title carries. */
fun routineUi(s: TaskSchedule, agentName: String, now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): AgentRoutineUi = AgentRoutineUi(
    id = s.id,
    nextAt = if (s.enabled) com.jarves.mh.outlaw.run.ScheduleMath.nextAt(s, now, zone) else null,
    dayOfWeek = s.dayOfWeek,
    name = s.title.removePrefix("$agentName · ").ifBlank { s.title },
    repeat = s.repeat,
    hour = s.hour,
    minute = s.minute,
    enabled = s.enabled,
    mailMatch = s.mailMatch,
    runs = s.history.takeLast(6).map { r ->
        when (r.state) {
            ScheduleRunState.DELIVERED -> true
            ScheduleRunState.FAILED -> false
            ScheduleRunState.LAUNCHED -> if (r.interrupted) false else null
        }
    },
)

/** 0.2.0 J1: which day the next run falls on, seen from [now]: 0 = today, 1 = tomorrow, else the ISO weekday + 10. */
fun nextRunDay(nextAt: Long, now: Long, zone: java.time.ZoneId): Int {
    val d = java.time.Instant.ofEpochMilli(nextAt).atZone(zone).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (d) {
        today -> 0
        today.plusDays(1) -> 1
        else -> 10 + d.dayOfWeek.value
    }
}

/** 0.2.0 J1: « Prochaine fois demain à 08:00 ». */
@Composable
fun AgentRoutineUi.nextLabel(now: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String? {
    val at = nextAt ?: return null
    val t = java.time.Instant.ofEpochMilli(at).atZone(zone)
    val time = hhmm(t.hour, t.minute)
    return when (val day = nextRunDay(at, now, zone)) {
        0 -> stringResource(R.string.v020_next_today, time)
        1 -> stringResource(R.string.v020_next_tomorrow, time)
        else -> stringResource(R.string.v020_next_on, dayName(day - 10), time)
    }
}

private fun hhmm(h: Int, m: Int) = String.format(java.util.Locale.ROOT, "%02d:%02d", h, m)

@Composable
// F5 R3 N-M2: no engine suffix — since S7 a routine runs on its agent's own engine, the one the agent page already names.
fun AgentRoutineUi.whenLabel(): String = repeatLabel(repeat, hour, minute, dayOfWeek)

/** F5 (AUDIT A P1 #17): the weekday's name in the app's language (« lundi », « Monday », « الاثنين »). */
@Composable
private fun dayName(day: Int, style: java.time.format.TextStyle = java.time.format.TextStyle.FULL): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return java.time.DayOfWeek.of(day.coerceIn(1, 7)).getDisplayName(style, locale)
}

@Composable
private fun repeatLabel(repeat: ScheduleRepeat, hour: Int, minute: Int, dayOfWeek: Int): String {
    val t = hhmm(hour, minute)
    return when (repeat) {
        ScheduleRepeat.DAILY -> stringResource(R.string.ab2_r_daily, t)
        ScheduleRepeat.WEEKDAYS -> stringResource(R.string.ab2_r_weekdays, t)
        ScheduleRepeat.WEEKLY -> stringResource(R.string.f5_r_weekly_on, dayName(dayOfWeek), t)
        ScheduleRepeat.HOURLY -> stringResource(R.string.ab2_r_hourly)
        ScheduleRepeat.ONCE -> stringResource(R.string.ab2_r_once, t)
    }
}

/**
 * The « Routines » section of an agent's page: each routine (Actif, Tester, history) and « Nouvelle routine ». No footer and
 * no « not available » row (design critic B1 R3 MUST 1): the page does not emit this section when it can neither list nor add.
 */
@Composable
fun AgentRoutinesSection(routines: List<AgentRoutineUi>, actions: AgentRoutineActions, segmented: Boolean = false, onNew: () -> Unit) {
    val c = OutlawTheme.colors
    // OUTLAW 0.2.2 (ChatGPT « Planifiées », Hark video 2 routines): on the agent's page the list is split Actives /
    // En pause / Terminées by a Material 3 segmented button (the open segment on a soft emerald), one quiet line when empty.
    var segment by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(RoutineSegment.ACTIVE) }
    val shown = if (segmented) routines.filter { it.segment() == segment } else routines
    if (segmented) RoutineSegments(segment) { segment = it }
    // F5 (AUDIT A P2 #46): « Supprimer » asks first (it removed the schedule at once).
    var confirmDelete by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    routines.firstOrNull { it.id == confirmDelete }?.let { r ->
        com.jarves.mh.ui.settings.SettingsGlassDialog(
            title = stringResource(R.string.f5_routine_delete_title, r.name),
            confirm = stringResource(R.string.ab2_r_delete),
            destructive = true,
            onConfirm = { confirmDelete = null; actions.onDelete(r.id) },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { confirmDelete = null },
        )
    }
    InsetGroupedSection(header = stringResource(R.string.ab2_r_header), modifier = Modifier.testTag(AGENT_ROUTINES_TAG)) {
        if (segmented && shown.isEmpty()) Text(
            stringResource(R.string.v022f_sched_empty),
            style = IosType.body, color = c.textSecondary,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).testTag(AGENT_ROUTINES_EMPTY_SEGMENT_TAG),
        )
        shown.forEach { r ->
            Column(Modifier.fillMaxWidth().fadeInItem(r.id).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(29.dp).clip(ContinuousCornerShape(7.dp)).background(IosTileColors.orange(c.isDark)), contentAlignment = Alignment.Center) {
                        Icon(OutlawIcons.Clock, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = IosType.body, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(r.whenLabel(), style = IosType.footnote, color = c.textSecondary, maxLines = 1)
                        // 0.2.0 X1: a paused routine says so instead of its next time.
                        if (!r.enabled) Text(stringResource(R.string.v020_r_paused), style = IosType.footnote, color = c.textSecondary, maxLines = 1, modifier = Modifier.testTag(AGENT_ROUTINE_PAUSED_TAG))
                        r.mailMatch?.let { Text(stringResource(R.string.v020_r_mail_when, it), style = IosType.footnote, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        if (r.enabled) r.nextLabel()?.let { Text(it, style = IosType.footnote, color = c.textSecondary, maxLines = 1, modifier = Modifier.testTag(AGENT_ROUTINE_NEXT_TAG)) }
                    }
                    // 0.2.0 X1: « Pause » / « Reprendre » where the switch was.
                    Spacer(Modifier.width(8.dp))
                    if (r.enabled) SmallCapsule(stringResource(R.string.v020_r_pause), OutlawIcons.Pause) { actions.onToggle(r.id, false) }
                    else SmallCapsule(stringResource(R.string.v020_r_resume), OutlawIcons.Play) { actions.onToggle(r.id, true) }
                }
                if (r.runs.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.ab2_r_history), style = IosType.footnote, color = c.textTertiary)
                        r.runs.forEach { ok ->
                            val (icon, tint, label) = when (ok) {
                                true -> Triple(OutlawIcons.CheckCircle, IosTileColors.green(c.isDark), stringResource(R.string.ab2_r_run_ok))
                                false -> Triple(OutlawIcons.AlertTriangle, IosTileColors.red(c.isDark), stringResource(R.string.ab2_r_run_failed))
                                null -> Triple(OutlawIcons.Clock, c.textSecondary, stringResource(R.string.ab2_r_run_launched))
                            }
                            Icon(icon, label, tint = tint, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                // 0.2.0 X2: « Tester maintenant » · « Supprimer » (X1's Pause / Reprendre sits where the switch was).
                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallCapsule(stringResource(R.string.v020_r_test_now), OutlawIcons.Zap) { actions.onTest(r.id) }
                    SmallCapsule(stringResource(R.string.ab2_r_delete), OutlawIcons.Trash) { confirmDelete = r.id }
                }
            }
            Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(c.border))
        }
        if (actions.onAdd != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onNew).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(OutlawIcons.Plus, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.ab2_r_add), style = IosType.body, color = IosTileColors.blue(c.isDark))
            }
        }
    }
}

@Composable
private fun SmallCapsule(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier.heightIn(min = 48.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.textPrimary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
    }
}

/** The « Nouvelle routine » form (inside a sheet): name, instruction, when (repeat + time), Créer / Annuler. */
@Composable
fun AgentRoutineForm(
    onCreate: (String, String, Int, Int, ScheduleRepeat, Int) -> String?,
    onCancel: () -> Unit,
    /** 0.2.0 X3: with a mailbox connected, the routine may run only « quand un nouveau mail contient… » (null = no field). */
    onCreateMail: ((String, String, Int, Int, ScheduleRepeat, Int, String) -> String?)? = null,
) {
    val c = OutlawTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    var instruction by rememberSaveable { mutableStateOf("") }
    var repeat by rememberSaveable { mutableStateOf(ScheduleRepeat.DAILY) }
    var minutes by rememberSaveable { mutableIntStateOf(9 * 60) }
    // F5 (AUDIT A P1 #17): « Chaque semaine » asks which day — today by default.
    var day by rememberSaveable { mutableIntStateOf(java.time.LocalDate.now().dayOfWeek.value) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var mail by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
        Text(stringResource(R.string.ab2_r_add), style = IosType.title3, color = c.textPrimary, modifier = Modifier.padding(horizontal = 20.dp))
        // 0.2.0 W4: ready-made routines — a tap fills the name, the instruction and the rhythm (all still editable).
        val templates = ROUTINE_TEMPLATES.map { t -> Triple(t, stringResource(t.name), stringResource(t.instruction)) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            templates.forEach { (t, n, ins) ->
                Box(
                    Modifier.heightIn(min = 48.dp).padding(vertical = 4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(50)).background(c.textPrimary.copy(alpha = 0.06f))
                        .clickable(role = Role.Button) { name = n.take(40); instruction = ins; repeat = t.repeat; minutes = t.minutes }
                        .padding(horizontal = 14.dp, vertical = 8.dp).testTag(ROUTINE_TEMPLATE_TAG + t.key),
                    contentAlignment = Alignment.Center,
                ) { Text(n, style = IosType.subheadline, color = c.textPrimary, maxLines = 1) }
            }
        }
        InsetGroupedSection {
            RoutineField(stringResource(R.string.ab2_r_name), name, stringResource(R.string.ab2_r_name_hint), true) { name = it.take(40) }
            Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(c.border))
            RoutineField(stringResource(R.string.ab2_r_instruction), instruction, stringResource(R.string.ab2_r_instruction_hint), false) { instruction = it.take(1_000) }
        }
        InsetGroupedSection(header = stringResource(R.string.ab2_r_when)) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    ScheduleRepeat.DAILY to R.string.ab2_r_rep_daily,
                    ScheduleRepeat.WEEKDAYS to R.string.ab2_r_rep_weekdays,
                    ScheduleRepeat.WEEKLY to R.string.ab2_r_rep_weekly,
                    ScheduleRepeat.HOURLY to R.string.ab2_r_rep_hourly,
                    ScheduleRepeat.ONCE to R.string.ab2_r_rep_once,
                ).forEach { (rep, res) ->
                    val sel = rep == repeat
                    Box(
                        Modifier.heightIn(min = 48.dp).clip(CircleShape)
                            .background(if (sel) c.textPrimary else c.textPrimary.copy(alpha = 0.06f))
                            .clickable(role = Role.RadioButton) { repeat = rep }
                            .semantics { selected = sel }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(stringResource(res), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = if (sel) c.background else c.textPrimary, maxLines = 1) }
                }
            }
            if (repeat == ScheduleRepeat.WEEKLY) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).testTag(ROUTINE_DAYS_TAG),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (1..7).forEach { d ->
                        val sel = d == day
                        val full = dayName(d)
                        Box(
                            Modifier.size(48.dp).clip(CircleShape)
                                .background(if (sel) c.textPrimary else c.textPrimary.copy(alpha = 0.06f))
                                .clickable(role = Role.RadioButton) { day = d }
                                .semantics { selected = sel; contentDescription = full },
                            contentAlignment = Alignment.Center,
                        ) { Text(dayName(d, java.time.format.TextStyle.SHORT), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = if (sel) c.background else c.textPrimary, maxLines = 1) }
                    }
                }
            }
            if (repeat != ScheduleRepeat.HOURLY) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Stepper(OutlawIcons.ChevronLeft, stringResource(R.string.ab2_r_earlier)) { minutes = (minutes - 30 + 24 * 60) % (24 * 60) }
                    Text(hhmm(minutes / 60, minutes % 60), style = IosType.title2, color = c.textPrimary, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Stepper(OutlawIcons.ChevronRight, stringResource(R.string.ab2_r_later)) { minutes = (minutes + 30) % (24 * 60) }
                }
            }
        }
        if (onCreateMail != null) {
            InsetGroupedSection(modifier = Modifier.testTag(ROUTINE_MAIL_TAG)) {
                RoutineField(stringResource(R.string.v020_r_mail_label), mail, stringResource(R.string.v020_r_mail_hint), true) { mail = it.take(80) }
            }
        }
        error?.let { Text(it, style = IosType.footnote, color = c.danger, modifier = Modifier.padding(horizontal = 32.dp)) }
        PrimaryButton(
            stringResource(R.string.ab2_r_create),
            onClick = {
                error = if (onCreateMail != null && mail.isNotBlank()) onCreateMail(name.trim(), instruction.trim(), minutes / 60, minutes % 60, repeat, day, mail.trim())
                else onCreate(name.trim(), instruction.trim(), minutes / 60, minutes % 60, repeat, day)
            },
            enabled = name.isNotBlank() && instruction.isNotBlank(),
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp).fillMaxWidth(),
        )
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onCancel),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.ab2_r_cancel), style = IosType.body, color = IosTileColors.blue(c.isDark)) }
    }
}

@Composable
private fun Stepper(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(c.textPrimary.copy(alpha = 0.06f)).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = c.textPrimary, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun RoutineField(label: String, value: String, hint: String, singleLine: Boolean, onChange: (String) -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, style = IosType.footnote, color = c.textSecondary)
        Spacer(Modifier.height(2.dp))
        Box {
            if (value.isEmpty()) Text(hint, style = IosType.body, color = c.textTertiary, maxLines = if (singleLine) 1 else 3)
            BasicTextField(value, onChange, singleLine = singleLine, minLines = if (singleLine) 1 else 3, textStyle = IosType.body.copy(color = c.textPrimary), cursorBrush = SolidColor(c.textPrimary), modifier = Modifier.fillMaxWidth())
        }
    }
}


/** 0.2.0 W4: the ready-made routines « Nouvelle routine » offers. */
class RoutineTemplate(val key: String, val name: Int, val instruction: Int, val repeat: ScheduleRepeat, val minutes: Int)

val ROUTINE_TEMPLATES = listOf(
    RoutineTemplate("trial", R.string.v020_tpl_trial, R.string.v020_tpl_trial_do, ScheduleRepeat.DAILY, 9 * 60),
    RoutineTemplate("price", R.string.v020_tpl_price, R.string.v020_tpl_price_do, ScheduleRepeat.DAILY, 8 * 60),
    RoutineTemplate("orders", R.string.v020_tpl_orders, R.string.v020_tpl_orders_do, ScheduleRepeat.DAILY, 18 * 60),
)

const val ROUTINE_TEMPLATE_TAG = "v020-routine-template-"


/** OUTLAW 0.2.2: the three parts of Tâches planifiées. */
enum class RoutineSegment { ACTIVE, PAUSED, DONE }

/** A paused routine is « En pause »; a one-off that has run (no next time) is « Terminée »; the rest are « Actives ». */
fun AgentRoutineUi.segment(): RoutineSegment = when {
    !enabled -> RoutineSegment.PAUSED
    repeat == ScheduleRepeat.ONCE && nextAt == null -> RoutineSegment.DONE
    else -> RoutineSegment.ACTIVE
}

const val AGENT_ROUTINES_SEGMENTS_TAG = "v022f-routines-segments"
const val AGENT_ROUTINES_EMPTY_SEGMENT_TAG = "v022f-routines-empty"

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun RoutineSegments(selected: RoutineSegment, onSelect: (RoutineSegment) -> Unit) {
    val c = OutlawTheme.colors
    val labels = listOf(R.string.v022f_sched_active, R.string.v022f_sched_paused, R.string.v022f_sched_done)
    androidx.compose.material3.SingleChoiceSegmentedButtonRow(
        Modifier.fillMaxWidth().padding(horizontal = com.jarves.mh.ui.design.ios.IosMetrics.layoutMargin, vertical = 8.dp).testTag(AGENT_ROUTINES_SEGMENTS_TAG),
    ) {
        RoutineSegment.entries.forEachIndexed { i, s ->
            SegmentedButton(
                selected = s == selected,
                onClick = { onSelect(s) },
                shape = androidx.compose.material3.SegmentedButtonDefaults.itemShape(i, RoutineSegment.entries.size),
                colors = androidx.compose.material3.SegmentedButtonDefaults.colors(
                    activeContainerColor = c.send.copy(alpha = if (c.isDark) 0.22f else 0.12f).compositeOver(c.background),
                    activeContentColor = c.textPrimary,
                    activeBorderColor = c.border,
                    inactiveContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    inactiveContentColor = c.textSecondary,
                    inactiveBorderColor = c.border,
                ),
                icon = {},
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(labels[i]), style = IosType.subheadline, maxLines = 1, softWrap = false) }
        }
    }
}
