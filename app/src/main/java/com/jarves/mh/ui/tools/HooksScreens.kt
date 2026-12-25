package com.jarves.mh.ui.tools

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.tools.ApprovalDecision
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.tools.HookEvent
import com.jarves.mh.tools.HookRule
import com.jarves.mh.tools.HooksState
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.RowDivider
import com.jarves.mh.ui.design.RowGroup
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.SectionLabel
import com.jarves.mh.ui.design.SkeletonRows
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.rightFadeCue
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.height
import androidx.compose.material3.IconButton
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.font.FontFamily
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.settings.SettingsGlassDialog

@Composable
internal fun hookEventLabel(event: HookEvent): String = stringResource(
    when (event) {
        HookEvent.PRE_TOOL_USE -> R.string.d6_hook_pre_tool
        HookEvent.POST_TOOL_USE -> R.string.d6_hook_post_tool
        HookEvent.SESSION_START -> R.string.d6_hook_session_start
        HookEvent.PRE_INVOCATION -> R.string.d6_hook_pre_invocation
        HookEvent.POST_INVOCATION -> R.string.d6_hook_post_invocation
        HookEvent.STOP -> R.string.d6_hook_stop
    },
)

/**
 * DSP-C2 §6: Hooks et approbations of one project — the workspace page. The same sections live on Réglages ›
 * Approbations ([hooksSections]): « Toujours autorisé » rows (tap or a11y action to remove, after a confirmation) and
 * « Règles » rows (event title, mono command, iOS switch) with an « Ajouter » row; footer names .agents/hooks.json.
 * The old explanatory header card and the « Retirer » text buttons are gone.
 */
@Composable
fun HooksScreen(
    state: HooksState,
    onBack: () -> Unit,
    onAddRule: () -> Unit,
    onOpenRule: (HookRule) -> Unit,
    onToggleRule: (HookRule, Boolean) -> Unit,
    onForget: (String) -> Unit,
    onRetry: () -> Unit,
    projectName: String? = null,
) {
    val c = OutlawTheme.colors
    var forget by remember { mutableStateOf<String?>(null) }
    forget?.let { entry -> HooksForgetDialog(entry, onConfirm = { forget = null; onForget(entry) }, onDismiss = { forget = null }) }
    LargeTitleScaffold(
        title = stringResource(R.string.d6_hooks_title),
        navigation = {
            com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.tab_chat), onBack = onBack) // DRFIX8 (DR-DRFIX6 M2): the one back link, naming the parent
        },
        grouped = true,
    ) {
        item(key = "hooks-mode") {
            InsetGroupedSection {
                HooksStatusRow(
                    title = stringResource(R.string.d6_hooks_approval_mode),
                    subtitle = stringResource(if (state.approvalMode) R.string.d6_hooks_approval_on else R.string.d6_hooks_approval_off),
                )
            }
        }
        hooksSections(state, projectName, onAddRule, onOpenRule, onToggleRule, { forget = it }, onRetry)
    }
}

/** DSP-C2 §6: the hooks of one project as inset-grouped sections (Réglages › Approbations and the workspace page). */
internal fun LazyListScope.hooksSections(
    state: HooksState,
    projectName: String?,
    onAddRule: () -> Unit,
    onOpenRule: (HookRule) -> Unit,
    onToggleRule: (HookRule, Boolean) -> Unit,
    onAskForget: (String) -> Unit,
    onRetry: () -> Unit,
    /** Design critic B1 R2 M2: the levels page lists the « Toujours » rules once, in its own section; it passes false. */
    showAllowed: Boolean = true,
) {
    // DRFIX14: the separator is read inside each composable item (LazyListScope itself is not composable).
    val suffixName = projectName?.takeIf { it.isNotBlank() }
    state.error?.let { e ->
        item(key = "hooks-error") {
            val c = OutlawTheme.colors
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                ToolErrorNote(e, title = stringResource(R.string.d6_hooks_load_failed)) {
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.d6_retry), color = c.textPrimary, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
    // OUTLAW 0.2.2 B2 (Top 20 n°4): « Autorisations » of this agent — each « Toujours » with a switch to revoke it,
    // « Récemment bloqué » and the history (Hark), read from the app-private record of the person's answers.
    if (showAllowed) {
        item(key = "hooks-allowed") {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val key = state.projectKey
            val history = androidx.compose.runtime.remember(key, state.alwaysAllowed) {
                if (key == null) emptyList() else com.jarves.mh.hooks.ApprovalHistory.recent(ctx.filesDir, key)
            }
            com.jarves.mh.ui.approval.AutorisationsSections(
                grants = state.alwaysAllowed.map { it to (state.alwaysAllowedDaysLeft[it] ?: 0) },
                history = history,
                now = System.currentTimeMillis(),
                onRevoke = onAskForget,
                onAllowRetry = com.jarves.mh.ui.approval.LocalAllowAndRetry.current,
                header = suffixName?.let { com.jarves.mh.ui.design.joinSeparator() + it },
            )
        }
    }
    item(key = "hooks-rules") {
        InsetGroupedSection(
            header = stringResource(R.string.d6_hooks_section_rules) + suffixName?.let { com.jarves.mh.ui.design.joinSeparator() + it }.orEmpty(),
        ) {
            // 2.2 copy cut: an empty list is one short line (« Aucun hook »), no paragraph.
            if (state.rules.isEmpty() && !state.loading) InsetGroupedRow(title = stringResource(R.string.d6_hooks_empty), divider = false)
            state.rules.forEach { rule ->
                val matcher = if (rule.event.hasMatcher) com.jarves.mh.ui.design.joinSeparator() + (rule.matcher.takeUnless { it.isBlank() || it == "*" } ?: stringResource(R.string.d6_hook_all_tools)) else ""
                val title = hookEventLabel(rule.event) + matcher
                val ruleLabel = hookEventLabel(rule.event) + com.jarves.mh.ui.design.joinSeparator() + rule.command
                HookCodeCell(
                    title = title,
                    code = rule.command,
                    note = if (rule.managed) stringResource(R.string.d6_hook_managed) else null,
                    dimmed = !rule.enabled,
                    divider = true,
                    onClick = if (!rule.managed) { { onOpenRule(rule) } } else null,
                    trailing = if (!rule.managed) {
                        { OutlawSwitch(rule.enabled, { onToggleRule(rule, it) }, Modifier.minimumInteractiveComponentSize().semantics { contentDescription = ruleLabel }) }
                    } else null,
                )
            }
            IosAddRow(stringResource(if (state.rules.isEmpty()) R.string.d6_hooks_add_rule else R.string.d6_hooks_add_rule_short), onAddRule)
        }
    }
}

/** An inset-grouped cell with an optional title over a monospace command (hooks, always-allowed commands). */
@Composable
private fun HookCodeCell(
    title: String?,
    code: String,
    divider: Boolean,
    modifier: Modifier = Modifier,
    note: String? = null,
    dimmed: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickableRow(onClick) else Modifier)) {
        Row(
            // 48 dp: Android's minimum touch target (A11yAudit) — iOS's 44 would fail it.
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 16.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (title != null) {
                    Text(title, style = IosType.body, color = if (dimmed) c.textTertiary else c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    code,
                    style = (if (title != null) IosType.footnote else IosType.body).copy(fontFamily = FontFamily.Monospace),
                    color = if (title != null || dimmed) c.textSecondary else c.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note != null) Text(note, style = IosType.footnote, color = c.textTertiary)
            }
            if (trailing != null) trailing()
        }
        if (divider) IosHairline()
    }
}

/** The iOS inset hairline under a cell (16 dp leading inset). */
@Composable
internal fun IosHairline() {
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.width(16.dp))
        Box(Modifier.weight(1f).height(0.5.dp).background(OutlawTheme.colors.border))
    }
}

/** An « Ajouter … » row at the end of an inset group: accent plus icon and label (iOS add-row). */
@Composable
internal fun IosAddRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(
        modifier.fillMaxWidth().clickableRow(onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(OutlawIcons.Plus, contentDescription = null, modifier = Modifier.size(20.dp), tint = c.textSecondary)
        Text(label, style = IosType.body, color = c.textPrimary)
    }
}

/** Removing an always-allowed command asks once (the agent will ask again before running it). */
@Composable
internal fun HooksForgetDialog(entry: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    SettingsGlassDialog(
        title = stringResource(R.string.dspc_hooks_forget_title, entry),
        body = stringResource(R.string.dspc_hooks_forget_body),
        confirm = stringResource(R.string.d6_remove),
        destructive = true,
        onConfirm = onConfirm,
        dismissLabel = stringResource(R.string.action_cancel),
        onDismiss = onDismiss,
    )
}

/** Add/edit form for one hook rule (bottom sheet in [HooksRoute]; bare in screenshots). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HookRuleForm(
    initial: HookRule?,
    onSave: (HookRule) -> Unit,
    onCancel: () -> Unit,
    onDelete: (() -> Unit)? = null,
    initialShowErrors: Boolean = false,
    newId: () -> String = { "rule-" + System.currentTimeMillis() },
) {
    val c = OutlawTheme.colors
    var event by rememberSaveable { mutableStateOf(initial?.event ?: HookEvent.POST_TOOL_USE) }
    var matcher by rememberSaveable { mutableStateOf(initial?.matcher ?: "") }
    var command by rememberSaveable { mutableStateOf(initial?.command ?: "") }
    var timeout by rememberSaveable { mutableStateOf((initial?.timeoutSeconds ?: 30).toString()) }
    var showErrors by rememberSaveable { mutableStateOf(initialShowErrors) }
    val timeoutValue = timeout.trim().toIntOrNull()?.takeIf { it in 1..600 }
    val commandError = if (showErrors && command.isBlank()) stringResource(R.string.d6_field_required) else null
    val timeoutError = if (showErrors && timeoutValue == null) stringResource(R.string.d6_hook_timeout_format) else null
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.screen).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Text(
            stringResource(if (initial == null) R.string.d6_hooks_add_rule else R.string.d6_hook_edit_title),
            style = MaterialTheme.typography.titleMedium,
            color = c.textPrimary,
            modifier = Modifier.padding(top = Space.s2).semantics { heading() },
        )
        Text(stringResource(R.string.d6_hook_when), style = MaterialTheme.typography.labelLarge, color = c.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s2), verticalArrangement = Arrangement.spacedBy(Space.s1)) {
            HookEvent.entries.forEach { e ->
                FilterChip(
                    selected = e == event,
                    onClick = { event = e },
                    label = { Text(hookEventLabel(e)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = c.accentContainer,
                        selectedLabelColor = c.textPrimary,
                        labelColor = c.textSecondary,
                    ),
                )
            }
        }
        if (event.hasMatcher) {
            ToolsField(matcher, { matcher = it }, stringResource(R.string.d6_hook_matcher), placeholder = "run_command", mono = true)
        }
        ToolsField(command, { command = it }, stringResource(R.string.d6_hook_command), placeholder = "npm run lint", mono = true, singleLine = false, error = commandError)
        ToolsField(timeout, { timeout = it.filter(Char::isDigit).take(3) }, stringResource(R.string.d6_hook_timeout), mono = true, error = timeoutError)
        FormActions(
            onCancel = onCancel,
            saveLabel = stringResource(R.string.d6_save),
            delete = onDelete?.let { del ->
                {
                    TextButton(onClick = del, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.d6_delete), color = c.danger, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            onSave = {
                showErrors = true
                if (command.isNotBlank() && timeoutValue != null) {
                    onSave(
                        HookRule(
                            id = initial?.id ?: newId(),
                            event = event,
                            matcher = if (event.hasMatcher) matcher.trim() else "",
                            command = command.trim(),
                            timeoutSeconds = timeoutValue,
                            enabled = initial?.enabled ?: true,
                        ),
                    )
                }
            },
        )
        Spacer(Modifier.padding(bottom = Space.s4))
    }
}

/**
 * The inline approval card the chat shows while agy waits on the approval hook: what the agent
 * wants to do, the command or path in mono (LTR), an optional diff preview, and three answers with
 * 48 dp targets. [busy] greys the buttons while the answer is being delivered.
 */
@Composable
fun ApprovalCard(
    request: ApprovalRequest,
    onDecision: (ApprovalDecision) -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
    busy: Boolean = false,
) {
    // OUTLAW 0.2.2 B (Guest 2026-11-03: « je n'aime pas tes cartes d'approbation »): one plain question (« Supprimer 3
    // fichiers hors du projet ? »), a grey detail, « Détails › » for the whole call, emerald « Autoriser », text « Refuser »,
    // a small « Toujours pour ce projet » where the broker AND the UI guard allow it (never for payments or sends). The old
    // glass banner, its « Risque moyen » badge and its raw path are gone. `now` stays for callers.
    // FD4 minor 3 + I5: lane L's request.canAlwaysAllow AND FD4's UI classifier must both say yes.
    val canAlways = request.canAlwaysAllow && ApprovalRisk.canAlwaysAllow(request.kind, request.commandOrPath)
    val line = remember(request.id, request.commandOrPath) {
        com.jarves.mh.ui.approval.ApprovalSentence.of(request.tool, request.kind, request.commandOrPath, request.projectId, canAlways)
    }
    com.jarves.mh.ui.approval.ApprovalCardV022(
        line = line,
        onAllow = { onDecision(ApprovalDecision.ALLOW) },
        onRefuse = { onDecision(ApprovalDecision.DENY) },
        onAlways = { onDecision(ApprovalDecision.ALWAYS_ALLOW) },
        busy = busy,
        modifier = modifier,
        diffPreview = request.diffPreview?.takeIf { it.isNotBlank() }?.let { d -> { DiffPreview(d) } },
    )
}

/** First lines of a unified diff, tinted like the diff viewer, with its +N −M. */
@Composable
private fun DiffPreview(diff: String, maxLines: Int = 8) {
    val c = OutlawTheme.colors
    val lines = diff.lines().filterNot { it.startsWith("+++") || it.startsWith("---") || it.startsWith("diff ") || it.startsWith("index ") }
    val adds = lines.count { it.startsWith("+") }
    val dels = lines.count { it.startsWith("-") }
    val shown = lines.take(maxLines)
    Column(verticalArrangement = Arrangement.spacedBy(Space.s1)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = c.success)) { append("+$adds") }
                    append("  ")
                    withStyle(SpanStyle(color = c.danger)) { append("\u2212$dels") }
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
            val diffScroll = rememberScrollState()
            Box(Modifier.fillMaxWidth().background(c.codeBackground, Radius.shapeS).rightFadeCue(diffScroll, c.codeBackground).horizontalScroll(diffScroll).padding(vertical = Space.s2)) {
                Column(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max)) {
                    shown.forEach { line ->
                        val bg = when {
                            line.startsWith("+") -> c.success.copy(alpha = 0.14f)
                            line.startsWith("-") -> c.danger.copy(alpha = 0.14f)
                            else -> androidx.compose.ui.graphics.Color.Transparent
                        }
                        Text(
                            line.ifEmpty { " " },
                            style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize, lineHeight = MaterialTheme.typography.labelMedium.lineHeight, textDirection = TextDirection.Ltr),
                            color = when {
                                line.startsWith("@@") -> c.textTertiary
                                else -> c.textPrimary
                            },
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = Space.s3),
                        )
                    }
                    if (lines.size > maxLines) {
                        Text("…", style = CodeTextStyle, color = c.textTertiary, modifier = Modifier.padding(horizontal = Space.s3))
                    }
                }
            }
        }
    }
}

/** The site of an approval URL ("api.github.com"), or null when the text is not an http(s) URL. */
internal fun approvalHost(url: String): String? = runCatching {
    val u = java.net.URI(url.trim())
    u.host?.takeIf { (u.scheme == "http" || u.scheme == "https") && it.isNotBlank() }?.removePrefix("www.")
}.getOrNull()

/**
 * FL4 minor 9 + I5: "Faire confiance à ce projet ?" — the project's own hooks (.agents/hooks.json) start with
 * the agent, so the first run in a project that brings some waits for this answer. Lists every command
 * (mono, LTR, whole); Faire confiance records the trust, Refuser leaves the run stopped.
 */
@Composable
fun ProjectTrustDialog(commands: List<String>, onTrust: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        ProjectTrustPanel(commands, onTrust, onDismiss)
    }
}

/** The dialog's panel, alone (the screenshot tests render it without a window). */
@Composable
fun ProjectTrustPanel(commands: List<String>, onTrust: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Surface(modifier = modifier.fillMaxWidth(), shape = Radius.shapeL, color = c.surfaceRaised) {
        Column(Modifier.padding(Space.s5), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).background(c.accentContainer, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Extension, null, Modifier.size(18.dp), tint = c.textPrimary)
                }
                Spacer(Modifier.width(Space.s3))
                Text(
                    stringResource(R.string.fl4_trust_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
            Text(stringResource(R.string.fl4_trust_needed), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            ApprovalCommandBlock(commands.joinToString("\n"), maxHeight = 200.dp, highlightOperators = true)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
                SecondaryButton(stringResource(R.string.d6_approval_deny), onDismiss, Modifier.weight(1f))
                PrimaryButton(stringResource(R.string.fl4_trust_action), onTrust, Modifier.weight(1f))
            }
        }
    }
}

/**
 * The read-only approval-mode row: the inset-grouped row's layout, but its explanation is never cut (font 1.5 makes
 * it 4+ lines; the shared row caps subtitles at 3), and 48 dp tall like every lot-C row.
 */
@Composable
private fun HooksStatusRow(title: String, subtitle: String) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 11.dp).semantics(mergeDescendants = true) {}) {
        Text(title, style = IosType.body, color = c.textPrimary)
        Text(subtitle, style = IosType.footnote, color = c.textSecondary)
    }
}
