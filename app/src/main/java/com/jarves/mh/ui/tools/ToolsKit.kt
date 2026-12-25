package com.jarves.mh.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.OutlawTopBar
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Dp
import com.jarves.mh.ui.design.rightFadeCue
import com.jarves.mh.ui.design.bottomFadeCue

/** Shared pieces of the 0.4 tools screens (MCP, hooks, Git): one header, one error note, mono text. */

/** Sub-screen header with a back arrow (Settings › Serveurs MCP, Projet › Git). */
@Composable
internal fun ToolsTopBar(title: String, onBack: () -> Unit, subtitle: String? = null, backLabel: String? = null, actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {}) {
    // Lane S3 + UXA DS-E #44: inside an Outlaw sheet the page closes the sheet with the one × on the right (SheetCloseButton);
    // full screen it goes back with the arrow on the left.
    val inSheet = com.jarves.mh.ui.sheets.LocalInOutlawSheet.current
    val navigation: (@Composable () -> Unit)? = if (inSheet) null else {
        {
            // DRFIX6 (DR-UXA MUST 9): the app's one back control, not Material's ← arrow (Git, MCP, tools). DRFIX8 (DR-DRFIX6
            // M2): it names the parent (« ‹ Discussion », « ‹ Réglages »); the title is centred by OutlawTopBar.
            com.jarves.mh.ui.engines.IosBackLink(backLabel ?: stringResource(R.string.d6_back), onBack = onBack)
        }
    }
    OutlawTopBar(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.statusBarsPadding(),
        navigation = navigation,
        actions = {
            actions()
            if (inSheet) com.jarves.mh.ui.sheets.SheetCloseButton(onBack)
        },
    )
}

/** A small status dot (8 dp) with its meaning for TalkBack given by the row's text. */
@Composable
internal fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(8.dp).background(color, CircleShape))
}

/** Mono, always left-to-right (commands, paths, URLs read the same in Arabic). */
@Composable
internal fun MonoText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = OutlawTheme.colors.textPrimary,
    maxLines: Int = Int.MAX_VALUE,
    small: Boolean = false,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Text(
            text,
            modifier = modifier,
            style = CodeTextStyle.copy(
                fontSize = if (small) MaterialTheme.typography.labelMedium.fontSize else MaterialTheme.typography.bodySmall.fontSize,
                lineHeight = if (small) MaterialTheme.typography.labelMedium.lineHeight else MaterialTheme.typography.bodySmall.lineHeight,
                textDirection = TextDirection.Ltr,
            ),
            color = color,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * A code-surface block (MCP/hook command, error detail) that scrolls sideways instead of wrapping, with the
 * right-edge fade while more is hidden to the right (FD4, critique minor 13).
 */
@Composable
internal fun CodeBlock(text: String, modifier: Modifier = Modifier, maxLines: Int = 12, wrap: Boolean = false) {
    val c = OutlawTheme.colors
    val scroll = rememberScrollState()
    // FX111d (DR-FX111d MUST-1): a wrapped detail is prose in the phone's language (e.g. the Arabic refusal) — it keeps the
    // surrounding layout direction, resolves its own text direction and uses the body font. Commands/logs stay LTR mono.
    val outer = LocalLayoutDirection.current
    CompositionLocalProvider(LocalLayoutDirection provides if (wrap) outer else LayoutDirection.Ltr) {
        Box(
            modifier.fillMaxWidth().background(c.codeBackground, Radius.shapeS)
                // FX111b (DEV11 item 2): an error detail is prose and wraps; commands and logs keep the sideways scroll.
                .then(if (wrap) Modifier else Modifier.rightFadeCue(scroll, c.codeBackground).horizontalScroll(scroll))
                .padding(horizontal = Space.s3, vertical = Space.s2),
        ) {
            Text(
                text,
                style = if (wrap) MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content)
                else CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize, lineHeight = MaterialTheme.typography.labelMedium.lineHeight, textDirection = TextDirection.Ltr),
                color = c.textPrimary,
                softWrap = wrap,
                maxLines = maxLines,
                overflow = if (wrap) TextOverflow.Ellipsis else TextOverflow.Clip,
            )
        }
    }
}

/**
 * FX111b (DEV11 item 2): an MCP text in the phone's language where the app knows the sentence — today the private-address
 * refusal, which names this language's own settings screen (settings_title) instead of the French « Réglages ».
 */
@Composable
internal fun localizedMcpText(text: String): String {
    val m = com.jarves.mh.outlaw.tool.mcp.McpDestination.findPrivateRefusal(text) ?: return text
    val local = stringResource(R.string.mcp_refused_private, m.host, m.address, stringResource(R.string.settings_title))
    return text.replaceRange(m.range, local)
}

/**
 * One line of mono text (an MCP server's command, a hook's command) that scrolls sideways with the right-edge
 * fade instead of ending in "…" (FD4 minor 13): the end of a command is often the part that matters.
 */
@Composable
internal fun ScrollingMonoLine(text: String, modifier: Modifier = Modifier, color: Color = OutlawTheme.colors.textSecondary, fade: Color = OutlawTheme.colors.surface) {
    val scroll = rememberScrollState()
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxWidth().rightFadeCue(scroll, fade).horizontalScroll(scroll)) {
            Text(
                text,
                style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize, lineHeight = MaterialTheme.typography.labelMedium.lineHeight, textDirection = TextDirection.Ltr),
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

/**
 * The command or path an approval card asks about, shown WHOLE (FD4, critique R4-M2): wrapped, every line,
 * monospace LTR, shell operators (&& || | ; > $( `) tinted so a chained or redirected command stands out.
 * A very long command scrolls inside [maxHeight] with a bottom fade, and "N lignes" says how long it is.
 */
@Composable
internal fun ApprovalCommandBlock(text: String, modifier: Modifier = Modifier, maxHeight: Dp = 240.dp, highlightOperators: Boolean = true) {
    val c = OutlawTheme.colors
    val scroll = rememberScrollState()
    val lines = remember(text) { text.trimEnd().lines().size }
    val annotated = remember(text, highlightOperators, c) {
        buildAnnotatedString {
            append(text)
            if (highlightOperators) {
                ApprovalRisk.operatorRanges(text).forEach { r ->
                    addStyle(SpanStyle(color = c.warning, fontWeight = FontWeight.Bold), r.first, r.last + 1)
                }
            }
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s1)) {
        if (lines > 1) {
            Text(
                pluralStringResource(R.plurals.fd4_cmd_lines, lines, lines),
                style = MaterialTheme.typography.labelMedium,
                color = c.textTertiary,
            )
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                Modifier.fillMaxWidth().heightIn(max = maxHeight).background(c.codeBackground, Radius.shapeS)
                    .bottomFadeCue(scroll, c.codeBackground)
                    .verticalScroll(scroll)
                    .padding(horizontal = Space.s3, vertical = Space.s2),
            ) {
                Text(
                    annotated,
                    style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize, lineHeight = MaterialTheme.typography.bodySmall.lineHeight, textDirection = TextDirection.Ltr),
                    color = c.textPrimary,
                    softWrap = true,
                )
            }
        }
    }
}

/**
 * A form's bottom actions: [delete] (optional) at the start, Annuler and the primary save at the end. At 150 %
 * text the three don't fit one line ("Enregistr…"), so the delete action takes its own line (FD4 R4-M7).
 */
@Composable
internal fun FormActions(onCancel: () -> Unit, saveLabel: String, onSave: () -> Unit, delete: (@Composable () -> Unit)? = null) {
    val c = OutlawTheme.colors
    val large = com.jarves.mh.ui.design.isLargeText()
    Column(verticalArrangement = Arrangement.spacedBy(Space.s1)) {
        if (large && delete != null) delete()
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s2), verticalAlignment = Alignment.CenterVertically) {
            if (!large && delete != null) delete()
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.d6_cancel), color = c.textSecondary) }
            com.jarves.mh.ui.design.PrimaryButton(saveLabel, onClick = onSave)
        }
    }
}

/** French-first sentence for a typed tools error. */
@Composable
internal fun toolErrorText(error: ToolError): String = stringResource(toolErrorRes(error.kind))

/** The sentence's resource for [kind] (F2: also read outside composition, e.g. Connecteurs' add result). */
internal fun toolErrorRes(kind: ToolErrorKind): Int =
    when (kind) {
        ToolErrorKind.RUNTIME_UNAVAILABLE -> R.string.d6_err_runtime
        ToolErrorKind.NETWORK -> R.string.d6_err_network
        ToolErrorKind.AUTH_REQUIRED -> R.string.d6_err_auth
        ToolErrorKind.COMMAND_NOT_FOUND -> R.string.d6_err_command
        ToolErrorKind.TIMEOUT -> R.string.d6_err_timeout
        ToolErrorKind.INVALID_INPUT -> R.string.d6_err_invalid
        ToolErrorKind.GIT_NO_REMOTE -> R.string.d6_git_err_no_remote
        ToolErrorKind.GIT_CONFLICT -> R.string.d6_git_err_conflict
        ToolErrorKind.GIT_REJECTED -> R.string.d6_git_err_rejected
        ToolErrorKind.GIT_NOTHING_TO_COMMIT -> R.string.d6_git_err_nothing
        ToolErrorKind.GIT_NOT_A_REPO -> R.string.d6_git_err_not_repo
        ToolErrorKind.OTHER -> R.string.d6_err_other
    }

/**
 * Error note: danger icon, plain sentence, optional raw detail behind "Détails", optional actions
 * (Réessayer, Fermer). Same shape everywhere in the tools screens.
 */
@Composable
internal fun ToolErrorNote(
    error: ToolError,
    modifier: Modifier = Modifier,
    title: String? = null,
    body: String? = null,
    // FX111c (RV-FX111b SHOULD-3): only an MCP test failure is prose that should wrap (DEV11 item 2); Git and hooks
    // details are command output and keep the one-line sideways scroll they always had.
    // FX111d: before `actions` so callers' trailing lambda still binds to `actions`.
    wrapDetail: Boolean = false,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val c = OutlawTheme.colors
    var open by remember(error) { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().background(c.danger.copy(alpha = if (c.isDark) 0.12f else 0.07f), Radius.shapeM).padding(Space.s4),
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(20.dp), tint = c.danger)
            Spacer(Modifier.width(Space.s3))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (title != null) Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Text(body ?: toolErrorText(error), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
            }
        }
        // Code critic r3 S3: a clipped git output says so in the person's language.
        val tooLong = stringResource(R.string.tool_output_too_long)
        val detail = error.detail?.takeIf { it.isNotBlank() }?.let {
            if (it == com.jarves.mh.tools.impl.ExecOutput.TOO_LONG_SUMMARY) tooLong else localizedMcpText(it)
        }
        if (open && detail != null) CodeBlock(detail, maxLines = 8, wrap = wrapDetail)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (detail != null) {
                TextButton(onClick = { open = !open }) {
                    Text(stringResource(if (open) R.string.d6_hide_details else R.string.d6_details), color = c.textSecondary)
                }
            }
            actions()
        }
    }
}

/** Empty state: line icon, title, one-sentence body, optional action. Centred in the space left. */
@Composable
internal fun ToolsEmptyState(icon: ImageVector, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable ColumnScope.() -> Unit)? = null) {
    val c = OutlawTheme.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.s5, vertical = Space.s6),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        Box(Modifier.size(56.dp).background(c.surfaceRaised, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(26.dp), tint = c.textSecondary)
        }
        Spacer(Modifier.height(Space.s2))
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.textPrimary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(Space.s3)); action() }
    }
}

/** A labelled text field in the kit's shape; [mono] for commands/URLs (LTR), [error] shows below it. */
@Composable
internal fun ToolsField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    mono: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    error: String? = null,
    supporting: String? = null,
) {
    val c = OutlawTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { p -> { Text(p, color = c.textTertiary, style = if (mono) CodeTextStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize) else MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        singleLine = singleLine,
        minLines = minLines,
        isError = error != null,
        supportingText = (error ?: supporting)?.let { s -> { Text(s, color = if (error != null) c.danger else c.textTertiary) } },
        textStyle = if (mono) {
            CodeTextStyle.copy(color = c.textPrimary, fontSize = MaterialTheme.typography.bodyMedium.fontSize, textDirection = TextDirection.Ltr)
        } else {
            MaterialTheme.typography.bodyLarge.copy(color = c.textPrimary)
        },
        shape = Radius.shapeS,
        modifier = modifier.fillMaxWidth(),
    )
}

/** Full-height column for a tools sub-screen: header, then [content] filling the rest. */
@Composable
internal fun ToolsScaffold(header: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
        header()
        // DR-DSPOLISH SHOULD (MCP light): a tools page is not a grouped page (its background is the plain page colour), so
        // its InsetGroupedSections take the grey card (P20 S2) instead of white on white.
        androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.design.ios.LocalIosGroupedPage provides false) { content() }
    }
}

/** Relative time in the user's language ("il y a 2 h"), from the platform. */
internal fun relativeTime(millis: Long, now: Long): String =
    android.text.format.DateUtils.getRelativeTimeSpanString(
        millis, now, android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()
