package com.jarves.mh.ui.v021.plugins

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.ScheduleLimitException
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.Schedules
import com.jarves.mh.outlaw.run.TaskSchedule
import com.jarves.mh.ui.connect.CapsuleButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import java.time.DayOfWeek
import java.time.format.TextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * OUTLAW 0.2.1 n°22 — Antigravity's Automations from one sentence. The agent turns « chaque matin à 8 h, résume mes PR »
 * into a ```outlaw-schedule block; the thread shows it as a card that creates nothing until the person taps « Créer »
 * (never silent), then becomes the routine's card: « Chaque jour à 08:00 · Lancer maintenant · Modifier ». The routine
 * is an ordinary Outlaw routine (Schedules, X1–X4: stricter mode, approvals parked then refused in the background) that
 * runs on the chat's engine and model.
 */
data class AutomationDraft(val title: String, val prompt: String, val repeat: ScheduleRepeat, val hour: Int, val minute: Int, val day: Int = 1) {
    companion object {
        const val LANG = "outlaw-schedule"
        private val TIME = Regex("""^(\d{1,2}):(\d{2})$""")

        /** Pure: a valid block, or null (the block then stays code; nothing half-filled). */
        fun parse(code: String): AutomationDraft? = runCatching {
            val o = JSONObject(code.trim())
            val prompt = o.getString("prompt").trim().take(2_000).takeIf { it.isNotEmpty() } ?: return@runCatching null
            val repeat = ScheduleRepeat.entries.firstOrNull { it.name.equals(o.optString("repeat").trim(), ignoreCase = true) } ?: return@runCatching null
            val m = TIME.find(o.optString("time").trim()) ?: if (repeat == ScheduleRepeat.HOURLY) TIME.find("00:00") else null
            m ?: return@runCatching null
            val hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].toInt()
            if (hour > 23 || minute > 59) return@runCatching null
            val day = o.optInt("day", 1).coerceIn(1, 7)
            val title = o.optString("title").trim().replace(Regex("\\s+"), " ").take(60).ifEmpty { prompt.replace(Regex("\\s+"), " ").take(40) }
            AutomationDraft(title, prompt, repeat, hour, minute, day)
        }.getOrNull()
    }
}

sealed interface AutomationResult {
    data class Created(val schedule: TaskSchedule) : AutomationResult
    data object TooMany : AutomationResult
    data object Failed : AutomationResult
}

/** The chat's routines door for the card (built by [rememberAutomationHost]). */
class AutomationHost(
    /** The routine a card created ([origin] = the card's scope), or null. */
    val find: (origin: String) -> TaskSchedule?,
    val create: suspend (AutomationDraft, origin: String) -> AutomationResult,
    val runNow: suspend (id: String) -> Boolean,
    /** Opens the routine in the app's routines editor, or null when the chat cannot (no « Modifier » then). */
    val edit: ((id: String) -> Unit)?,
    /** « Sur Antigravity · Gemini 3 Pro »: what the routine will run on, or null. */
    val engineLabel: String?,
)

/** The run host's engine for a chat's engine (same names), or null when it has none. */
fun runEngineOf(kind: com.jarves.mh.model.AgentKind?): EngineId? = kind?.let { k -> EngineId.entries.firstOrNull { it.name == k.name || it.stableId == k.stableId } }

/** Pure: creates the routine for this chat — the chat's engine and model, the stricter of [mode] and the project's. */
fun createAutomation(
    schedules: Schedules, projectId: String, chatId: String, d: AutomationDraft, origin: String,
    mode: ProjectApprovalMode, engine: EngineId?, model: String?,
): AutomationResult = try {
    schedules.list.value.firstOrNull { it.origin == origin }?.let { AutomationResult.Created(it) }
        ?: AutomationResult.Created(schedules.add(projectId, chatId, d.title, d.prompt, mode, d.hour, d.minute, d.repeat, d.day, engine = engine, model = model, origin = origin))
} catch (e: ScheduleLimitException) {
    AutomationResult.TooMany
} catch (e: Exception) {
    AutomationResult.Failed
}

/**
 * The chat's [AutomationHost]: null without the app's routines, a project or a chat. [engine]/[model] = the chat's own
 * (Antigravity and its Gemini model in an Antigravity chat); [mode] = the chat's approval mode (the routine takes the
 * stricter of it and the project's at each run, never Auto by itself).
 */
@Composable
fun rememberAutomationHost(
    projectId: String?, chatId: String?, engine: EngineId?, model: String?, mode: ProjectApprovalMode,
    engineLabel: String?, onEdit: ((String) -> Unit)?,
): AutomationHost? {
    val schedules = com.jarves.mh.outlaw.run.Autonomy.schedules
    if (schedules == null || projectId == null || chatId == null) return null
    val list by schedules.list.collectAsState()
    return remember(list, projectId, chatId, engine, model, mode, engineLabel, onEdit) {
        AutomationHost(
            find = { o -> list.firstOrNull { it.origin == o } },
            create = { d, o -> withContext(Dispatchers.IO) { createAutomation(schedules, projectId, chatId, d, o, mode, engine, model) } },
            runNow = { id -> withContext(Dispatchers.IO) { runCatching { schedules.runNow(id) != null }.getOrDefault(false) } },
            edit = onEdit, engineLabel = engineLabel,
        )
    }
}

/** « Chaque jour à 08:00 », « En semaine à 08:00 », « Chaque lundi à 08:00 »… */
@Composable
fun scheduleText(repeat: ScheduleRepeat, hour: Int, minute: Int, day: Int): String {
    val time = "%02d:%02d".format(java.util.Locale.ROOT, hour, minute)
    return when (repeat) {
        ScheduleRepeat.ONCE -> stringResource(R.string.v021p_rep_once, time)
        ScheduleRepeat.HOURLY -> stringResource(R.string.v021p_rep_hourly)
        ScheduleRepeat.DAILY -> stringResource(R.string.v021p_rep_daily, time)
        ScheduleRepeat.WEEKDAYS -> stringResource(R.string.v021p_rep_weekdays, time)
        ScheduleRepeat.WEEKLY -> {
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            stringResource(R.string.v021p_rep_weekly, DayOfWeek.of(day.coerceIn(1, 7)).getDisplayName(TextStyle.FULL, locale), time)
        }
    }
}

const val AUTOMATION_CREATE_TAG = "v021p-auto-create"
const val AUTOMATION_CANCEL_TAG = "v021p-auto-cancel"
const val AUTOMATION_RUN_TAG = "v021p-auto-run"
const val AUTOMATION_EDIT_TAG = "v021p-auto-edit"

@Composable
fun AutomationCard(draft: AutomationDraft, scope: String?, host: AutomationHost?) {
    val c = OutlawTheme.colors
    val origin = scope ?: ("auto-" + draft.hashCode())
    val created = host?.find?.invoke(origin)
    var cancelled by rememberSaveable(origin) { mutableStateOf(false) }
    var note by rememberSaveable(origin) { mutableStateOf<Int?>(null) }
    var busy by remember(origin) { mutableStateOf(false) }
    val co = rememberCoroutineScope()
    if (cancelled && created == null) {
        Text(stringResource(R.string.v021p_auto_cancelled), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(vertical = 6.dp))
        return
    }
    CardFrame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.Clock, null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(if (created != null) R.string.v021p_auto_created else R.string.v021p_auto_new),
                style = IosType.footnote, color = c.textSecondary, modifier = Modifier.semantics { heading() },
            )
        }
        Spacer(Modifier.size(6.dp))
        val title = created?.title ?: draft.title
        Text(title, style = IosType.body.copy(fontWeight = FontWeight.W600, textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            scheduleText(created?.repeat ?: draft.repeat, created?.hour ?: draft.hour, created?.minute ?: draft.minute, created?.dayOfWeek ?: draft.day),
            style = IosType.subheadline.copy(fontWeight = FontWeight.W500), color = c.textPrimary,
        )
        if (created == null) {
            Text(draft.prompt, style = IosType.subheadline.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
        host?.engineLabel?.let { Text(stringResource(R.string.v021p_on_engine, it), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp)) }
        note?.let { n ->
            Text(
                stringResource(n), style = IosType.footnote, color = if (n == R.string.v021p_auto_launched) c.textSecondary else c.warning,
                modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (host != null) {
            Spacer(Modifier.size(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (created == null) {
                    CapsuleButton(stringResource(R.string.v021p_cancel), { cancelled = true }, Modifier.testTag(AUTOMATION_CANCEL_TAG), filled = false, singleLine = true)
                    CapsuleButton(stringResource(R.string.v021p_create), {
                        if (!busy) {
                            busy = true
                            co.launch {
                                note = when (host.create(draft, origin)) {
                                    is AutomationResult.Created -> null
                                    AutomationResult.TooMany -> R.string.v021p_auto_limit
                                    AutomationResult.Failed -> R.string.v021p_auto_failed
                                }
                                busy = false
                            }
                        }
                    }, Modifier.testTag(AUTOMATION_CREATE_TAG), enabled = !busy, singleLine = true)
                } else {
                    host.edit?.let { e -> CapsuleButton(stringResource(R.string.v021p_edit), { e(created.id) }, Modifier.testTag(AUTOMATION_EDIT_TAG), filled = false, singleLine = true) }
                    CapsuleButton(stringResource(R.string.v021p_run_now), {
                        if (!busy) {
                            busy = true
                            co.launch { note = if (host.runNow(created.id)) R.string.v021p_auto_launched else R.string.v021p_run_failed; busy = false }
                        }
                    }, Modifier.testTag(AUTOMATION_RUN_TAG), enabled = !busy, singleLine = true)
                }
            }
        }
    }
}
