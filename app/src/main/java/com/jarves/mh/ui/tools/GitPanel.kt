package com.jarves.mh.ui.tools

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.tools.GitCommit
import com.jarves.mh.tools.GitFileChange
import com.jarves.mh.tools.GitFileStatus
import com.jarves.mh.tools.GitPanelState
import com.jarves.mh.tools.GitSyncOp
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.ui.DiffViewerContent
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
import com.jarves.mh.ui.design.ellipsisIsIntended

/**
 * Projet › ⋮ › Git. Pure UI over [GitPanelState] from [com.jarves.mh.tools.GitRepository.state]:
 * branch, ahead/behind with Récupérer/Envoyer, staged and unstaged files with checkboxes (tap = diff),
 * commit message + Valider, history. Errors are typed (no remote, sign-in needed, conflict…).
 */
@Composable
fun GitPanelScreen(
    state: GitPanelState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onToggleStaged: (GitFileChange) -> Unit,
    onStageAll: () -> Unit,
    onUnstageAll: () -> Unit,
    onOpenDiff: (GitFileChange) -> Unit,
    onCommit: (String) -> Unit,
    onPull: () -> Unit,
    onPush: () -> Unit,
    onDismissError: () -> Unit,
    projectName: String? = null,
    now: Long = System.currentTimeMillis(),
    initialMessage: String = "",
) {
    val c = OutlawTheme.colors
    var message by rememberSaveable { mutableStateOf(initialMessage) }
    ToolsScaffold(header = {
        ToolsTopBar(stringResource(R.string.d6_git_title), onBack, subtitle = projectName, backLabel = stringResource(R.string.tab_chat)) {
            IconButton(onClick = onRefresh, enabled = !state.loading && state.sync == null) {
                Icon(OutlawIcons.RefreshCw, stringResource(R.string.d6_refresh), tint = c.textPrimary)
            }
        }
    }) {
        val status = state.status
        if (status == null) {
            if (state.loading) SkeletonRows(count = 4)
            else state.error?.let { e ->
                Column(Modifier.padding(Space.screen)) {
                    ToolErrorNote(e, title = gitErrorTitle(e.kind), body = gitErrorBody(e.kind)) {
                        TextButton(onClick = onRefresh) { Text(stringResource(R.string.d6_retry), color = c.textPrimary, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        } else LazyColumn(contentPadding = PaddingValues(start = Space.screen, end = Space.screen, bottom = Space.s6)) {
            item { BranchHeader(state, onPull, onPush) }
            gitErrorShown(state.error, status.conflicted)?.let { e ->
                item {
                    ToolErrorNote(e, Modifier.padding(top = Space.s3), title = gitErrorTitle(e.kind), body = gitErrorBody(e.kind)) {
                        TextButton(onClick = onDismissError, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.d6_close), color = c.textSecondary) }
                        if (e.kind == ToolErrorKind.NETWORK || e.kind == ToolErrorKind.GIT_REJECTED) {
                            TextButton(onClick = if (e.kind == ToolErrorKind.GIT_REJECTED) onPull else onRefresh, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(if (e.kind == ToolErrorKind.GIT_REJECTED) R.string.d6_git_pull else R.string.d6_retry), color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            if (status.conflicted) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(top = Space.s3).background(c.warning.copy(alpha = if (c.isDark) 0.14f else 0.10f), Radius.shapeM).padding(Space.s4),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(Icons.Outlined.WarningAmber, null, Modifier.size(20.dp), tint = c.warning)
                        Spacer(Modifier.width(Space.s3))
                        Text(stringResource(R.string.d6_git_conflict_banner), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
                    }
                }
            }
            if (status.clean) {
                item {
                    RowGroup(Modifier.padding(top = Space.s4)) {
                        Row(Modifier.padding(Space.s4), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(20.dp), tint = c.success)
                            Spacer(Modifier.width(Space.s3))
                            Text(stringResource(R.string.d6_git_clean), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                        }
                    }
                }
            } else {
                val staged = status.staged
                val unstaged = status.unstaged
                if (staged.isNotEmpty()) {
                    item {
                        GroupHeader(stringResource(R.string.d6_git_staged, staged.size)) {
                            TextButton(onClick = onUnstageAll, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.d6_git_unstage_all), color = c.textPrimary, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                    item { FileGroup(staged, onToggleStaged, onOpenDiff) }
                }
                if (unstaged.isNotEmpty()) {
                    item {
                        GroupHeader(stringResource(R.string.d6_git_unstaged, unstaged.size)) {
                            TextButton(onClick = onStageAll, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.d6_git_stage_all), color = c.textPrimary, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                    item { FileGroup(unstaged, onToggleStaged, onOpenDiff) }
                }
                item {
                    Column(Modifier.padding(top = Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                        ToolsField(
                            message,
                            { message = it },
                            stringResource(R.string.d6_git_message),
                            placeholder = stringResource(R.string.d6_git_message_hint),
                            singleLine = false,
                            minLines = 2,
                        )
                        PrimaryButton(
                            if (staged.isEmpty()) stringResource(R.string.d6_git_commit) else pluralStringResource(R.plurals.d6_git_commit_n, staged.size, staged.size),
                            onClick = { onCommit(message.trim()); message = "" },
                            enabled = staged.isNotEmpty() && message.isNotBlank() && !status.conflicted && state.sync == null,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (staged.isEmpty()) {
                            Text(stringResource(R.string.d6_git_commit_hint), style = MaterialTheme.typography.bodySmall, color = c.textTertiary)
                        }
                    }
                }
            }
            item { SectionLabel(stringResource(R.string.d6_git_history)) }
            if (state.history.isEmpty()) {
                item { Text(stringResource(R.string.d6_git_history_empty), style = MaterialTheme.typography.bodyMedium, color = c.textTertiary, modifier = Modifier.padding(horizontal = Space.s1)) }
            } else {
                item {
                    RowGroup {
                        state.history.forEachIndexed { i, commit ->
                            if (i > 0) RowDivider(inset = false)
                            CommitRow(commit, now)
                        }
                    }
                }
            }
        }
    }
}

@Composable
// FX111: same threshold as every other screen (>= 1.3, TextCues.isLargeText), not strictly above.
private fun largeText(): Boolean = com.jarves.mh.ui.design.isLargeText()

/** Section label with a bulk action; at large text the action moves under the label (no mid-word breaks). */
@Composable
private fun GroupHeader(label: String, action: @Composable () -> Unit) {
    if (largeText()) {
        Column(Modifier.fillMaxWidth()) {
            SectionLabel(label)
            Box(Modifier.fillMaxWidth().padding(bottom = Space.s1), contentAlignment = Alignment.CenterEnd) { action() }
        }
    } else {
        SectionLabel(label) { action() }
    }
}

@Composable
private fun gitErrorBody(kind: ToolErrorKind): String? =
    if (kind == ToolErrorKind.AUTH_REQUIRED) stringResource(R.string.d6_git_err_auth) else null

@Composable
private fun gitErrorTitle(kind: ToolErrorKind): String? = when (kind) {
    ToolErrorKind.GIT_NO_REMOTE -> stringResource(R.string.d6_git_title_no_remote)
    ToolErrorKind.AUTH_REQUIRED -> stringResource(R.string.d6_git_title_auth)
    ToolErrorKind.GIT_CONFLICT -> stringResource(R.string.d6_git_title_conflict)
    ToolErrorKind.GIT_REJECTED -> stringResource(R.string.d6_git_title_rejected)
    ToolErrorKind.NETWORK -> stringResource(R.string.d6_git_title_network)
    else -> null
}

@Composable
private fun BranchHeader(state: GitPanelState, onPull: () -> Unit, onPush: () -> Unit) {
    val c = OutlawTheme.colors
    val status = state.status ?: return
    Column(Modifier.fillMaxWidth().padding(top = Space.s2), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
        val syncText = when {
            !status.hasRemote -> stringResource(R.string.d6_git_no_remote_short)
            status.upstream == null -> stringResource(R.string.d6_git_no_upstream)
            status.ahead == 0 && status.behind == 0 -> stringResource(R.string.d6_git_up_to_date)
            else -> listOfNotNull(
                status.ahead.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.d6_git_ahead, it, it) },
                status.behind.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.d6_git_behind, it, it) },
            ).joinToString(com.jarves.mh.ui.design.joinSeparator())
        }
        val branchChip: @Composable () -> Unit = {
            Row(
                Modifier.background(c.surfaceRaised, Radius.shapeS).padding(horizontal = Space.s3, vertical = Space.s2).widthIn(max = 220.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Outlined.CallSplit, null, Modifier.size(16.dp), tint = c.textPrimary)
                Spacer(Modifier.width(Space.s2))
                MonoText(status.branch ?: status.detachedAt ?: "HEAD", maxLines = 1)
            }
        }
        // FD4 R4-M7: at 150 % the ahead/behind sentence gets its own line under the branch instead of a thin column.
        if (com.jarves.mh.ui.design.isLargeText()) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                branchChip()
                Text(syncText, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                branchChip()
                Spacer(Modifier.width(Space.s3))
                Text(syncText, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.weight(1f))
            }
        }
        val sync = state.sync
        if (sync != null) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s1)) {
                Text(
                    stringResource(if (sync.op == GitSyncOp.PUSH) R.string.d6_git_pushing else R.string.d6_git_pulling) +
                        (sync.percent?.let { com.jarves.mh.ui.design.joinSeparator() + com.jarves.mh.ui.design.localizedPercent(it, com.jarves.mh.ui.design.currentLocale()) } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                )
                if (sync.percent != null) {
                    com.jarves.mh.ui.design.OutlawProgressBar(sync.percent / 100f, fill = c.accent)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surfaceRaised)
                }
            }
        } else {
            val pull: @Composable (Modifier) -> Unit = { m ->
                SecondaryButton(
                    stringResource(R.string.d6_git_pull),
                    onPull,
                    m,
                    icon = Icons.Outlined.ArrowDownward,
                    enabled = !state.loading,
                    count = status.behind.takeIf { it > 0 }, // UXA DS-E #40: count pill, label on one line
                )
            }
            val push: @Composable (Modifier) -> Unit = { m ->
                SecondaryButton(
                    stringResource(R.string.d6_git_push),
                    onPush,
                    m,
                    icon = Icons.Outlined.ArrowUpward,
                    enabled = !state.loading && !status.conflicted,
                    count = status.ahead.takeIf { it > 0 },
                )
            }
            // Large text: one button per line, so "Récupérer · 1" never breaks inside the word.
            if (largeText()) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) { pull(Modifier.fillMaxWidth()); push(Modifier.fillMaxWidth()) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s2)) { pull(Modifier.weight(1f)); push(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun FileGroup(files: List<GitFileChange>, onToggle: (GitFileChange) -> Unit, onOpen: (GitFileChange) -> Unit) {
    RowGroup {
        files.forEachIndexed { i, f ->
            if (i > 0) RowDivider(inset = false)
            GitFileRow(f, onToggle, onOpen)
        }
    }
}

@Composable
private fun statusColor(status: GitFileStatus): Color {
    val c = OutlawTheme.colors
    return when (status) {
        GitFileStatus.ADDED, GitFileStatus.UNTRACKED -> c.success
        GitFileStatus.DELETED, GitFileStatus.CONFLICTED -> c.danger
        GitFileStatus.RENAMED -> c.accentText
        GitFileStatus.MODIFIED -> c.warning
    }
}

private fun statusLetter(status: GitFileStatus): String = when (status) {
    GitFileStatus.MODIFIED -> "M"
    GitFileStatus.ADDED -> "A"
    GitFileStatus.DELETED -> "D"
    GitFileStatus.RENAMED -> "R"
    GitFileStatus.UNTRACKED -> "U"
    GitFileStatus.CONFLICTED -> "!"
}

@Composable
private fun statusLabel(status: GitFileStatus): String = stringResource(
    when (status) {
        GitFileStatus.MODIFIED -> R.string.d6_git_st_modified
        GitFileStatus.ADDED -> R.string.d6_git_st_added
        GitFileStatus.DELETED -> R.string.d6_git_st_deleted
        GitFileStatus.RENAMED -> R.string.d6_git_st_renamed
        GitFileStatus.UNTRACKED -> R.string.d6_git_st_untracked
        GitFileStatus.CONFLICTED -> R.string.d6_git_st_conflicted
    },
)

@Composable
private fun GitFileRow(file: GitFileChange, onToggle: (GitFileChange) -> Unit, onOpen: (GitFileChange) -> Unit) {
    val c = OutlawTheme.colors
    val label = statusLabel(file.status)
    Row(Modifier.fillMaxWidth().clickableRow { onOpen(file) }.padding(end = Space.s3), verticalAlignment = Alignment.CenterVertically) {
        val stageLabel = stringResource(R.string.d8_a11y_stage_file, file.path)
        Checkbox(
            checked = file.staged,
            onCheckedChange = { onToggle(file) },
            modifier = Modifier.semantics { contentDescription = stageLabel },
            colors = CheckboxDefaults.colors(checkedColor = c.primary, checkmarkColor = c.onPrimary, uncheckedColor = c.textTertiary),
        )
        Box(Modifier.size(22.dp).background(statusColor(file.status).copy(alpha = 0.16f), Radius.shapeS), contentAlignment = Alignment.Center) {
            Text(statusLetter(file.status), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = statusColor(file.status))
        }
        Spacer(Modifier.width(Space.s3))
        Column(Modifier.weight(1f).padding(vertical = Space.s2)) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text(
                    file.path.substringAfterLast('/'),
                    // FD4: a long file name may end in "…" on its one line; the row opens its diff.
                    Modifier.ellipsisIsIntended(),
                    style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize),
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val dir = file.path.substringBeforeLast('/', "")
            Text(
                com.jarves.mh.ui.design.joinParts(*listOfNotNull(label, dir.ifEmpty { null }).toTypedArray()),
                style = MaterialTheme.typography.bodySmall,
                color = c.textTertiary,
            )
        }
        if (file.additions != null || file.deletions != null) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row {
                    Text("+${file.additions ?: 0}", style = MaterialTheme.typography.labelMedium, color = c.success, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(Space.s1))
                    Text("\u2212${file.deletions ?: 0}", style = MaterialTheme.typography.labelMedium, color = c.danger, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CommitRow(commit: GitCommit, now: Long) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.s4, vertical = Space.s3), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(commit.subject, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = c.textPrimary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            MonoText(commit.shortHash, color = c.textPrimary, small = true)
            Text(
                com.jarves.mh.ui.design.joinSeparator() + com.jarves.mh.ui.design.joinParts(commit.author, relativeTime(commit.timeMillis, now)),
                style = MaterialTheme.typography.bodySmall,
                color = c.textTertiary,
            )
        }
    }
}

/** Full-screen diff of one Git path, on the chat's diff viewer (mono, LTR, both-way scroll). */
@Composable
fun GitDiffScreen(file: GitFileChange, diffText: String?, onClose: () -> Unit) {
    val lines = diffText?.let(GitDiffText::parse)
    val counts = diffText?.let(GitDiffText::counts)
    DiffViewerContent(
        messageId = "git:" + (if (file.staged) "staged:" else "work:") + file.path,
        file = TurnFileChange(
            path = file.path,
            kind = when (file.status) {
                GitFileStatus.ADDED, GitFileStatus.UNTRACKED -> FileChangeKind.ADDED
                GitFileStatus.DELETED -> FileChangeKind.DELETED
                else -> FileChangeKind.MODIFIED
            },
            additions = file.additions ?: counts?.first ?: 0,
            deletions = file.deletions ?: counts?.second ?: 0,
            beforeSha = null,
            afterSha = null,
        ),
        actions = null,
        onClose = onClose,
        preloaded = lines,
    )
}

/**
 * 0.1.1 (Stitch review, fr_light_d6_git_conflict: two stacked alerts saying the same thing): during a merge with conflicts
 * the one amber banner says it all; the « Conflit » error note is not drawn on top of it.
 */
internal fun gitErrorShown(error: ToolError?, conflicted: Boolean): ToolError? =
    error?.takeUnless { conflicted && it.kind == ToolErrorKind.GIT_CONFLICT }
