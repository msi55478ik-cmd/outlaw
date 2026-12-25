package com.jarves.mh.ui.agy

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.jarves.mh.R
import com.jarves.mh.runtime.AgyBundledSkills
import com.jarves.mh.runtime.AgySlash
import com.jarves.mh.ui.design.BadgeTone
import com.jarves.mh.ui.design.OutlawBadge
import com.jarves.mh.ui.design.OutlawChip
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.ui.theme.OutlawSpacing
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

const val AG_PALETTE_TAG = "ag_palette"
const val AG_PALETTE_ROW_TAG = "ag_palette_cmd_"
const val AG_BLOCKED_TAG = "ag_blocked"
const val AG_REPORT_TAG = "ag_report"
const val AG_REPORT_AGE_TAG = "ag_report_age"

/**
 * v22-ag: what the Antigravity composer reads from the app: the skills agy turns into slash commands (project + global),
 * and a report command run as its own `agy --print /x` (never in the chat's stream-json session; see [AgySlash]).
 */
interface AgyCommandSource {
    suspend fun skills(): List<AgySlash.Skill>

    /** agy's own printed answer for a [AgySlash.Kind.REPORT] command; throws with a person-readable message on failure. */
    suspend fun report(command: String): String

    /** The signed-in agy account (report rows are kept per account); empty when unknown. */
    fun account(): String = ""

    /** True while an agy turn runs: a report then waits for its end instead of starting a second agy beside it. */
    fun turnRunning(): Boolean = false
}

/** Null = no Antigravity palette (previews, read-only chats). */
val LocalAgyCommandSource = staticCompositionLocalOf<AgyCommandSource?> { null }

@StringRes
internal fun agyCommandDescription(name: String): Int? = when (name) {
    "boost" -> R.string.ag_cmd_boost
    "goal" -> R.string.ag_cmd_goal
    "plan" -> R.string.ag_cmd_plan
    "learn" -> R.string.ag_cmd_learn
    "browser" -> R.string.ag_cmd_browser
    "usage" -> R.string.ag_cmd_usage
    "credits" -> R.string.ag_cmd_credits
    // 0.2.1 (Antigravity's « / » menu).
    "grill-me" -> R.string.v021_cmd_grill
    "schedule" -> R.string.v021_cmd_schedule
    "btw" -> R.string.v021_cmd_btw
    "compact" -> R.string.v021_cmd_compact
    else -> null
}

/**
 * The person's-language line for our own bundled /blender and /godot skills (their SKILL.md description is English, for
 * the agent). Only when the skill still carries our bundled description: a skill the person wrote under the same name
 * keeps its own text.
 */
@StringRes
internal fun agyBundledSkillDescription(name: String, description: String): Int? = when {
    name == AgyBundledSkills.BLENDER.folder && description == AgyBundledSkills.BLENDER.description -> R.string.ag_skill_blender
    name == AgyBundledSkills.GODOT.folder && description == AgyBundledSkills.GODOT.description -> R.string.ag_skill_godot
    else -> null
}

/** One line of the « / » list: an agy command of [AgySlash.MENU] or a skill. */
@Immutable
internal data class AgyPaletteItem(val name: String, val known: AgySlash.Known?, val skillDescription: String = "")

/** The « / » list for what is typed: the menu commands then the skills whose name starts with (then contains) it. */
internal fun agyPaletteItems(prompt: String, skills: List<AgySlash.Skill>, max: Int = 8): List<AgyPaletteItem> {
    if (!prompt.startsWith("/") || prompt.any(Char::isWhitespace)) return emptyList()
    val q = prompt.removePrefix("/").lowercase()
    val all = AgySlash.MENU.map { AgyPaletteItem(it.name, it) } + skills.map { AgyPaletteItem(it.name, null, it.description) }
    val starts = all.filter { it.name.startsWith(q) }
    val contains = if (q.length >= 2) all.filter { !it.name.startsWith(q) && q in it.name } else emptyList()
    return (starts + contains).take(max)
}

/**
 * v22-ag (Guest 2026-10-26 12:05Z): the Antigravity composer's own row above the field: the « / » list while a command
 * name is typed and the line that says why a command is not sent. Outlaw 0.2 (Guest 2026-10-31 « Oui »): no Boost /
 * Objectif chips any more (`/boost`, `/goal` stay commands of the « / » list).
 */
@Composable
internal fun AgyComposerSection(
    prompt: String,
    onPromptChange: (String) -> Unit,
    onReport: (String) -> Unit,
    skills: List<AgySlash.Skill>,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    val items = agyPaletteItems(prompt, skills)
    val blocked = (AgySlash.check(prompt) as? AgySlash.Verdict.Blocked)?.takeIf { items.isEmpty() }
    if (items.isEmpty() && blocked == null) return
    Column(modifier.fillMaxWidth().padding(bottom = OutlawSpacing.x2)) {
        if (items.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().testTag(AG_PALETTE_TAG)) {
                items.forEach { item -> AgyPaletteRow(item, onPick = {
                    if (item.known?.kind == AgySlash.Kind.REPORT) onReport(item.name) else onPromptChange("/" + item.name + " ")
                }) }
            }
        }
        if (blocked != null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin).testTag(AG_BLOCKED_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(OutlawIcons.AlertTriangle, null, Modifier.size(OutlawSizes.iconSmall), tint = c.textSecondary)
                Spacer(Modifier.width(OutlawSpacing.x2))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ag_blocked, blocked.command), style = OutlawType.bodySmall, color = c.textPrimary)
                }
            }
        }
    }
}

@Composable
private fun AgyPaletteRow(item: AgyPaletteItem, onPick: () -> Unit) {
    val c = OutlawTheme.colors
    val description = (agyCommandDescription(item.name) ?: agyBundledSkillDescription(item.name, item.skillDescription))
        ?.let { stringResource(it) } ?: item.skillDescription
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = OutlawSizes.touchMin)
            .clickable(role = Role.Button, onClick = onPick)
            .testTag(AG_PALETTE_ROW_TAG + item.name),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // A command reads left to right in every locale: isolated, the leading « / » stays in front in Arabic too.
        Text(ltr("/" + item.name), style = OutlawType.bodySmall, color = c.textPrimary, maxLines = 1)
        Spacer(Modifier.width(OutlawSpacing.x2))
        Text(
            description,
            style = OutlawType.bodySmall,
            color = c.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val tag = when {
            item.known?.paid == true -> stringResource(R.string.ag_tag_paid)
            // beta-4 F3 (AUDIT C #7): an internal QA state is not a product label — no « Non vérifié sur téléphone ».
            item.known == null -> stringResource(R.string.ag_tag_skill)
            else -> null
        }
        if (tag != null) {
            Spacer(Modifier.width(OutlawSpacing.x2))
            OutlawBadge(tag, tone = BadgeTone.Neutral)
        }
    }
}

/** The report sheet's states (pure, so goldens can show each one). */
sealed interface AgyReportState {
    data object Loading : AgyReportState
    /** An agy turn is live and nothing is cached: agy runs once the turn ends (never a second agy beside it). */
    data object Waiting : AgyReportState
    /**
     * [ageMs]: how old these saved rows are, shown as a short label; null when they are current (under a minute).
     * [failure]: the last refresh failed (critic R4 S2); the rows stay, that failure is shown above them.
     */
    data class Rows(val rows: List<List<String>>, val ageMs: Long? = null, val failure: Failed? = null) : AgyReportState
    /** [reason]: the localised « why » for a known failure; [message] is agy's own words (or empty). */
    data class Failed(val message: String, @StringRes val reason: Int? = null) : AgyReportState
}

@StringRes
internal fun agyReportTitle(command: String): Int? = when (command) {
    "usage", "quota" -> R.string.ag_report_title_usage
    "credits" -> R.string.ag_report_title_credits
    else -> null
}

/**
 * Runs [command] through [source] and shows [AgyReportDialog] (critic R2 S1): at once this account's last rows from
 * [AgyReportCache], else a one-word state; agy itself runs only when no agy turn is live, and taps share one run.
 */
@Composable
internal fun AgyReportHost(
    command: String,
    source: AgyCommandSource?,
    onClose: () -> Unit,
    pollMs: Long = AgyReportCache.POLL_MS,
) {
    val state by produceState<AgyReportState>(AgyReportState.Loading, command, source) {
        if (source == null) {
            value = AgyReportState.Failed("")
            return@produceState
        }
        val cache = AgyReportCache.shared
        val account = source.account()
        val running = source.turnRunning()
        value = cache.shown(command, account)?.toReportState(cache.ageOf(command, account)) ?: if (running) AgyReportState.Waiting else AgyReportState.Loading
        val answer = cache.whenIdle(
            command, account, source::turnRunning, pollMs,
            onWait = { if (value == AgyReportState.Loading) value = AgyReportState.Waiting },
        ) {
            if (value == AgyReportState.Waiting) value = AgyReportState.Loading
            AgySlash.reportRows(source.report(command))
        }
        value = answer.toReportState(cache.ageOf(command, account))
    }
    AgyReportDialog(command, state, onClose)
}

internal fun AgyReportCache.Answer.toReportState(ageMs: Long? = null): AgyReportState = when (this) {
    is AgyReportCache.Answer.Rows -> AgyReportState.Rows(rows, ageMs?.takeIf { agyReportAge(it) != null }, failure?.let(::failedState))
    is AgyReportCache.Answer.Failed -> failedState(error)
}

private fun failedState(e: Exception): AgyReportState.Failed = when (e) {
    is com.jarves.mh.runtime.AgyReportException -> when (e.kind) {
        com.jarves.mh.runtime.AgyReportException.Kind.NOT_INSTALLED -> AgyReportState.Failed("", R.string.ag_report_not_installed)
        com.jarves.mh.runtime.AgyReportException.Kind.TIMEOUT -> AgyReportState.Failed(e.detail, R.string.ag_report_timeout)
        com.jarves.mh.runtime.AgyReportException.Kind.FAILED -> AgyReportState.Failed(e.detail)
    }
    else -> AgyReportState.Failed(e.message.orEmpty())
}

/** Why agy did not answer (its own words, or the localised reason). */
@Composable
private fun AgyReportFailure(state: AgyReportState.Failed) = Text(
    when (state.reason) {
        null -> stringResource(R.string.ag_report_failed, state.message.ifBlank { "—" })
        R.string.ag_report_timeout -> stringResource(state.reason, state.message)
        else -> stringResource(state.reason)
    },
    style = OutlawType.bodySmall,
    color = OutlawTheme.colors.textPrimary,
)

/** agy's own answer to /usage, /credits…: one row per record (first cell, then the rest), or why it did not answer. */
@Composable
internal fun AgyReportDialog(command: String, state: AgyReportState, onClose: () -> Unit) {
    val c = OutlawTheme.colors
    val title = agyReportTitle(command)?.let { stringResource(it) } ?: stringResource(R.string.ag_report_title, command)
    AlertDialog(
        onDismissRequest = onClose,
        icon = { Icon(OutlawIcons.Gauge, null, tint = c.textPrimary) },
        title = { Text(title) },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = OutlawSizes.touchMin * 8).verticalScroll(rememberScrollState()).testTag(AG_REPORT_TAG),
                verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
            ) {
                when (state) {
                    AgyReportState.Loading -> Text(stringResource(R.string.ag_report_loading), style = OutlawType.bodySmall, color = c.textSecondary)
                    AgyReportState.Waiting -> Text(stringResource(R.string.ag_report_waiting), style = OutlawType.bodySmall, color = c.textSecondary)
                    is AgyReportState.Failed -> AgyReportFailure(state)
                    is AgyReportState.Rows -> {
                        // Critic R4 S2: a failed refresh is said above the last good rows, which stay with their age.
                        state.failure?.let { AgyReportFailure(it) }
                        // Critic R3 N1: saved rows say how old they are (a label, not a sentence).
                        val ageText = state.ageMs?.let { agyReportAgeLabel(it) }
                        if (ageText != null) {
                            Text(ageText, style = OutlawType.bodySmall, color = c.textSecondary, modifier = Modifier.testTag(AG_REPORT_AGE_TAG))
                        }
                        if (state.rows.isEmpty()) {
                            Text(stringResource(R.string.ag_report_empty), style = OutlawType.bodySmall, color = c.textSecondary)
                        } else {
                            state.rows.forEach { row ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Text(row.first(), style = OutlawType.bodySmall, color = c.textSecondary, modifier = Modifier.weight(1f))
                                    if (row.size > 1) {
                                        Spacer(Modifier.width(OutlawSpacing.x2))
                                        Text(row.drop(1).joinToString(com.jarves.mh.ui.design.joinSeparator()), style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.heightIn(min = OutlawSizes.touchMin)) { Text(stringResource(R.string.ag_close)) } },
    )
}
