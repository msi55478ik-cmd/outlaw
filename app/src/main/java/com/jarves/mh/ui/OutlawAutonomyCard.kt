package com.jarves.mh.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.run.Autonomy
import com.jarves.mh.outlaw.run.QueueBlocker
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.TaskSchedule
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.DateFormat
import java.util.Date
import com.jarves.mh.ui.design.ios.OutlawSwitch

/** One scheduled task as the card shows it. */
data class OutlawScheduleRow(val id: String, val title: String, val repeat: ScheduleRepeat, val nextAt: Long?, val enabled: Boolean, val failures: Int = 0,
    /** IDEAS-1b (4): the last runs (lancé / résultat livré / échec) with the mode re-checked at each run. */
    val history: List<com.jarves.mh.outlaw.run.ScheduleRun> = emptyList())

/**
 * What the « Autonomie » section of the « Outlaw » engine shows and does (H6b, R2): the network weather (economy follows a metered network on its own, no switch),
 * what the power governor holds back, the scheduled tasks with « Retirer », and where the emergency stop is.
 */
data class OutlawAutonomyUi(
    val visible: Boolean = false,
    val power: QueueBlocker? = null,
    val schedules: List<OutlawScheduleRow> = emptyList(),
    val onRemoveSchedule: (String) -> Unit = {},
    /** IDEAS-1b (1) « Compacter au repos »; a null callback hides the switch. */
    val idleCompaction: Boolean = true,
    val onIdleCompaction: ((Boolean) -> Unit)? = null,
    val formatTime: (Long) -> String = { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) },
)

/** Production state, read from the process's autonomy layer. */
@Composable
internal fun rememberOutlawAutonomyUi(): OutlawAutonomyUi {
    val context = LocalContext.current.applicationContext
    val conditions by Autonomy.conditions.collectAsState()
    val schedulesFlow = remember { Autonomy.schedules?.list ?: MutableStateFlow(emptyList<TaskSchedule>()) }
    val schedules by schedulesFlow.collectAsState()
    val idle = remember { androidx.compose.runtime.mutableStateOf(com.jarves.mh.outlaw.context.IdleCompactionSettings.enabled) }
    return OutlawAutonomyUi(
        visible = true,
        power = Autonomy.governor.verdict(conditions).blocker,
        schedules = schedules.map { OutlawScheduleRow(it.id, it.title, it.repeat, it.nextAt, it.enabled, it.failures, it.history) },
        onRemoveSchedule = { id -> Autonomy.schedules?.remove(id) },
        idleCompaction = idle.value,
        onIdleCompaction = { on ->
            com.jarves.mh.data.AppPreferences(context).idleCompaction = on
            com.jarves.mh.outlaw.context.IdleCompactionSettings.enabled = on
            idle.value = on
        },
    )
}

@Composable
internal fun OutlawAutonomyCard(ui: OutlawAutonomyUi) {
    if (!ui.visible) return
    val c = OutlawTheme.colors
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.autonomy_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            ui.onIdleCompaction?.let { onIdle ->
                val idleLabel = stringResource(R.string.ideas_idle_compaction)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(idleLabel, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary)
                        Text(stringResource(R.string.ideas_idle_compaction_body), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    }
                    OutlawSwitch(checked = ui.idleCompaction, onCheckedChange = onIdle, modifier = Modifier.semantics { contentDescription = idleLabel })
                }
            }
            Spacer(Modifier.height(10.dp))
            // Guest 10-27 (« enlève » Réseau et données): no « Météo réseau » line; only a real blocker is said.
            when (ui.power) {
                QueueBlocker.BATTERY_LOW -> Text(stringResource(R.string.autonomy_power_low), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                QueueBlocker.THERMAL -> Text(stringResource(R.string.autonomy_power_hot), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                else -> Unit
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.autonomy_schedules), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            if (ui.schedules.isEmpty()) {
                Text(stringResource(R.string.autonomy_schedules_empty), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            ui.schedules.forEach { s ->
                // IDEAS-1d (DR-IDEAS1 MUST-1): the destructive « Retirer » (removes the WHOLE schedule) stays on the title
                // line in the danger colour; the run history goes full-width underneath, so it never reads as « remove this run ».
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f).padding(top = 10.dp)) {
                            Text(s.title, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
                            val next = s.nextAt?.takeIf { s.enabled }?.let { stringResource(R.string.autonomy_schedule_next, ui.formatTime(it).keepTogether()) }
                            Text(listOfNotNull(stringResource(repeatLabel(s.repeat)), next).joinToString(com.jarves.mh.ui.design.joinSeparator()), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                        }
                        TextButton(onClick = { ui.onRemoveSchedule(s.id) }) {
                            Text(stringResource(R.string.autonomy_schedule_remove), color = c.danger)
                        }
                    }
                    // PB2-8: a schedule whose start keeps failing says so (retrying, then turned off).
                    if (s.failures > 0) {
                        val failed = if (!s.enabled && s.failures >= com.jarves.mh.outlaw.run.Schedules.MAX_FAILURES) stringResource(R.string.autonomy_schedule_failed_off, s.failures)
                        else stringResource(R.string.autonomy_schedule_retrying, s.failures)
                        Text(failed, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    s.history.takeLast(3).asReversed().forEach { run ->
                        // IDEAS-2: an interrupted run says so; re-run once on its own it reads « interrompue · relancée » (not an error).
                        val isFailed = run.state == com.jarves.mh.outlaw.run.ScheduleRunState.FAILED && !(run.interrupted && run.relaunchedAs != null)
                        // IDEAS-1d (DR SHOULD-2): a failed run says why. Code critic B1 R7 NIT 6: the archived-agent token in the person's language.
                        // CRITIC_F5_R3 SHOULD-R3-2: the unknown-engine token in the person's language too.
                        val why = when (run.detail) {
                            com.jarves.mh.outlaw.run.Schedules.AGENT_ARCHIVED -> stringResource(R.string.f22h_sched_agent_archived)
                            com.jarves.mh.outlaw.run.Schedules.ENGINE_UNAVAILABLE -> stringResource(R.string.run_detail_engine_unavailable)
                            else -> run.detail
                        }
                        val state = if (run.interrupted) {
                            stringResource(if (run.relaunchedAs != null) R.string.ideas_sched_interrupted_relaunched else R.string.ideas_sched_interrupted)
                        } else stringResource(runStateLabel(run.state)).let { label ->
                            if (isFailed && why.isNotBlank()) "$label${com.jarves.mh.ui.design.joinSeparator()}${why.take(80)}" else label
                        }
                        Text(
                            stringResource(R.string.ideas_sched_run_line, ui.formatTime(run.firedAt), state, stringResource(modeLabel(run.mode))),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isFailed) c.danger else c.textSecondary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

private fun repeatLabel(r: ScheduleRepeat): Int = when (r) {
    ScheduleRepeat.ONCE -> R.string.autonomy_repeat_once
    ScheduleRepeat.HOURLY -> R.string.autonomy_repeat_hourly
    ScheduleRepeat.DAILY -> R.string.autonomy_repeat_daily
    ScheduleRepeat.WEEKDAYS -> R.string.autonomy_repeat_weekdays
    ScheduleRepeat.WEEKLY -> R.string.autonomy_repeat_weekly
}

private fun runStateLabel(s: com.jarves.mh.outlaw.run.ScheduleRunState): Int = when (s) {
    com.jarves.mh.outlaw.run.ScheduleRunState.LAUNCHED -> R.string.ideas_sched_launched
    com.jarves.mh.outlaw.run.ScheduleRunState.DELIVERED -> R.string.ideas_sched_delivered
    com.jarves.mh.outlaw.run.ScheduleRunState.FAILED -> R.string.ideas_sched_failed
}

private fun modeLabel(m: com.jarves.mh.hooks.ProjectApprovalMode): Int = when (m) {
    com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER -> R.string.ideas_mode_ask
    com.jarves.mh.hooks.ProjectApprovalMode.PLAN -> R.string.ideas_mode_plan
    com.jarves.mh.hooks.ProjectApprovalMode.AUTO -> R.string.ideas_mode_auto
}

/** FX111 NICE-2: « lun. 07:00 » never breaks between the day and the time (no-break spaces). */
internal fun String.keepTogether(): String = replace(' ', '\u00A0')
