package com.jarves.mh.ui.atelier

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.obsidian.obsidianGlass
import com.jarves.mh.ui.obsidian.SquircleShape
import com.jarves.mh.ui.obsidian.obsidianGlassFill
import com.jarves.mh.ui.obsidian.specularBorder
import com.jarves.mh.ui.obsidian.obsidianAccent
import com.jarves.mh.ui.obsidian.ObsidianAccent
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.obsidian.GlassPill
import com.jarves.mh.atelier.Atelier
import com.jarves.mh.atelier.AtelierStore
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One « Changement appliqué » card in the chat: the change, and whether the person already undid it. */
data class AtelierCardUi(val change: AtelierStore.Change, val undone: Boolean)

/**
 * The agent changes of the last [windowMs] (newest last, at most 3) as chat cards, each with « Annuler ». Empty when the
 * Atelier was never opened in this process (tests) or nothing changed — so the chat looks exactly as before.
 */
@Composable
fun rememberAtelierChatCards(windowMs: Long = 30 * 60_000L): List<AtelierCardUi> {
    val atelier = Atelier.peek() ?: return emptyList()
    val snap by atelier.store.state.collectAsState()
    return remember(snap.revision) {
        val history = atelier.store.history()
        val undoneTargets = history.filter { it.kind == "undo" }.mapNotNull { it.target }.toSet()
        val since = System.currentTimeMillis() - windowMs
        history.filter { it.author.startsWith("agent:") && it.kind != "undo" && it.atMillis >= since }
            .take(3).reversed().map { AtelierCardUi(it, it.n in undoneTargets) }
    }
}

/** « Changement appliqué · Annuler » (the chat card of one Atelier change made by an agent). */
@Composable
fun AtelierChangeCard(ui: AtelierCardUi, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    // OBSIDIAN v3 (AUDIT: no 1 px borders): a glass card with the specular hairline, an emerald check, a glass « Annuler ».
    Column(
        modifier.fillMaxWidth()
            .obsidianGlass(SquircleShape(18.dp), obsidianGlassFill(), specularBorder(), shadow = 0.dp)
            .padding(Space.s3)
            .testTag("atelier-card-${ui.change.n}"),
        verticalArrangement = Arrangement.spacedBy(Space.s2),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (ui.undone) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = if (ui.undone) c.textSecondary else obsidianAccent(ObsidianAccent.EMERALD),
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(Space.s2))
            Text(
                stringResource(if (ui.undone) R.string.atelier_card_undone else R.string.atelier_card_applied),
                style = ObsidianType.row,
                color = c.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
        }
        Text(ui.change.summary, style = ObsidianType.body, color = c.textPrimary)
        Text(
            listOf(pathLabel(ui.change.path), authorLabel(ui.change.author)).joinToString(com.jarves.mh.ui.design.joinSeparator()),
            style = ObsidianType.caption,
            color = c.textSecondary,
        )
        if (!ui.undone) {
            val undo = stringResource(R.string.atelier_undo)
            GlassPill(onClick = onUndo, height = 40.dp) {
                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null, modifier = Modifier.size(16.dp), tint = c.textPrimary)
                Text(undo, style = ObsidianType.pill, color = c.textPrimary, maxLines = 1)
            }
        }
    }
}

/** The chat card wired to the store: « Annuler » undoes that change (a new version, itself revertible). */
@Composable
fun AtelierChangeCardLive(ui: AtelierCardUi) {
    val scope = rememberCoroutineScope()
    AtelierChangeCard(ui, onUndo = {
        val atelier = Atelier.peek() ?: return@AtelierChangeCard
        scope.launch { withContext(Dispatchers.IO) { atelier.ops.write(com.jarves.mh.atelier.AtelierOps.Request("undo", null, null, ui.change.n, null), "person") } }
    })
}

@Composable
fun pathLabel(path: String): String = when {
    path == "*" -> stringResource(R.string.atelier_path_all)
    path == com.jarves.mh.atelier.AtelierInvariants.THEME -> stringResource(R.string.atelier_path_theme)
    path == com.jarves.mh.atelier.AtelierInvariants.LOOP -> stringResource(R.string.atelier_path_loop)
    path.startsWith("prompts/") -> stringResource(R.string.atelier_path_prompt, path.removePrefix("prompts/").removeSuffix(".md"))
    path.startsWith("skills/") -> stringResource(R.string.atelier_path_skill, path.removePrefix("skills/").substringBefore('/'))
    path.startsWith("rules/") -> stringResource(R.string.atelier_path_rules, path.removePrefix("rules/").removeSuffix(".md"))
    path.startsWith("scripts/") -> stringResource(R.string.atelier_path_script, path.removePrefix("scripts/").removeSuffix(".sh"))
    else -> path
}

/** A history row's one line: « Générique » (the prompt kinds by their short name, 2.2; no « v10 », Guest 10-27). */
@Composable
internal fun versionTitle(ch: AtelierStore.Change): String {
    val what = when {
        ch.kind == "factory" -> stringResource(R.string.atelier_factory)
        ch.path.startsWith("prompts/") -> promptKindLabel(ch.path.removePrefix("prompts/").removeSuffix(".md"))
        else -> pathLabel(ch.path)
    }
    return what
}

/** The short name of a prompt kind: Générique, DeepSeek, Gemini, Codex, Claude (brands are not translated). */
@Composable
internal fun promptKindLabel(name: String): String = when (name) {
    "generic" -> stringResource(R.string.atelier_kind_generic)
    "deepseek" -> "DeepSeek"
    "gemini" -> "Gemini"
    "codex" -> "Codex"
    "claude" -> "Claude"
    else -> name
}

@Composable
fun authorLabel(author: String): String = when {
    author.startsWith("agent:") -> author.removePrefix("agent:").replaceFirstChar { it.uppercase() }
    else -> stringResource(R.string.atelier_by_you)
}

/** What Réglages › Atelier shows. [timeLabel] formats a change's time (injected so goldens do not depend on the clock). */
data class AtelierHistoryUi(
    val changes: List<AtelierStore.Change>,
    val current: Int,
    val timeLabel: (Long) -> String,
    /** Every Studio file Outlaw uses now (path → text) and which of them differ from the shipped text. */
    val files: Map<String, String> = emptyMap(),
    val modified: Set<String> = emptySet(),
)

/**
 * Réglages › Atelier: every version, newest first, with « Revenir à cette version » (asks first). The current version
 * is marked. Reverting is itself a new version (undoable).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AtelierHistoryScreen(ui: AtelierHistoryUi, onBack: () -> Unit, onRevert: (Int) -> Unit, backLabel: String = stringResource(R.string.obs_bento_studio)) {
    val c = OutlawTheme.colors
    var confirm by remember { mutableStateOf<Int?>(null) }
    var detail by remember { mutableStateOf<Int?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    val opened = open?.let { p -> ui.files[p]?.let { p to it } }
    if (opened != null) {
        StudioFileScreen(opened.first, opened.second, onBack = { open = null })
        return
    }
    BackHandler(onBack = onBack)
    confirm?.let { n ->
        com.jarves.mh.ui.settings.SettingsGlassDialog(
            title = stringResource(R.string.atelier_revert_confirm_title),
            body = stringResource(R.string.atelier_revert_confirm_body),
            confirm = stringResource(R.string.atelier_revert_ok),
            destructive = false,
            onConfirm = { confirm = null; onRevert(n) },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { confirm = null },
        )
    }
    // 2.2 (Guest 11:26, « C’est mal fait »): a version's detail — its full text and « Revenir à cette version » — is a sheet
    // opened from its row, not a button repeated under every row.
    detail?.let { n ->
        ui.changes.firstOrNull { it.n == n }?.let { ch ->
            com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { detail = null }, mediumDetent = false) {
                Text(
                    versionTitle(ch),
                    style = IosType.headline,
                    color = c.textPrimary,
                    modifier = Modifier.padding(horizontal = Space.s4).semantics { heading() },
                )
                Text(
                    ui.timeLabel(ch.atMillis),
                    style = IosType.footnote,
                    color = c.textSecondary,
                    modifier = Modifier.padding(horizontal = Space.s4, vertical = Space.s1),
                )
                Text(
                    (ch.after ?: ch.summary).trimEnd(),
                    style = com.jarves.mh.ui.theme.OutlawType.code,
                    color = c.textPrimary,
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth()
                        .verticalScroll(androidx.compose.foundation.rememberScrollState())
                        .padding(Space.s4).testTag("atelier-version-text"),
                )
                if (ch.n != ui.current) {
                    SecondaryButton(
                        stringResource(R.string.atelier_revert),
                        onClick = { detail = null; confirm = ch.n },
                        modifier = Modifier.padding(horizontal = Space.s4, vertical = Space.s3).fillMaxWidth().testTag("atelier-revert-${ch.n}"),
                    )
                }
            }
        }
    }
    LargeTitleScaffold(
        title = stringResource(R.string.atelier_title),
        navigation = { com.jarves.mh.ui.engines.IosBackLink(backLabel, onBack = onBack) },
        grouped = true,
    ) {
        if (ui.files.isNotEmpty()) item(key = "files") {
            InsetGroupedSection(header = stringResource(R.string.atelier_section_files)) {
                val paths = ui.files.keys.toList()
                paths.forEachIndexed { i, p ->
                    InsetGroupedRow(
                        title = pathLabel(p),
                        value = p,
                        modifier = Modifier.testTag("studio-file-$p"),
                        trailing = {
                            Text(
                                stringResource(if (p in ui.modified) R.string.atelier_file_modified else R.string.atelier_file_original),
                                style = IosType.footnote, color = c.textSecondary, maxLines = 1,
                            )
                        },
                        chevron = true,
                        divider = i < paths.lastIndex,
                        onClick = { open = p },
                        stackTrailingAtLargeText = true,
                    )
                }
            }
        }
        item(key = "versions") {
            InsetGroupedSection(header = stringResource(R.string.atelier_section_history)) {
                if (ui.changes.none { it.kind != "factory" }) {
                    InsetGroupedRow(title = stringResource(R.string.atelier_empty), divider = ui.changes.isNotEmpty())
                }
                val revertLabel = stringResource(R.string.atelier_revert)
                val currentLabel = stringResource(R.string.atelier_current)
                ui.changes.forEachIndexed { i, ch ->
                    val isCurrent = ch.n == ui.current
                    // One line: « Générique » (no version number, ca6ddb05), the date at the end, a check on the current version (iOS Réglages).
                    // Tap = the version's sheet; long-press = « Revenir à cette version » straight away.
                    InsetGroupedRow(
                        title = versionTitle(ch),
                        modifier = Modifier.testTag("atelier-version-${ch.n}")
                            .semantics { if (isCurrent) stateDescription = currentLabel }
                            .combinedClickable(
                                onClickLabel = null,
                                onClick = { detail = ch.n },
                                onLongClickLabel = if (isCurrent) null else revertLabel,
                                onLongClick = if (isCurrent) null else ({ confirm = ch.n }),
                            ),
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(ui.timeLabel(ch.atMillis), style = IosType.body, color = c.textSecondary, maxLines = 1)
                                if (isCurrent) {
                                    Spacer(Modifier.width(Space.s2))
                                    Icon(com.jarves.mh.ui.design.OutlawIcons.Check, contentDescription = null, tint = c.accent, modifier = Modifier.size(20.dp).testTag("atelier-current-check"))
                                } else {
                                    Spacer(Modifier.width(Space.s2 + 20.dp))
                                }
                            }
                        },
                        divider = i < ui.changes.lastIndex,
                    )
                }
            }
        }
    }
}

/** Réglages › Atelier wired to the app's store. */
@Composable
fun AtelierHistoryRoute(onBack: () -> Unit, backLabel: String) {
    val atelier = Atelier.peek() ?: return
    val snap by atelier.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val changes = remember(snap.revision) { atelier.store.history() }
    val files by androidx.compose.runtime.produceState(emptyMap<String, String>() to emptySet<String>(), snap.revision) {
        value = withContext(Dispatchers.IO) { atelier.effective() to atelier.store.files().keys }
    }
    // 2.2: the date alone, short (« 24 oct. »), in the row's trailing slot.
    val fmt = remember {
        val l = java.util.Locale.getDefault()
        java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(l, "dMMM"), l)
    }
    AtelierHistoryScreen(
        AtelierHistoryUi(changes, snap.current, { fmt.format(java.util.Date(it)) }, files.first, files.second),
        onBack = onBack,
        onRevert = { n -> scope.launch { withContext(Dispatchers.IO) { atelier.ops.write(com.jarves.mh.atelier.AtelierOps.Request("revert", null, null, n, null), "person") } } },
        backLabel = backLabel,
    )
}

/** One Studio file, read-only, as Outlaw uses it now (changes go through the chat and « Demander »). */
@Composable
fun StudioFileScreen(path: String, text: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val c = OutlawTheme.colors
    LargeTitleScaffold(
        title = pathLabel(path),
        navigation = { com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.atelier_title), onBack = onBack) },
        grouped = true,
    ) {
        item(key = "text") {
            InsetGroupedSection(header = path) {
                Text(
                    text.trimEnd(),
                    style = com.jarves.mh.ui.theme.OutlawType.code,
                    color = c.textPrimary,
                    modifier = Modifier.fillMaxWidth().padding(Space.s4).testTag("studio-file-text"),
                )
            }
        }
    }
}

/** Part 3.3: the long-task logs to show in the chat now (empty outside the app or when nothing runs). */
@Composable
fun rememberStudioLogs(): List<com.jarves.mh.atelier.StudioLogs.LiveLog> {
    val atelier = Atelier.peek() ?: return emptyList()
    val logs by atelier.liveLogs.collectAsState()
    return logs
}

/** A long task's log, live: its last lines (monospace), then « Terminé · code N » once it ended. */
@Composable
fun StudioLogCard(log: com.jarves.mh.atelier.StudioLogs.LiveLog, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    // OBSIDIAN v3: a quiet code block (no 1 px border), the same squircle as the chat's code.
    Surface(shape = SquircleShape(14.dp), color = c.codeBackground, modifier = modifier.fillMaxWidth().testTag("studio-log-${log.name}")) {
        Column(Modifier.padding(Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
            Text(
                if (log.exitCode != null) stringResource(R.string.atelier_log_done, log.name, log.exitCode) else stringResource(R.string.atelier_log_live, log.name),
                style = ObsidianType.row,
                color = if (log.exitCode != null && log.exitCode != 0) c.danger else c.textPrimary,
            )
            if (log.tail.isNotEmpty()) {
                Text(
                    log.tail.joinToString("\n"),
                    style = com.jarves.mh.ui.theme.OutlawType.code,
                    color = c.textSecondary,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** beta3 chantier 5: the pending Outlaw Studio proposal, while self-improvement is off (null = no card). */
@Composable
fun rememberStudioPending(): com.jarves.mh.atelier.StudioPendingStore.Pending? {
    val store = com.jarves.mh.atelier.StudioPending.store
    val pending by store.state.collectAsState()
    val hidden by store.hidden.collectAsState()
    return pending?.takeUnless { hidden }
}

/**
 * beta3 chantier 5: « Activer l'auto-amélioration & tester sur le banc » — the agent's harness files are kept, waiting;
 * one tap turns self-improvement on and runs the existing bench (the person still validates what the bench keeps).
 * Outlined flask icon, amber like the rest of Outlaw Studio; no emoji.
 */
@Composable
fun StudioPendingCard(
    pending: com.jarves.mh.atelier.StudioPendingStore.Pending,
    onActivate: (suspend () -> String)?,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var running by androidx.compose.runtime.remember(pending.atMillis) { androidx.compose.runtime.mutableStateOf(false) }
    var result by androidx.compose.runtime.remember(pending.atMillis) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    androidx.compose.foundation.layout.Column(
        modifier
            .fillMaxWidth()
            .obsidianGlass(SquircleShape(18.dp), obsidianGlassFill(), specularBorder(), shadow = 0.dp)
            .testTag(STUDIO_PENDING_CARD_TAG)
            .padding(Space.s3),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.s2),
    ) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Flask, null, Modifier.size(18.dp), tint = c.warning)
            androidx.compose.foundation.layout.Spacer(Modifier.width(Space.s2))
            Text(stringResource(R.string.b3_studio_pending_title), style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
        }
        Text(
            result ?: stringResource(R.string.b3_studio_pending_body, pending.count),
            style = MaterialTheme.typography.bodyMedium,
            color = c.textSecondary,
        )
        com.jarves.mh.ui.design.RecoveryActions(
            main = if (onActivate == null || result != null) null else {
                {
                    com.jarves.mh.ui.design.PrimaryButton(
                        stringResource(R.string.b3_studio_activate),
                        onClick = {
                            if (!running) {
                                running = true
                                scope.launch { result = runCatching { onActivate() }.getOrElse { it.message ?: "" }; running = false }
                            }
                        },
                        icon = com.jarves.mh.ui.design.OutlawIcons.Flask,
                        enabled = !running,
                    )
                }
            },
            quiet = {
                androidx.compose.material3.TextButton(onClick = onLater, enabled = !running) {
                    Text(stringResource(R.string.b3_studio_later), color = c.textSecondary)
                }
            },
        )
    }
}

const val STUDIO_PENDING_CARD_TAG = "studio_pending_card"
