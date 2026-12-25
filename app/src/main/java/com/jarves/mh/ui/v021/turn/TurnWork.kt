package com.jarves.mh.ui.v021.turn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.joinSeparator
import com.jarves.mh.ui.formatDuration
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.1 n°12 (Antigravity's « Worked for 26s › »): every step of one turn — its reads, commands and edits,
 * across all its work stretches — folds into ONE grey line under the agent's reply. Pure grouping here (tested
 * without Android); [WorkedLine] draws it, and the chat passes the existing step cards as its content (group,
 * don't duplicate).
 */
@Immutable
data class TurnWorkGroup(
    /** Index (in the chat's messages) where the line is drawn: the turn's last reply with text, else its last work stretch. */
    val anchor: Int,
    /** Indices of the turn's messages that carry steps or thinking, oldest first (the anchor included when it has steps). */
    val members: List<Int>,
    val workedMillis: Long,
    val reads: Int,
    val commands: Int,
    val edits: Int,
    val others: Int,
    val failed: Boolean,
    val stopped: Boolean,
) {
    val steps: Int get() = reads + commands + edits + others
}

enum class StepClass { READ, COMMAND, EDIT, OTHER }

object TurnWork {
    private val READ_WORDS = listOf("read", "view", "grep", "search", "list", "find", "glob", "ls", "fetch", "codesearch", "open")
    private val EDIT_WORDS = listOf("write", "edit", "replace", "create_file", "delete", "patch", "notebookedit")

    /** What kind of step [item] is, from its language-neutral tool id (never its displayed words). */
    fun classify(item: ActivityItem): StepClass {
        if (item.isCommand) return StepClass.COMMAND
        val tool = item.tool.orEmpty().trim().lowercase()
        return when {
            tool.isEmpty() -> StepClass.OTHER
            tool == "bash" || tool == "run_command" || tool.contains("command") || tool == "shell" -> StepClass.COMMAND
            EDIT_WORDS.any { tool.contains(it) } -> StepClass.EDIT
            READ_WORDS.any { tool == it || tool.startsWith(it) || tool.contains("_$it") || tool.contains("${it}_") } -> StepClass.READ
            else -> StepClass.OTHER
        }
    }

    private fun countsStep(item: ActivityItem) = item.kind != ActivityKind.THINK && item.kind != ActivityKind.STOPPED

    private fun isWork(m: ChatMessage) = !m.fromUser && (m.workItems.isNotEmpty() || m.thinking.isNotBlank())

    /**
     * One group per finished turn that did any work. A turn runs from a person's message to the next one; when
     * [lastTurnRunning], the last turn is still live (the live row shows it) and is left out.
     */
    fun group(messages: List<ChatMessage>, lastTurnRunning: Boolean = false): List<TurnWorkGroup> {
        val out = ArrayList<TurnWorkGroup>()
        var start = 0
        val bounds = ArrayList<IntRange>()
        for (i in messages.indices) {
            if (messages[i].fromUser) {
                if (i > start) bounds += start until i
                start = i + 1
            }
        }
        if (start < messages.size && !lastTurnRunning) bounds += start until messages.size
        for (range in bounds) {
            val members = range.filter { isWork(messages[it]) }
            if (members.isEmpty()) continue
            val reply = range.lastOrNull { !messages[it].fromUser && !messages[it].auto && messages[it].text.isNotBlank() }
            val anchor = reply?.takeIf { it > members.first() || isWork(messages[it]) } ?: members.last()
            var reads = 0; var commands = 0; var edits = 0; var others = 0
            var failed = false; var stopped = false
            members.forEach { i ->
                messages[i].workItems.forEach { item ->
                    if (item.failed) failed = true
                    if (item.kind == ActivityKind.STOPPED) stopped = true
                    if (item.kind == ActivityKind.EARLIER) { others += item.detail.toIntOrNull() ?: 0; return@forEach }
                    if (!countsStep(item)) return@forEach
                    when (classify(item)) {
                        StepClass.READ -> reads++
                        StepClass.COMMAND -> commands++
                        StepClass.EDIT -> edits++
                        StepClass.OTHER -> others++
                    }
                }
            }
            // The reply carries the whole request's time once the turn ended (attachTaskDuration); else the stretches add up.
            val whole = reply?.let { messages[it].workedMillis } ?: 0L
            val summed = members.sumOf { messages[it].workedMillis }
            out += TurnWorkGroup(anchor, members, maxOf(whole, summed), reads, commands, edits, others, failed, stopped)
        }
        return out
    }

    /** The work stretches a group draws, so the chat skips their own folded line (never shown twice). */
    fun absorbed(groups: List<TurnWorkGroup>): Set<Int> = groups.flatMapTo(HashSet()) { it.members }

    fun at(groups: List<TurnWorkGroup>, index: Int): TurnWorkGroup? = groups.firstOrNull { it.anchor == index }
}

const val WORKED_LINE_TAG = "v021t_worked_line"
const val WORKED_STEPS_TAG = "v021t_worked_steps"

/**
 * « A travaillé 26 s › » — one quiet grey line; a tap opens the turn's steps ([steps], the chat's own step cards).
 * Closed by default; open by itself only while [awaitingApproval] (a step waits for the person) or when a step failed.
 */
@Composable
fun WorkedLine(
    group: TurnWorkGroup,
    modifier: Modifier = Modifier,
    awaitingApproval: Boolean = false,
    key: String = group.anchor.toString(),
    /** 0.2.2 item 1b (ChatGPT): the turn's steps; given, a tap opens them in a sheet as plain-language rows. */
    items: List<com.jarves.mh.model.ActivityItem>? = null,
    /** Builder #3: « Réessayer » on the sheet's failed step (the last turn only). */
    onRetry: (() -> Unit)? = null,
    steps: @Composable () -> Unit,
) {
    // 0.2.7 polish (Guest, Nov 9 11:34 AM « pas pro »): on the agent side a finished turn is ONE quiet folded line,
    // « Ce que j’ai fait › »; a tap shows plain sentences. No duration, no counter, no step card, no sheet, no command.
    // Design loop r1 (judge r0): every chat folds a finished turn into « Ce que j’ai fait › » — no duration, no counter.
    if (items != null && !awaitingApproval) {
        var quietOpen by rememberSaveable(key + "_quiet") { mutableStateOf(false) }
        val rows = androidx.compose.runtime.remember(items) { com.jarves.mh.ui.v027.QuietWork.rows(items) }
        if (rows.isEmpty()) return
        Column(modifier.fillMaxWidth()) {
            // Design loop r6 (judges r5 + r6b: « Ce que j'ai fait » over a cut turn): a turn whose last step is the stop reads
            // « Ce que j’ai commencé ».
            val stopped = items.lastOrNull()?.kind == com.jarves.mh.model.ActivityKind.STOPPED
            com.jarves.mh.ui.v027.QuietWorkLine(
                phrase = stringResource(if (stopped) R.string.v027d_what_i_started else R.string.v027_what_i_did), running = false, open = quietOpen, canOpen = true,
                onToggle = { quietOpen = !quietOpen }, tag = com.jarves.mh.ui.V027_DONE_LINE_TAG, stopped = stopped,
                // Design loop r7: the line sits on the answer it describes (8–12 dp), not 26–36 dp away from both neighbours.
                modifier = com.jarves.mh.ui.quietLineTuck(),
            )
            if (quietOpen) com.jarves.mh.ui.v027.HumanSteps(rows, indent = false)
        }
        return
    }
    val c = OutlawTheme.colors
    var userOpen by rememberSaveable(key) { mutableStateOf<Boolean?>(null) }
    var sheet by rememberSaveable(key + "_sheet") { mutableStateOf(false) }
    // 0.2.2: closed by default, even after a failure (the failure has its own card); open inline only while a step waits.
    // Builder #3: a failed turn keeps the inline steps, open by itself on the failure's plain reason (guarded by
    // V22ChatFixShots.grouped); every other turn opens the plain-language sheet.
    val inline = items == null || group.failed
    val open = awaitingApproval || (inline && (userOpen ?: group.failed))
    val seconds = (group.workedMillis / 1_000L).coerceAtLeast(1L)
    val time = formatDuration(seconds)
    // 0.2.1 integration: the chat's own words for a folded turn — a turn that only thought reads « Réflexions », and the
    // step count follows the time (« A travaillé 26 s · 7 étapes »), like the per-stretch line it replaces.
    // 0.2.7 (Guest, Nov 9 « pourquoi tu mets a travaillé 28 s »): on the agent side (agent chat, room) the folded line
    // says what was done — « 3 étapes » — never how long; the time waits in the opened view.
    val agentSide = com.jarves.mh.ui.myagents.LocalChatAgent.current != null || com.jarves.mh.ui.myagents.LocalChatGroup.current != null
    val headline = if (agentSide && !group.stopped) {
        if (group.steps > 0) pluralStringResource(R.plurals.chat_steps, group.steps, group.steps).replaceFirstChar { it.titlecase() }
        else stringResource(R.string.chat_thought)
    } else when {
        // 0.2.2 polish B3 (MUST, Guest's capture « Arrêté après 15 min 43 s · 60 étapes »): a stopped turn reads « Arrêté »,
        // nothing more — the time and the steps stay in the opened view.
        group.stopped -> stringResource(R.string.v022e_stopped)
        group.steps == 0 && group.workedMillis < 1_000L -> stringResource(R.string.chat_thought)
        else -> stringResource(R.string.v021t_worked, time)
    } + if (group.steps > 0 && !group.stopped) joinSeparator() + pluralStringResource(R.plurals.chat_steps, group.steps, group.steps) else ""
    val lineStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 18.sp)
    val stateWord = stringResource(if (open) R.string.v021t_open else R.string.v021t_closed)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(modifier.fillMaxWidth().testTag(WORKED_LINE_TAG)) {
        Surface(
            onClick = { if (!inline && !awaitingApproval) sheet = true else userOpen = !open },
            color = Color.Transparent,
            modifier = Modifier.heightIn(min = 48.dp).semantics(mergeDescendants = true) {
                role = Role.Button; stateDescription = stateWord
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(end = 8.dp)) {
                Text(headline, style = lineStyle, color = com.jarves.mh.ui.obsidian.traceColor())
                if (awaitingApproval) {
                    Text(joinSeparator() + stringResource(R.string.v021t_waits_for_you), style = lineStyle, color = c.accentText)
                }
                Icon(
                    OutlawIcons.ChevronRight, contentDescription = null, tint = com.jarves.mh.ui.obsidian.traceColor(),
                    modifier = Modifier.size(16.dp).rotate(if (open) (if (rtl) -90f else 90f) else 0f),
                )
            }
        }
        val body: @Composable () -> Unit = {
            // 0.2.1 integration: the chat's vertical tree — a 1 dp rail on the start edge, the steps beside it (as the
            // per-stretch line drew them), drawn behind so a step holding a lazy list needs no intrinsic size.
            val rail = c.borderStrong
            Column(
                Modifier.fillMaxWidth().testTag(WORKED_STEPS_TAG)
                    .padding(start = 19.dp, end = 8.dp, bottom = 12.dp)
                    .drawBehind {
                        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - 0.5f else 0.5f
                        drawLine(rail, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), strokeWidth = 1.dp.toPx())
                    }
                    .padding(start = 13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // R1 design M4: no second count beside the headline's (« 12 étapes ») — the steps themselves follow.
                steps()
            }
        }
        if (LocalReducedMotion.current) { if (open) body() } else AnimatedVisibility(open) { body() }
        if (sheet && items != null && !inline) com.jarves.mh.ui.v022.WorkStepsSheet(items, headline, onRetry = onRetry?.let { r -> { sheet = false; r() } }) { sheet = false }
    }
}

