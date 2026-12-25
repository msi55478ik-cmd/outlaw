package com.jarves.mh.ui.approval

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import com.jarves.mh.R
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.ButtonSpec
import com.jarves.mh.ui.design.NeedsYouDot
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawButtonPair
import com.jarves.mh.ui.design.OutlawLogo
import com.jarves.mh.ui.design.OutlawChip
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.design.tabular
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.ui.theme.OutlawSpacing
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/**
 * The Te demande card (DESIGN_DOC §3, ADR 0007, POLISH_CRITIC_v2 C1–C3). Opaque content (never glass), docked above
 * the composer by lane F1 and listed on Poste by lane N. While [TeDemandeUiState.phase] is Waiting it lifts with an
 * amber rail (MI-10); Autoriser collapses it to « Autorisé · … » (MI-11); Refuser wiggles it (MI-12);
 * « Toujours autoriser » asks a second confirmation first (MI-13), and is offered only when the I5 guard allows it.
 */
@Composable
fun TeDemandeCard(
    state: TeDemandeUiState,
    actions: TeDemandeActions,
    modifier: Modifier = Modifier,
    haptics: ApprovalHaptics = ApprovalHaptics.None,
    reduceMotion: Boolean = false,
) {
    val phase = state.phase
    if (phase is AskPhase.Answered) {
        AnsweredRow(state, phase.allowed, modifier)
        return
    }
    val c = OutlawTheme.colors
    val waiting = phase == AskPhase.Waiting && state.kind != AskKind.EXPIRED
    var wiggle by remember(state.requestId) { mutableStateOf(0) }
    // H8: per-hunk review — every hunk kept by default; a subset is answered through allowHunks, never « Toujours ».
    val hunkIds = (state as? TeDemandeUiState.AskFile)?.hunks?.map { it.id }.orEmpty()
    // F5 (AUDIT A #71): the unticked hunks survive a rotation (they all came back ticked and « Autoriser » sent them all).
    var kept by androidx.compose.runtime.saveable.rememberSaveable(
        state.requestId,
        stateSaver = androidx.compose.runtime.saveable.listSaver<List<String>, String>(save = { it }, restore = { it }),
    ) { mutableStateOf(hunkIds) }
    val keptOrdered = hunkIds.filter { it in kept }
    val subset = hunkIds.isNotEmpty() && keptOrdered.size < hunkIds.size
    LaunchedEffect(state.requestId, waiting) { if (waiting) haptics.perform(ApprovalHapticKind.GestureStart) }
    val shape = RoundedCornerShape(OutlawTheme.radius.lg)
    Column(
        modifier
            .fillMaxWidth()
            .approvalLift(lifted = waiting, reduceMotion = reduceMotion)
            .approvalWiggle(trigger = wiggle, reduceMotion = reduceMotion)
            .clip(shape)
            .background(c.surfaceRaised, shape)
            .approvalRail(visible = waiting, reduceMotion = reduceMotion, color = c.accent)
            .border(1.dp, if (waiting) c.pendingBorder else c.border, shape)
            .padding(OutlawSpacing.cardPadding)
            .testTag("te_demande_${state.kind.stateName}"),
        verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x3),
    ) {
        Header(waiting)
        Column(verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x1)) {
            Text(
                title(state),
                style = OutlawType.titleMedium,
                color = c.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                state.agent.line(),
                style = OutlawType.bodySmall,
                color = c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Body(state, actions, keptOrdered, onToggleHunk = { id -> kept = if (id in kept) kept - id else kept + id })
        Answers(
            state = state,
            enabled = phase == AskPhase.Waiting,
            actions = actions,
            onAllow = {
                haptics.perform(ApprovalHapticKind.Confirm)
                if (subset) actions.allowHunks(state.requestId, keptOrdered) else actions.allow(state.requestId)
            },
            onRefuse = { haptics.perform(ApprovalHapticKind.Reject); wiggle++; actions.refuse(state.requestId) },
            onAlways = { haptics.perform(ApprovalHapticKind.LongPress); actions.alwaysAllow(state.requestId) },
            onAnswer = { text -> haptics.perform(ApprovalHapticKind.Confirm); actions.answer(state.requestId, text) },
            subset = subset,
            keptCount = keptOrdered.size,
            total = hunkIds.size,
        )
    }
}

/** The header mark (TeDemandeLogoTest). */
internal const val TE_DEMANDE_LOGO_TAG = "te_demande_logo"

@Composable
private fun Header(waiting: Boolean) {
    val c = OutlawTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        // 4.6.1 (Guest 2026-10-30): the current A mark (ring + emerald dot), the ring in the label's colour.
        Box(Modifier.testTag(TE_DEMANDE_LOGO_TAG)) { OutlawLogo(size = 20.dp, color = c.textSecondary) }
        Spacer(Modifier.width(OutlawSpacing.x2))
        // 0.2.0 E1: in an agent's chat the card says who asks (« Jules te demande »); elsewhere « Outlaw te demande ».
        val asker = com.jarves.mh.ui.myagents.LocalChatAgent.current?.name
        Text(
            if (asker != null) stringResource(R.string.v020_appr_header, asker) else stringResource(R.string.a_header),
            style = OutlawType.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.W600),
            color = c.textSecondary,
            modifier = Modifier.weight(1f),
        )
        if (waiting) NeedsYouDot()
    }
}

@Composable
private fun title(state: TeDemandeUiState): String {
    // Approvals rework: in Auto/Libre the classifier names the action, one clear sentence « L’agent veut … ».
    // 0.2.0 E1: « Jules veut accéder à Internet » when the card sits in an agent's chat.
    val asker = com.jarves.mh.ui.myagents.LocalChatAgent.current?.name
    state.wantsOrNull?.let {
        return if (asker != null) stringResource(R.string.v020_appr_wants, asker, stringResource(ApprovalKindText.wants(it)))
        else stringResource(R.string.appr_card_wants, stringResource(ApprovalKindText.wants(it)))
    }
    return classicTitle(state)
}

@Composable
private fun classicTitle(state: TeDemandeUiState): String = when (state) {
    is TeDemandeUiState.AskFile -> pluralStringResource(
        if (state.delete) R.plurals.a_title_delete else R.plurals.a_title_edit,
        state.files.size,
        state.files.size,
        state.scope,
    )
    is TeDemandeUiState.AskShell -> stringResource(R.string.a_title_shell, state.scope)
    is TeDemandeUiState.AskNetwork -> stringResource(R.string.a_title_network, state.site)
    is TeDemandeUiState.AskTrust -> stringResource(R.string.a_title_trust)
    is TeDemandeUiState.AskMcpData -> stringResource(R.string.a_title_mcp, state.server)
    is TeDemandeUiState.AskAndon -> state.question
    is TeDemandeUiState.AskExpired -> stringResource(R.string.a_title_expired)
}

/** Short label of what was asked, for the collapsed row and the notification (« npm test », « 3 fichiers »). */
fun TeDemandeUiState.whatLabel(): String = when (this) {
    is TeDemandeUiState.AskFile -> files.singleOrNull()?.path?.substringAfterLast('/') ?: "${files.size} × $scope"
    is TeDemandeUiState.AskShell -> command.lineSequence().first().take(60)
    is TeDemandeUiState.AskNetwork -> site
    is TeDemandeUiState.AskTrust -> projectName
    is TeDemandeUiState.AskMcpData -> server
    is TeDemandeUiState.AskAndon -> question.take(60)
    is TeDemandeUiState.AskExpired -> what.take(60)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Body(
    state: TeDemandeUiState,
    actions: TeDemandeActions,
    kept: List<String> = emptyList(),
    onToggleHunk: (String) -> Unit = {},
) {
    val c = OutlawTheme.colors
    when (state) {
        is TeDemandeUiState.AskFile -> Column {
            state.files.forEach { FileRow(it) }
            if (state.preview.isNotEmpty()) {
                Spacer(Modifier.height(OutlawSpacing.x2))
                CodeBlock {
                    state.preview.take(TeDemandeUiState.PREVIEW_LINES).forEach { line ->
                        val (fg, bg, sign) = when (line.kind) {
                            PreviewLineKind.Added -> Triple(c.diffAddText, c.diffAddBackground, "+")
                            PreviewLineKind.Removed -> Triple(c.diffDelText, c.diffDelBackground, "−")
                            PreviewLineKind.Context -> Triple(c.textSecondary, Color.Transparent, " ")
                        }
                        Text(
                            "$sign ${line.text}",
                            style = OutlawType.codeSmall,
                            color = fg,
                            modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = OutlawSpacing.x2),
                        )
                    }
                }
            }
            if (state.moreLines > 0) {
                FoldRow(pluralStringResource(R.plurals.a_more_lines, state.moreLines, state.moreLines)) { actions.seeAll(state.requestId) }
            }
            if (state.hunks.isNotEmpty()) HunkPicker(state.hunks, kept, onToggleHunk)
        }
        is TeDemandeUiState.AskShell -> CodeBlock {
            SelectionContainer {
                Text(state.command, style = OutlawType.code, color = c.textPrimary, modifier = Modifier.padding(OutlawSpacing.x3))
            }
        }
        is TeDemandeUiState.AskNetwork -> Column(verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x1)) {
            Text(state.site, style = OutlawType.bodyMedium.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
            Ltr {
                SelectionContainer { Text(state.url, style = OutlawType.codeSmall, color = c.textSecondary) }
            }
        }
        is TeDemandeUiState.AskTrust -> Column(verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x1)) {
            Text(
                stringResource(if (state.runsOnItsOwn.isEmpty()) R.string.a_trust_body_none else R.string.a_trust_body),
                style = OutlawType.body,
                color = c.textSecondary,
            )
            state.runsOnItsOwn.forEach { Ltr { Text(it, style = OutlawType.codeSmall, color = c.textPrimary) } }
        }
        is TeDemandeUiState.AskMcpData -> Text(stringResource(R.string.a_mcp_body, state.server), style = OutlawType.body, color = c.textSecondary)
        is TeDemandeUiState.AskAndon -> Text(stringResource(R.string.a_andon_timeout_note), style = OutlawType.bodySmall, color = c.textTertiary)
        is TeDemandeUiState.AskExpired -> Column(verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
            Text(
                stringResource(if (state.reason == ExpiredReason.AppKilled) R.string.a_expired_app_killed else R.string.a_expired_agent_stopped),
                style = OutlawType.body,
                color = c.textSecondary,
            )
            CodeBlock { Text(state.what, style = OutlawType.codeSmall, color = c.textSecondary, modifier = Modifier.padding(OutlawSpacing.x3)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answers(
    state: TeDemandeUiState,
    enabled: Boolean,
    actions: TeDemandeActions,
    onAllow: () -> Unit,
    onRefuse: () -> Unit,
    onAlways: () -> Unit,
    onAnswer: (String) -> Unit,
    subset: Boolean = false,
    keptCount: Int = 0,
    total: Int = 0,
) {
    when (state) {
        is TeDemandeUiState.AskExpired -> OutlawButton(
            stringResource(R.string.a_resume),
            { actions.resume(state.requestId) },
            Modifier.fillMaxWidth().testTag("te_demande_resume"),
        )
        is TeDemandeUiState.AskAndon -> if (state.multiple) StepsAnswers(state, enabled, onAnswer, onRefuse) else {
            // 0.2.1: the recommended answer is first and already picked: « Répondre » sends it in one tap.
            var draft by rememberSaveable(state.requestId) { mutableStateOf(state.recommended.orEmpty()) }
            val answerFocus = remember { FocusRequester() }
            Column(verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
                if (state.options.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(OutlawSpacing.x2), verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
                        // OutlawChip's own click area is its 36 dp pill; the 48 dp target is this wrapper (one node, merged label).
                        state.options.forEach { opt ->
                            Box(
                                Modifier
                                    .heightIn(min = OutlawSizes.touchMin)
                                    .selectable(selected = draft == opt, enabled = enabled, role = Role.RadioButton, onClick = { draft = opt }),
                                contentAlignment = Alignment.Center,
                            ) { OutlawChip(if (opt == state.recommended) stringResource(R.string.v021_recommended_option, opt) else opt, selected = draft == opt, enabled = enabled) }
                        }
                    }
                }
                OutlawTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = stringResource(R.string.a_andon_hint),
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth().focusRequester(answerFocus).testTag("te_demande_answer_field"),
                )
                OutlawButtonPair(
                    // Never a greyed-out primary (its light-mode label falls under the legibility bar): with nothing
                    // typed or picked, « Répondre » puts the cursor in the answer field instead of sending.
                    primary = ButtonSpec(
                        stringResource(R.string.a_reply),
                        { if (draft.isNotBlank()) onAnswer(draft) else runCatching { answerFocus.requestFocus() } },
                        enabled = enabled,
                    ),
                    secondary = ButtonSpec(stringResource(R.string.a_refuse), onRefuse, ButtonKind.Secondary, enabled = enabled),
                )
            }
        }
        else -> {
            var confirming by rememberSaveable(state.requestId) { mutableStateOf(false) }
            val always = if (subset) null else state.alwaysScopeOrNull
            if (confirming && always != null) {
                AlwaysConfirm(always, enabled, onConfirm = { confirming = false; onAlways() }, onCancel = { confirming = false })
                return
            }
            Column(verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x1)) {
                OutlawButtonPair(
                    primary = ButtonSpec(
                        if (subset) stringResource(R.string.uxh_allow_hunks, keptCount, total)
                        else stringResource(if (state is TeDemandeUiState.AskTrust) R.string.a_trust else R.string.a_allow),
                        onAllow,
                        enabled = enabled && (!subset || keptCount > 0),
                    ),
                    secondary = ButtonSpec(stringResource(R.string.a_refuse), onRefuse, ButtonKind.Secondary, enabled = enabled),
                )
                if (always != null) {
                    // A wrapping quiet button: the scope is never cut, at any font scale (MI-13 confirms it next).
                    QuietWrapButton(
                        // Design critic B1 R2 M3: the rule covers the command's family in the project — the button says which.
                        state.alwaysFamilyOrNull?.let { stringResource(R.string.appr_always_family, stringResource(R.string.appr_family_project, "\u2066$it\u2069")) }
                            ?: if (state.wantsOrNull != null) stringResource(R.string.appr_always_project) else stringResource(R.string.a_always, "\u2066$always\u2069"),
                        { confirming = true },
                        enabled,
                        Modifier.fillMaxWidth().testTag("te_demande_always"),
                    )
                }
            }
        }
    }
}

/** MI-13: the « Toujours autoriser » second confirmation, a small raised panel in place of the buttons. */
@Composable
private fun AlwaysConfirm(scope: String, enabled: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.md)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(c.surfaceOverlay, shape).padding(OutlawSpacing.x3).testTag("te_demande_always_confirm"),
        verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
    ) {
        // Gauntlet R1 (design M3): the command keeps its own direction inside an Arabic sentence (left-to-right isolate).
        val isolated = "\u2066$scope\u2069"
        Text(stringResource(R.string.a_always_confirm_title, isolated), style = OutlawType.titleSmall, color = c.textPrimary)
        Text(stringResource(R.string.a_always_confirm_body), style = OutlawType.bodySmall, color = c.textSecondary)
        OutlawButtonPair(
            primary = ButtonSpec(stringResource(R.string.a_always, isolated), onConfirm, enabled = enabled),
            secondary = ButtonSpec(stringResource(R.string.a_cancel), onCancel, ButtonKind.Secondary),
        )
    }
}

@Composable
private fun AnsweredRow(state: TeDemandeUiState, allowed: Boolean, modifier: Modifier) {
    val c = OutlawTheme.colors
    // Gauntlet R1 (design M3): the subject (often a command) keeps its own direction inside an Arabic sentence.
    val subject = "\u2066" + state.whatLabel().shortSubject() + "\u2069"
    val text = when {
        state is TeDemandeUiState.AskAndon && allowed -> stringResource(R.string.a_done_answered, subject)
        allowed -> stringResource(R.string.a_done_allowed, subject)
        else -> stringResource(R.string.a_done_refused, subject)
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin).padding(horizontal = OutlawSpacing.x1).testTag("te_demande_answered"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (allowed) OutlawIcons.Check else OutlawIcons.Close, null, Modifier.size(OutlawSizes.iconSmall), tint = if (allowed) c.success else c.textSecondary)
        Spacer(Modifier.width(OutlawSpacing.x2))
        // MI-11 collapsed row: the subject is shortened here (a long command keeps its start), never cut by layout.
        Text(text, style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FileRow(row: AskFileRow) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin), verticalAlignment = Alignment.CenterVertically) {
        Icon(OutlawIcons.Folder, null, Modifier.size(OutlawSizes.iconSmall), tint = c.textSecondary)
        Spacer(Modifier.width(OutlawSpacing.x2))
        Ltr {
            Text(
                row.path,
                style = OutlawType.codeSmall.copy(textDirection = TextDirection.Ltr),
                color = c.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.MiddleEllipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.width(OutlawSpacing.x2))
        if (row.added > 0) Text("+${row.added}", style = OutlawType.labelMedium.tabular(), color = c.diffAddText)
        if (row.added > 0 && row.removed > 0) Spacer(Modifier.width(OutlawSpacing.x1))
        if (row.removed > 0) Text("−${row.removed}", style = OutlawType.labelMedium.tabular(), color = c.diffDelText)
    }
}

/** « ⋯ N lignes de plus · Voir tout », a full-width 48 dp row (POLISH_CRITIC_v2 C2/C3). */
@Composable
private fun FoldRow(text: String, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin).clickable(role = Role.Button, onClick = onClick).testTag("te_demande_fold"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, style = OutlawType.bodySmall.copy(fontWeight = FontWeight.W500), color = c.textSecondary)
    }
}

@Composable
private fun CodeBlock(content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(OutlawTheme.radius.md)
    Ltr {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(c.codeBackground, shape).border(1.dp, c.border, shape).padding(vertical = OutlawSpacing.x1),
        ) { content() }
    }
}

/** Commands, paths and URLs read left to right even in Arabic (DESIGN_DOC §3). */
@Composable
private fun Ltr(content: @Composable () -> Unit) {
    if (LocalLayoutDirection.current == LayoutDirection.Ltr) content()
    else CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { content() }
}

/** At most [max] characters, ending in « … » when shortened (answered rows, MI-11). */
internal fun String.shortSubject(max: Int = 40): String = if (length <= max) this else take(max - 1).trimEnd() + "…"

@Composable
private fun QuietWrapButton(text: String, onClick: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    // Gauntlet R1 (design M2): a modest corner — a pill-shaped clip cut the first line of a tall (wrapped) button.
    val shape = RoundedCornerShape(OutlawTheme.radius.md)
    Box(
        modifier
            .heightIn(min = OutlawSizes.touchMin)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = OutlawSpacing.x3, vertical = OutlawSpacing.x2),
        contentAlignment = Alignment.Center,
    ) {
        // Gauntlet R1 (design M2): greedy line breaks over the full width — a long command wraps, never cut at font 150 %.
        Text(
            text,
            style = OutlawType.labelLarge.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Simple),
            color = if (enabled) c.textPrimary else c.textDisabled,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * 0.2.5 (CopilotKit « human in the loop », an AG-UI interrupt): the agent's plan as steps, one 48 dp checkbox row
 * each, all ticked first; « Lancer n/N étapes » sends the ticked ones (none ticked sends nothing, like the hunks).
 */
@Composable
private fun StepsAnswers(state: TeDemandeUiState.AskAndon, enabled: Boolean, onAnswer: (String) -> Unit, onRefuse: () -> Unit) {
    val c = OutlawTheme.colors
    var off by rememberSaveable(state.requestId) { mutableStateOf(listOf<Int>()) }
    val chosen = state.options.filterIndexed { i, _ -> i !in off }
    Column(verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
        Column(Modifier.fillMaxWidth().testTag("te_demande_steps")) {
            Text(stringResource(R.string.v025_steps_title), style = OutlawType.bodySmall, color = c.textSecondary)
            state.options.forEachIndexed { i, step ->
                val checked = i !in off
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = OutlawSizes.touchMin)
                        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { off = if (checked) off + i else off - i })
                        .testTag("te_demande_step_$i"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
                    Spacer(Modifier.width(OutlawSpacing.x2))
                    Text(
                        stringResource(R.string.v025_step_line, i + 1, step),
                        style = OutlawType.body,
                        color = if (checked) c.textPrimary else c.textTertiary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        OutlawButtonPair(
            primary = ButtonSpec(
                stringResource(R.string.v025_steps_run, chosen.size, state.options.size),
                { if (chosen.isNotEmpty()) onAnswer(com.jarves.mh.hooks.AndonProtocol.stepsAnswer(chosen, state.options)) },
                enabled = enabled,
            ),
            secondary = ButtonSpec(stringResource(R.string.a_refuse), onRefuse, ButtonKind.Secondary, enabled = enabled),
        )
    }
}

/** H8: one checkbox per hunk; the person keeps a subset, the rest is reverted by the engine. */
@Composable
private fun HunkPicker(hunks: List<HunkChoice>, kept: List<String>, onToggle: (String) -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(top = OutlawSpacing.x2).testTag("te_demande_hunks")) {
        Text(stringResource(R.string.uxh_hunks_title), style = OutlawType.bodySmall, color = c.textSecondary)
        hunks.forEach { h ->
            val checked = h.id in kept
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = OutlawSizes.touchMin)
                    .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle(h.id) })
                    .testTag("te_demande_hunk_${h.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = null)
                Spacer(Modifier.width(OutlawSpacing.x2))
                Text(
                    stringResource(R.string.uxh_hunk_line, h.path.substringAfterLast('/'), h.header, h.added, h.removed),
                    style = OutlawType.codeSmall,
                    color = c.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
