package com.jarves.mh.ui

import androidx.compose.ui.draw.clipToBounds
import com.jarves.mh.ui.design.rightFadeCue
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.contentDescription
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.design.MiddleEllipsisText
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.HourglassTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.jarves.mh.ui.design.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.RoundedCornerShape
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/** What a diff card can do; all keyed by the card's message id, and a null path means every file. */
internal data class TurnChangeActions(
    val keep: (String, String?) -> Unit,
    val revert: (String, String?) -> Unit,
    val reapply: (String, String?) -> Unit,
    val loadDiff: suspend (String, String) -> List<DiffLine>,
)

private const val VISIBLE_FILES = 5

/**
 * The files a turn changed (critique B2), under the turn: path, +N / −M, tap for the diff.
 * Valider: each file waits for Garder / Annuler. Auto: already kept, with Annuler; an undone file
 * offers Rétablir (undo of the undo).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TurnChangesCard(
    messageId: String,
    changes: TurnChanges,
    actions: TurnChangeActions?,
    initialOpenPath: String? = null,
    /** The file whose diff is unfolded under its row (Guest 2026-10-24: a foldable diff in the Fil). */
    initialFoldPath: String? = null,
    /** Diffs already in hand (previews, tests): no load. */
    preloadedDiffs: Map<String, List<DiffLine>> = emptyMap(),
) {
    val colors = OutlawTheme.colors
    var showAll by rememberSaveable(messageId) { mutableStateOf(false) }
    var openPath by rememberSaveable(messageId) { mutableStateOf(initialOpenPath) }
    var foldPath by rememberSaveable(messageId) { mutableStateOf(initialFoldPath) }
    val pending = changes.pending
    val allReverted = changes.files.all { it.decision == FileDecision.REVERTED }
    // Guest 2026-10-24 (code steps): the same box-free look as the image / video cards — no fill, one hairline.
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = androidx.compose.ui.graphics.Color.Transparent,
        border = BorderStroke(0.5.dp, colors.borderStrong),
        // beta2: the diff never draws past its card (a long line ran under the composer's « + »).
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clipToBounds(),
    ) {
        Column(Modifier.padding(vertical = Space.s2)) {
            Row(
                Modifier.padding(horizontal = Space.s3, vertical = Space.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (pending) Icons.Outlined.HourglassTop else Icons.Outlined.EditNote,
                    null,
                    Modifier.size(18.dp),
                    tint = if (pending) colors.accentText else colors.textSecondary,
                )
                Spacer(Modifier.width(Space.s2))
                Text(
                    pluralStringResource(R.plurals.l03_diff_files_changed, changes.files.size, changes.files.size),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(Space.s2))
                LineCounts(changes.additions, changes.deletions)
            }
            Text(
                when {
                    pending -> stringResource(R.string.l03_diff_status_pending)
                    allReverted -> stringResource(R.string.l03_diff_status_reverted)
                    changes.keptOnSend > 0 -> pluralStringResource(R.plurals.l03_diff_kept_on_send, changes.keptOnSend, changes.keptOnSend)
                    changes.mode == AgyMode.REVIEW -> stringResource(R.string.l03_diff_status_kept)
                    else -> stringResource(R.string.l03_diff_status_auto)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (pending) colors.accentText else colors.textTertiary,
                modifier = Modifier.padding(start = Space.s3 + 18.dp + Space.s2, end = Space.s3),
            )
            Spacer(Modifier.size(Space.s1))
            val visible = if (showAll) changes.files else changes.files.take(VISIBLE_FILES)
            visible.forEach { file ->
                val folded = foldPath == file.path
                // beta2 (Guest 2026-10-24): the code card opens / closes on one spring (400 / 0.82): the diff grows out of
                // the file row (expandVertically + fadeIn), the chevron turns on the same spring, a light tick on open.
                val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                FileRow(
                    file = file,
                    onOpen = {
                        if (!folded) com.jarves.mh.ui.motion.OutlawHaptics.tick(haptic)
                        foldPath = if (folded) null else file.path
                    },
                    onRevert = actions?.let { a -> { com.jarves.mh.ui.motion.OutlawHaptics.confirm(haptic); a.revert(messageId, file.path) } },
                    onReapply = actions?.let { a -> { com.jarves.mh.ui.motion.OutlawHaptics.confirm(haptic); a.reapply(messageId, file.path) } },
                    expanded = folded,
                )
                val reduced = com.jarves.mh.ui.motion.LocalReducedMotion.current
                androidx.compose.animation.AnimatedVisibility(
                    visible = folded,
                    enter = if (reduced) androidx.compose.animation.EnterTransition.None else
                        androidx.compose.animation.expandVertically(com.jarves.mh.ui.obsidian.ObsidianMotion.fold()) +
                            androidx.compose.animation.fadeIn(com.jarves.mh.ui.obsidian.ObsidianMotion.fold()),
                    exit = if (reduced) androidx.compose.animation.ExitTransition.None else
                        androidx.compose.animation.shrinkVertically(com.jarves.mh.ui.obsidian.ObsidianMotion.fold()) +
                            androidx.compose.animation.fadeOut(com.jarves.mh.ui.obsidian.ObsidianMotion.fold()),
                ) {
                    InlineDiff(messageId, file, actions, preloadedDiffs[file.path], onFullScreen = { openPath = file.path })
                }
            }
            if (!showAll && changes.files.size > VISIBLE_FILES) {
                TextButton(onClick = { showAll = true }, modifier = Modifier.padding(horizontal = Space.s1).heightIn(min = 48.dp)) {
                    Text(pluralStringResource(R.plurals.l03_diff_show_more, changes.files.size - VISIBLE_FILES, changes.files.size - VISIBLE_FILES))
                }
            }
            if (actions != null) {
                val footerHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = Space.s3, vertical = Space.s1),
                    horizontalArrangement = Arrangement.spacedBy(Space.s2, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(Space.s1),
                ) {
                    when {
                        pending -> {
                            OutlinedButton(onClick = { com.jarves.mh.ui.motion.OutlawHaptics.confirm(footerHaptic); actions.revert(messageId, null) }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.l03_diff_revert_all))
                            }
                            Button(
                                onClick = { actions.keep(messageId, null) },
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text(stringResource(R.string.l03_diff_keep_all)) }
                        }
                        allReverted -> TextButton(onClick = { actions.reapply(messageId, null) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.l03_diff_reapply_all))
                        }
                        else -> TextButton(onClick = { com.jarves.mh.ui.motion.OutlawHaptics.confirm(footerHaptic); actions.revert(messageId, null) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.l03_diff_revert_all), color = colors.textSecondary)
                        }
                    }
                }
                if (pending) {
                    Text(
                        stringResource(R.string.l03_diff_pending_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = Space.s3),
                    )
                }
            }
        }
    }
    val open = openPath?.let { path -> changes.files.firstOrNull { it.path == path } }
    if (open != null) {
        DiffViewer(
            messageId = messageId,
            file = open,
            actions = actions,
            onClose = { openPath = null },
        )
    }
}

@Composable
private fun LineCounts(additions: Int, deletions: Int, binary: Boolean = false) {
    val colors = OutlawTheme.colors
    if (binary) {
        Text(stringResource(R.string.l03_diff_binary_short), style = MaterialTheme.typography.labelMedium, color = colors.textTertiary)
        return
    }
    // Counts read the same in every language: "+12 −4", left to right.
    // Design loop r3 (judges r1 + r2): green / red are off the palette, and in Arabic the counts read « 1- 28+ ». The
    // added count takes the accent ink, the removed one the quiet grey; the run is its own left-to-right paragraph (Ltr layout
    // and TextDirection.Ltr), so no RTL paragraph can reorder its signs (no LRI/PDI marks: with them the 150 % diff viewer drew nothing in the counts' box).
    // Design loop r6 (judges r5 + r6b read « 1− » on the Arabic render of the one-paragraph pair): each count is its own
    // Text — its own paragraph, the sign first — in a left-to-right row; no marks (an LRM, like LRI/PDI, blanked the
    // 150 % diff viewer).
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val st = MaterialTheme.typography.labelMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(LINE_COUNTS_TAG)) {
            // A side that is zero is left out ("+38" for a new file), like a code review tool.
            // Design loop r9 (judges r9 + r9b, render: « 1- 28+ » in Arabic): the paragraph of a one-run Text still resolved
            // right-to-left under the Arabic UI, so a sign before digits moved behind them. The sign and the digits are two
            // Texts placed by the left-to-right row: no paragraph can reorder them, and no bidi mark is needed.
            // Design loop r15 (judges r14 + r14b: « +28 » and « Annuler » in the same blue read as two links; « +28 » and « −1 »
            // the same ink, no telling an addition from a deletion): the diff's own green and red (AA on the page, light and
            // dark), the action alone keeps the accent.
            if (additions > 0 || deletions == 0) SignedCount("+", additions, st, colors.diffAddText)
            if (deletions > 0) SignedCount("\u2212", deletions, st, colors.diffDelText)
        }
    }
}

/** Design loop r6: the « +28 −1 » pair (two paragraphs, left to right). */
const val LINE_COUNTS_TAG = "v027-line-counts"

@Composable
private fun FileRow(
    file: TurnFileChange,
    onOpen: () -> Unit,
    onRevert: (() -> Unit)?,
    onReapply: (() -> Unit)?,
    expanded: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = OutlawTheme.colors
    val reverted = file.decision == FileDecision.REVERTED
    val name = file.path.substringAfterLast('/')
    val dir = file.path.substringBeforeLast('/', "").takeIf(String::isNotEmpty)
    // m3: at large text the kind ("nouveau") moves under the name, and the actions under the row.
    val large = isLargeText()
    val kind = kindLabel(file)
    val info: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.padding(vertical = Space.s1)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // File name first, cut in the middle ("ThemeTo…ens.kt"): the start and the extension stay.
                MiddleEllipsisText(
                    name,
                    style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize, fontWeight = FontWeight.Medium),
                    color = if (reverted) colors.textTertiary else colors.textPrimary,
                    textDecoration = if (reverted) TextDecoration.LineThrough else null,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (kind != null && !large) {
                    Spacer(Modifier.width(Space.s2))
                    KindChip(kind)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (kind != null && large) {
                    KindChip(kind)
                    Spacer(Modifier.width(Space.s2))
                }
                if (dir != null) {
                    // Paths are code: always left to right, even in Arabic.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            dir,
                            style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Spacer(Modifier.width(Space.s2))
                }
                if (reverted) {
                    Text(stringResource(R.string.l03_diff_file_reverted), style = MaterialTheme.typography.labelSmall, color = colors.textTertiary)
                } else {
                    LineCounts(file.additions, file.deletions, file.binary)
                }
            }
        }
    }
    // m6: the per-file decision in words. Keeping is the default (the footer's Tout garder, sending a
    // new message, or Garder in the full diff), so each row carries one labelled action: Défaire,
    // or Rétablir once undone. The file name keeps the room it needs at 360 dp.
    val actions: @Composable () -> Unit = {
        when (file.decision) {
            FileDecision.PENDING, FileDecision.KEPT -> onRevert?.let { FileAction(stringResource(R.string.l03_diff_revert), stringResource(R.string.l03_diff_revert_file, name), colors.textSecondary, it) }
            FileDecision.REVERTED -> onReapply?.let { FileAction(stringResource(R.string.l03_diff_reapply), stringResource(R.string.l03_diff_reapply_file, name), colors.textPrimary, it) }
        }
    }
    val rowModifier = modifier
        .fillMaxWidth()
        // beta2: « Défaire » slides the struck row a little under a soft amber flash, « Rétablir » under emerald.
        .then(com.jarves.mh.ui.motion.UndoFlash.modifier(reverted, colors.isDark))
        .heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.l03_diff_open), onClick = onOpen)
        .padding(start = Space.s3, end = Space.s1)
    if (large) {
        Column(rowModifier) {
            info(Modifier.fillMaxWidth().padding(end = Space.s2))
            Row(Modifier.align(Alignment.End)) { actions() }
        }
    } else {
        Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
            info(Modifier.weight(1f))
            actions()
            FoldChevron(expanded)
        }
    }
}

/** The row's fold cue: › closed, rotated a quarter turn open (spring). */
@Composable
private fun FoldChevron(expanded: Boolean) {
    val turn by androidx.compose.animation.core.animateFloatAsState(if (expanded) 90f else 0f, com.jarves.mh.ui.obsidian.ObsidianMotion.fold(), label = "fold")
    Icon(
        com.jarves.mh.ui.design.OutlawIcons.ChevronRight,
        null,
        Modifier.padding(horizontal = Space.s2).size(16.dp).graphicsLayer { rotationZ = turn },
        tint = OutlawTheme.colors.textTertiary,
    )
}

/** Lines shown unfolded in the Fil; the rest is one tap away in the full-screen diff. */
private const val INLINE_DIFF_LINES = 14

/**
 * The foldable diff under a file row (Guest 2026-10-24): the first lines of the hunk on the code block, the same
 * +/− colours as the full diff, then « Voir les différences » for the whole file full screen.
 */
@Composable
private fun InlineDiff(messageId: String, file: TurnFileChange, actions: TurnChangeActions?, preloaded: List<DiffLine>?, onFullScreen: () -> Unit) {
    val colors = OutlawTheme.colors
    var lines by remember(messageId, file.path) { mutableStateOf(preloaded) }
    LaunchedEffect(messageId, file.path) {
        if (lines == null) lines = actions?.let { runCatching { it.loadDiff(messageId, file.path) }.getOrNull() } ?: emptyList()
    }
    val loaded = lines ?: return
    val style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize)
    Column(Modifier.fillMaxWidth().padding(start = Space.s3, end = Space.s3, bottom = Space.s2)) {
        if (loaded.isNotEmpty() && !file.binary) {
            val shown = loaded.take(INLINE_DIFF_LINES)
            val digits = remember(loaded) { (loaded.maxOfOrNull { maxOf(it.oldLine ?: 0, it.newLine ?: 0) } ?: 0).toString().length.coerceAtLeast(2) }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                val scroll = rememberScrollState()
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.codeBackground)
                        .rightFadeCue(scroll, colors.codeBackground, 40.dp).horizontalScroll(scroll),
                ) {
                    Column(Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max).padding(vertical = Space.s1)) {
                        shown.forEach { line -> DiffLineRow(line, digits, style) }
                    }
                }
            }
        }
        TextButton(onClick = onFullScreen, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.l03_diff_open), style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
        }
    }
}

@Composable
private fun KindChip(label: Int) {
    val colors = OutlawTheme.colors
    Text(
        stringResource(label),
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
        maxLines = 1,
        modifier = Modifier.clip(Radius.shapeS).background(colors.codeBackground).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** A labelled per-file action; the content description names the file ("Défaire Theme.kt"). */
@Composable
private fun FileAction(label: String, description: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = Space.s2),
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { contentDescription = description },
    ) {
        Text(label, color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
    }
}

private fun kindLabel(file: TurnFileChange): Int? = when (file.kind) {
    FileChangeKind.ADDED -> R.string.l03_diff_kind_added
    FileChangeKind.DELETED -> R.string.l03_diff_kind_deleted
    FileChangeKind.MODIFIED -> null
}

@Composable
private fun SmallAction(label: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)) {
        Text(label, color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/**
 * Full-screen unified diff of one file: monospace, always left to right, scrolls both ways, with
 * the app's own tokens (success/danger tints, code background). Per-file action in the top bar.
 */
@Composable
internal fun DiffViewer(
    messageId: String,
    file: TurnFileChange,
    actions: TurnChangeActions?,
    onClose: () -> Unit,
    preloaded: List<DiffLine>? = null,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DiffViewerContent(messageId, file, actions, onClose, preloaded)
    }
}

@Composable
internal fun DiffViewerContent(
    messageId: String,
    file: TurnFileChange,
    actions: TurnChangeActions?,
    onClose: () -> Unit,
    preloaded: List<DiffLine>? = null,
) {
    val colors = OutlawTheme.colors
    var lines by remember(messageId, file.path) { mutableStateOf(preloaded) }
    LaunchedEffect(messageId, file.path) {
        if (lines == null) lines = actions?.let { runCatching { it.loadDiff(messageId, file.path) }.getOrNull() } ?: emptyList()
    }
    Surface(color = colors.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = Space.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // DRFIX8 (DR-DRFIX6 M2): the one back link, naming the parent.
                com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.tab_chat), description = stringResource(R.string.l03_diff_close), onBack = onClose)
                Column(Modifier.weight(1f)) {
                    // File name first, cut in the middle at large text ("tailw…fig.ts"), never its extension.
                    MiddleEllipsisText(
                        file.path.substringAfterLast('/'),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    LineCounts(file.additions, file.deletions, file.binary)
                }
                if (actions != null) {
                    when (file.decision) {
                        FileDecision.PENDING -> {
                            SmallAction(stringResource(R.string.l03_diff_revert), colors.textSecondary) { actions.revert(messageId, file.path) }
                            SmallAction(stringResource(R.string.l03_diff_keep), colors.textPrimary) { actions.keep(messageId, file.path) }
                        }
                        FileDecision.KEPT -> SmallAction(stringResource(R.string.l03_diff_revert), colors.textSecondary) { actions.revert(messageId, file.path) }
                        FileDecision.REVERTED -> SmallAction(stringResource(R.string.l03_diff_reapply), colors.textPrimary) { actions.reapply(messageId, file.path) }
                    }
                }
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    file.path,
                    style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                    color = colors.textTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Space.screen, vertical = Space.s1),
                )
            }
            val loaded = lines
            when {
                loaded == null -> Unit
                file.binary -> DiffMessage(stringResource(R.string.l03_diff_binary))
                loaded.isEmpty() -> DiffMessage(stringResource(R.string.l03_diff_unavailable))
                else -> DiffLines(loaded)
            }
        }
    }
}

@Composable
private fun DiffMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(Space.s5), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = OutlawTheme.colors.textSecondary)
    }
}

/** Longest line shown in full; past it the line is cut with an ellipsis (minified files). */
private const val MAX_LINE_CHARS = 600

@Composable
private fun DiffLines(lines: List<DiffLine>) {
    val colors = OutlawTheme.colors
    val style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.labelMedium.fontSize)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val digits = remember(lines) { (lines.maxOfOrNull { maxOf(it.oldLine ?: 0, it.newLine ?: 0) } ?: 0).toString().length.coerceAtLeast(2) }
    val longest = remember(lines) { lines.maxOfOrNull { it.text.length.coerceAtMost(MAX_LINE_CHARS) } ?: 0 }
    val charWidth = remember(style) { measurer.measure("0", style).size.width }
    // One shared horizontal scroll for the whole file: the lazy column gets the width of the longest line.
    val contentWidth = with(density) { (charWidth * (longest + digits * 2 + 4)).toDp() } + Space.s4
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        val scroll = rememberScrollState()
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.codeBackground)
                // m5: right-edge fade while lines run past the screen (same cue as code blocks).
                .rightFadeCue(scroll, colors.codeBackground)
                .horizontalScroll(scroll),
        ) {
            LazyColumn(Modifier.fillMaxHeight().widthIn(min = contentWidth).width(contentWidth)) {
                itemsIndexed(lines, key = { index, _ -> index }) { _, line -> DiffLineRow(line, digits, style) }
            }
        }
    }
}

@Composable
private fun DiffLineRow(line: DiffLine, digits: Int, style: androidx.compose.ui.text.TextStyle) {
    val colors = OutlawTheme.colors
    val background = when (line.type) {
        DiffLineType.ADDITION -> colors.success.copy(alpha = 0.14f)
        DiffLineType.DELETION -> colors.danger.copy(alpha = 0.14f)
        DiffLineType.INFO -> colors.textPrimary.copy(alpha = 0.05f)
        DiffLineType.CONTEXT -> androidx.compose.ui.graphics.Color.Transparent
    }
    val marker = when (line.type) {
        DiffLineType.ADDITION -> "+"
        DiffLineType.DELETION -> "\u2212"
        else -> " "
    }
    val text = if (line.text.length > MAX_LINE_CHARS) line.text.take(MAX_LINE_CHARS) + "…" else line.text
    Text(
        buildAnnotatedString {
            if (line.type == DiffLineType.INFO) {
                withStyle(SpanStyle(color = colors.textTertiary)) { append(text) }
            } else {
                withStyle(SpanStyle(color = colors.textTertiary)) {
                    append((line.oldLine?.toString() ?: "").padStart(digits))
                    append(" ")
                    append((line.newLine?.toString() ?: "").padStart(digits))
                    append(" ")
                }
                withStyle(
                    SpanStyle(
                        color = when (line.type) {
                            DiffLineType.ADDITION -> colors.success
                            DiffLineType.DELETION -> colors.danger
                            else -> colors.textTertiary
                        },
                    ),
                ) { append(marker) }
                append(" ")
                withStyle(SpanStyle(color = colors.textPrimary)) { append(text) }
            }
        },
        style = style,
        softWrap = false,
        maxLines = 1,
        modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = Space.s2, vertical = 1.dp),
    )
}

/**
 * Valider: agy went quiet after starting a command (it may be waiting for a consent Outlaw cannot
 * give yet). Never a silent hang: say it, and offer to rerun the turn in Auto.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewStallCard(onRerunInAuto: () -> Unit, onWait: () -> Unit, logFacts: () -> List<Pair<String, String?>> = { emptyList() }) {
    val colors = OutlawTheme.colors
    Surface(
        shape = Radius.shapeM,
        color = colors.warning.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.HourglassTop, null, Modifier.size(18.dp), tint = colors.warning)
                Spacer(Modifier.width(Space.s2))
                Text(stringResource(R.string.l03_review_stall_title), style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            }
            Text(stringResource(R.string.l03_review_stall_body), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.s2, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Space.s1),
            ) {
                CopyLogButton("valider-stall", logFacts)
                TextButton(onClick = onWait, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.l03_review_stall_wait), color = colors.textSecondary)
                }
                Button(
                    onClick = onRerunInAuto,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.l03_review_stall_rerun)) }
            }
        }
    }
}

/**
 * N-M1: "Relancer en Auto" never reverts on one tap. The dialog says what is lost: the running
 * command stops and the files the turn changed so far go back to before the message.
 */
@Composable
internal fun RerunInAutoDialog(preview: RerunPreview, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val colors = OutlawTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceRaised,
        title = { Text(stringResource(R.string.l03_rerun_confirm_title), color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                Text(stringResource(R.string.l03_rerun_confirm_stops), color = colors.textSecondary)
                when {
                    !preview.hasCheckpoint -> Text(stringResource(R.string.l03_rerun_confirm_no_checkpoint), color = colors.textSecondary)
                    preview.files.isEmpty() -> Text(stringResource(R.string.l03_rerun_confirm_none), color = colors.textSecondary)
                    else -> {
                        Text(stringResource(R.string.l03_rerun_confirm_files), color = colors.textSecondary)
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Column {
                                preview.files.take(RERUN_PREVIEW_MAX).forEach { path ->
                                    Text(
                                        path,
                                        style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (preview.files.size > RERUN_PREVIEW_MAX) {
                            Text(
                                pluralStringResource(R.plurals.l03_rerun_confirm_more, preview.files.size - RERUN_PREVIEW_MAX, preview.files.size - RERUN_PREVIEW_MAX),
                                color = colors.textTertiary,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.l03_rerun_confirm), color = colors.danger)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.l03_cancel)) }
        },
    )
}

private const val RERUN_PREVIEW_MAX = 8


/** Test tags of [TurnChangesLine]. */
internal const val TURN_CHANGES_LINE_TAG = "turn-changes-line"
internal const val TURN_CHANGES_COUNT_TAG = "turn-changes-count"
internal const val TURN_CHANGES_UNDO_TAG = "turn-changes-undo"

/** Design loop r11: the changes line's leading glyph (the quiet line rule). */
internal const val TURN_CHANGES_GLYPH_TAG = "turn-changes-glyph"

/**
 * Hotfix beta 3.1 (Guest 27 Oct, « comme Cursor / Claude Code »): what a turn changed is ONE small line at the end of
 * its answer, in the « A travaillé » style: « 1 fichier modifié +16 · Annuler ». No card, no border, no sentence, no
 * « Tout garder » (keeping is the default: the files are already on disk, and the next message keeps waiting ones).
 * The count opens each file's diff (with its own Défaire); « Annuler » undoes every file of the turn (the old « Tout
 * défaire »), then the line reads « Annulé ».
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TurnChangesLine(
    messageId: String,
    changes: TurnChanges,
    actions: TurnChangeActions?,
    modifier: Modifier = Modifier,
) {
    val colors = OutlawTheme.colors
    // Design loop r11 (judges r10 + r10b: the grey lines at 24 / 31 dp, 13 sp like the hours): the quiet line's rule — a
    // 20 dp state glyph, 10 dp, then 14 sp words — so « 2 fichiers modifiés » lines up under « Ce que j'ai fait ».
    // Design loop r12 (judges r11 + r11b): the quiet lines' one 13 sp meta style and glyph rule (v027.QUIET_*).
    val style = com.jarves.mh.ui.v027.QUIET_META_STYLE
    val allReverted = changes.files.all { it.decision == FileDecision.REVERTED }
    var openPath by rememberSaveable(messageId) { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val count = pluralStringResource(R.plurals.l03_diff_files_changed, changes.files.size, changes.files.size)
    // At large text the line may not fit one row: « · Annuler » then moves under the count, whole (never cut).
    // No tuck: its 48 dp node stays between the answer and the hour row (ChatL2Shots).
    FlowRow(modifier.testTag(TURN_CHANGES_LINE_TAG)) {
        Box(Modifier.heightIn(min = 48.dp).padding(end = com.jarves.mh.ui.v027.QUIET_GLYPH_GAP).testTag(TURN_CHANGES_GLYPH_TAG), contentAlignment = Alignment.Center) {
            Box(Modifier.size(com.jarves.mh.ui.v027.QUIET_GLYPH_BOX), contentAlignment = Alignment.CenterStart) {
                Icon(com.jarves.mh.ui.design.OutlawIcons.FileCode, null, Modifier.offset(x = com.jarves.mh.ui.v027.QUIET_FILE_OPTICAL).size(16.dp), tint = colors.textTertiary)
            }
        }
        Box {
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .then(
                        if (actions != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.l03_diff_open)) {
                            if (changes.files.size == 1) openPath = changes.files.first().path else menu = true
                        } else Modifier,
                    )
                    .padding(end = Space.s1)
                    .testTag(TURN_CHANGES_COUNT_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(count, style = style, color = colors.textTertiary, maxLines = 1)
                if (changes.additions > 0 || changes.deletions > 0) {
                    Spacer(Modifier.width(Space.s1))
                    LineCounts(changes.additions, changes.deletions)
                }
            }
            androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                changes.files.forEach { f ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(f.path.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = { menu = false; openPath = f.path },
                    )
                }
            }
        }
        if (allReverted || actions != null) Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(com.jarves.mh.ui.design.joinSeparator().trimStart(), style = style, color = colors.textTertiary)
        if (allReverted) {
            Text(stringResource(R.string.b3h1_changes_undone), style = style, color = colors.textTertiary, maxLines = 1)
        } else if (actions != null) {
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .clickable(role = Role.Button) { actions.revert(messageId, null) }
                    .padding(horizontal = Space.s1)
                    .testTag(TURN_CHANGES_UNDO_TAG),
                contentAlignment = Alignment.CenterStart,
            ) {
                // Design loop r4 (judge r3: « Annuler » in the metadata's grey did not read as an action): the action ink, 500.
                Text(stringResource(R.string.b3h1_changes_undo), style = style.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = colors.accentText, maxLines = 1)
            }
        }
        }
    }
    val open = openPath?.let { path -> changes.files.firstOrNull { it.path == path } }
    if (open != null) DiffViewer(messageId = messageId, file = open, actions = actions, onClose = { openPath = null })
}


/** Design loop r9: a sign and its count as two Texts in a left-to-right row (see [LineCounts]). */
@Composable
private fun SignedCount(sign: String, n: Int, style: androidx.compose.ui.text.TextStyle, color: androidx.compose.ui.graphics.Color) {
    // Design loop r11: the Latin face, so « − » is as wide as « + » under the Arabic UI too ([com.jarves.mh.ui.theme.OutlawFonts.Latin]).
    val latin = style.copy(fontFamily = com.jarves.mh.ui.theme.OutlawFonts.Latin)
    Row(Modifier.testTag(SIGNED_COUNT_TAG)) {
        Text(sign, style = latin, color = color, maxLines = 1)
        Text(n.toString(), style = latin, color = color, maxLines = 1)
    }
}

/** Test tag of one signed count (design loop r9). */
const val SIGNED_COUNT_TAG = "v027-signed-count"
