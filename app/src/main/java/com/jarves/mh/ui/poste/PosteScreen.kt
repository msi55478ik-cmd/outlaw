package com.jarves.mh.ui.poste

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.mission.FailKind
import com.jarves.mh.mission.MissionProgress
import com.jarves.mh.mission.VerifiedState
import com.jarves.mh.ui.ChatAge
import com.jarves.mh.ui.approval.TeDemandeActions
import com.jarves.mh.ui.approval.TeDemandeCard
import com.jarves.mh.ui.approval.TeDemandeUiState
import com.jarves.mh.ui.design.OutlawBadge
import com.jarves.mh.ui.design.OutlawChip
import com.jarves.mh.ui.design.OutlawIconButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.OutlawLogo
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.design.tabular
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/** Everything Poste can ask the app to do. Plain lambdas (the screen holds no view model). */
data class PosteActions(
    val openMission: (projectId: String, missionId: String) -> Unit = { _, _ -> },
    val openProjects: () -> Unit = {},
    /** UXA A4 (UX_CHAT #10): no gear on the home screen any more (the « Réglages » tab is always there); kept for callers. */
    val openSettings: () -> Unit = {},
    val search: (String?) -> Unit = {},
    /** A suggestion chip or a typed brief: starts a new mission in the selected project. */
    val startMission: (String) -> Unit = {},
    val rename: (projectId: String, missionId: String, title: String?) -> Unit = { _, _, _ -> },
    val setPinned: (projectId: String, missionId: String, pinned: Boolean) -> Unit = { _, _, _ -> },
    val archive: (projectId: String, missionId: String) -> Unit = { _, _ -> },
    val unarchive: (projectId: String, missionId: String) -> Unit = { _, _ -> },
    val delete: (projectId: String, missionId: String) -> Unit = { _, _ -> },
    val showMore: () -> Unit = {},
)

/**
 * Lane N: Poste, the home (DESIGN_DOC §2–§3). Top bar: mark · project switcher chip · search · avatar (Réglages).
 * Sections: Te demande · En cours · En file · Récent, built from the real mission index. The composer is a slot
 * (SEAM for lane P); the Te demande cards are lane A's [TeDemandeCard] on the live broker.
 */
@Composable
fun PosteScreen(
    state: PosteUiState,
    actions: PosteActions,
    modifier: Modifier = Modifier,
    asks: List<TeDemandeUiState> = emptyList(),
    askActions: TeDemandeActions? = null,
    /** MCPX-A6: pending `request_secret` cards (VaultCardBus.pending); the value never leaves the card. */
    secretRequests: List<com.jarves.mh.outlaw.vault.SecretRequest> = emptyList(),
    secretActions: com.jarves.mh.ui.approval.VaultCardActions? = null,
    blockedCard: (@Composable () -> Unit)? = null,
    upgradeCard: (@Composable () -> Unit)? = null,
    /** F5 (AUDIT A P1 #16): the approvals migration notice (its own composable decides whether anything shows). */
    noticeCard: (@Composable () -> Unit)? = null,
    composer: @Composable () -> Unit = {},
    reduceMotion: Boolean = false,
    /** OBSIDIAN: the floating glass header (≡ · project pill · +) replaces the top bar; null = the 1.4 top bar. */
    header: (@Composable () -> Unit)? = null,
    /**
     * OBSIDIAN: the idle canvas (emblem, « Que construit-on ? », suggestions). When set, the home is the unified canvas:
     * sessions live in the drawer, so Récent and Découvrir leave this page; live sections (asks, running, queue) stay.
     */
    idle: (@Composable () -> Unit)? = null,
) {
    val c = OutlawTheme.colors
    // Poste is the NavHost start: system back while searching closes the search, never the app (RV-N MUST 5).
    BackHandler(enabled = state.search != null) { actions.search(null) }
    Column(modifier.fillMaxSize().background(c.background).statusBarsPadding()) {
        if (header != null && state.search == null) header() else PosteTopBar(state, actions)
        if (state.offline) OfflineBanner()
        Box(Modifier.weight(1f)) {
            val search = state.search
            if (search != null) {
                SearchResults(search, actions)
            } else {
                PosteSections(state, actions, asks, askActions, blockedCard, upgradeCard, reduceMotion, secretRequests, secretActions, idle, noticeCard)
            }
        }
        composer()
    }
}

@Composable
private fun PosteTopBar(state: PosteUiState, actions: PosteActions) {
    val c = OutlawTheme.colors
    val search = state.search
    if (search != null) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlawTextField(
                value = search.query,
                onValueChange = { actions.search(it) },
                modifier = Modifier.weight(1f),
                placeholder = stringResource(R.string.n_search_hint),
                singleLine = true,
            )
            OutlawIconButton(OutlawIcons.Close, stringResource(R.string.n_search_close), { actions.search(null) })
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlawLogo(size = 24.dp, contentDescription = "Outlaw")
        Spacer(Modifier.width(12.dp))
        val project = state.project
        val chipLabel = project?.name ?: stringResource(R.string.n_projects_title)
        OutlawChip(
            label = chipLabel,
            onClick = actions.openProjects,
            trailingIcon = OutlawIcons.ChevronDown,
            modifier = Modifier.widthIn(max = 220.dp),
        )
        Spacer(Modifier.weight(1f))
        OutlawIconButton(Icons.Outlined.Search, stringResource(R.string.n_search_cd), { actions.search("") })
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 1.dp).background(c.border))
}

@Composable
private fun OfflineBanner() {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 32.dp).background(c.surfaceRaised).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.WifiOff, null, Modifier.size(16.dp), tint = c.textSecondary)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.n_offline_banner), style = OutlawType.bodySmall, color = c.textSecondary)
    }
}

@Composable
private fun PosteSections(
    state: PosteUiState,
    actions: PosteActions,
    asks: List<TeDemandeUiState>,
    askActions: TeDemandeActions?,
    blockedCard: (@Composable () -> Unit)?,
    upgradeCard: (@Composable () -> Unit)?,
    reduceMotion: Boolean,
    secretRequests: List<com.jarves.mh.outlaw.vault.SecretRequest> = emptyList(),
    secretActions: com.jarves.mh.ui.approval.VaultCardActions? = null,
    idle: (@Composable () -> Unit)? = null,
    noticeCard: (@Composable () -> Unit)? = null,
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
    ) {
        if (noticeCard != null) item(key = "f5-notice") { Box(Modifier.padding(top = 12.dp)) { noticeCard() } }
        if (upgradeCard != null && state.upgradeBanner) item(key = "upgrade") { Box(Modifier.padding(top = 12.dp)) { upgradeCard() } }
        // Outlaw 0.1.1 final (Guest): no « Découvrir » row on the home — the drawer and the tabs reach the same places.
        if (state.loading) {
            item(key = "loading") { com.jarves.mh.ui.design.SkeletonRows(Modifier.padding(top = 12.dp), count = 6) }
            return@LazyColumn
        }
        // 2.2 (Guest 11:38): the first run shows the same empty chat as any other (the idle canvas), never suggestions.
        if (state.firstRun && idle == null) return@LazyColumn
        val blocked = state.blocked
        if (blocked != null) {
            item(key = "blocked-h") { Section(stringResource(R.string.n_section_blocked), null) }
            item(key = "blocked") {
                BlockedLine(blocked, actions)
                if (blockedCard != null) Box(Modifier.padding(top = 8.dp)) { blockedCard() }
            }
        }
        val vaultAsks = if (secretActions != null) secretRequests else emptyList()
        if (state.asks.isNotEmpty() || asks.isNotEmpty() || vaultAsks.isNotEmpty()) {
            item(key = "asks-h") { Section(stringResource(R.string.n_section_asks), (asks.size.takeIf { it > 0 } ?: state.asks.size) + vaultAsks.size) }
            // DR-MCPX MUST-2 (MCPX-A4-e): the vault card sits UNDER « Te demande », with the approvals it is one of.
            if (secretActions != null) items(vaultAsks, key = { "vault-" + it.id }) { r ->
                Box(Modifier.padding(vertical = 4.dp)) { com.jarves.mh.ui.approval.VaultCard(r, secretActions) }
            }
            if (asks.isNotEmpty() && askActions != null) {
                items(asks, key = { "ask-" + it.requestId }) { ask ->
                    Box(Modifier.padding(vertical = 4.dp)) { TeDemandeCard(ask, askActions, reduceMotion = reduceMotion) }
                }
            } else {
                items(state.asks, key = { "pask-" + it.askId }) { ask ->
                    MissionLine(
                        title = ask.missionTitle,
                        status = stringResource(R.string.n_parked),
                        tone = RowTone.Parked,
                        onClick = { actions.openMission(ask.projectId, ask.missionId) },
                    )
                }
            }
        }
        state.running?.let { run ->
            item(key = "run-h") { Section(stringResource(R.string.n_section_running), null) }
            item(key = "run-" + run.missionId) { RowFor(run, actions) }
        }
        if (state.queued.isNotEmpty()) {
            item(key = "queue-h") { Section(stringResource(R.string.n_section_queued), state.queued.size) }
            items(state.queued, key = { "q-" + it.missionId }) { RowFor(it, actions) }
        }
        if (idle != null) {
            // OBSIDIAN unified canvas: nothing live → the idle hero centred in the page; else under the live sections.
            val nothingLive = state.blocked == null && state.asks.isEmpty() && asks.isEmpty() && vaultAsks.isEmpty() &&
                state.running == null && state.queued.isEmpty()
            item(key = "idle") {
                Box(
                    if (nothingLive) Modifier.fillParentMaxHeight(0.94f).fillMaxWidth() else Modifier.fillMaxWidth().padding(top = 28.dp),
                    contentAlignment = Alignment.Center,
                ) { idle() }
            }
        } else if (state.recent.isNotEmpty()) {
            // UX-B S3: every chat, every project, in date sections; the section header carries the age.
            state.recentGroups.forEach { g ->
                item(key = "recent-h-" + (g.age?.name ?: "PINNED")) { Section(stringResource(recentHeader(g.age)), null) }
                items(g.rows, key = { "r-" + it.missionId }) { RowFor(it, actions, showProject = state.recentShowsProject, showAge = g.age == null) }
            }
            if (state.recentMore > 0) item(key = "more") {
                Text(
                    stringResource(R.string.n_recent_more, state.recentMore),
                    style = OutlawType.labelLarge,
                    color = OutlawTheme.colors.textSecondary,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = actions.showMore).padding(vertical = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun Section(title: String, count: Int?) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = OutlawType.labelLarge, color = c.textSecondary, modifier = Modifier.semantics { heading() })
        if (count != null && count > 0) {
            Spacer(Modifier.width(8.dp))
            OutlawBadge(count.toString())
        }
    }
}

@Composable
private fun RowFor(row: PosteRow, actions: PosteActions, showProject: Boolean = false, showAge: Boolean = true) {
    // Search spans every project: its rows say which one (RV-N SHOULD).
    val status = statusText(row)
    // DR_UXB1 SHOULD1: the project is its own grey text, never painted with the status (« Vérifié », « Interrompue »).
    val project = row.projectName?.takeIf { showProject && it.isNotBlank() }
    val trailing = when {
        row.elapsedMs != null -> MissionProgress.duration(row.elapsedMs, progressTemplates())
        row.age != null && showAge -> ageText(row.age)
        else -> null
    }
    MissionLine(
        title = row.title,
        status = status,
        tone = row.tone,
        project = project,
        trailing = trailing,
        pinned = row.pinned,
        onClick = { actions.openMission(row.projectId, row.missionId) },
        menu = if (row.tone == RowTone.Running || row.tone == RowTone.Parked) null else RowMenu(row, actions),
    )
}

/**
 * DR_UXB1 SHOULD1/2: « projet · statut » on ONE line — the project in secondary grey, the separator grey, only the status
 * in its tone colour. The status keeps up to 70 % of the width; the project's name gives way first (ellipsis), so a
 * row never wraps because of its project and every row of Récent has the same height.
 */
@Composable
private fun ProjectStatusLine(project: String, status: String, statusColor: androidx.compose.ui.graphics.Color) {
    val c = OutlawTheme.colors
    val sep = com.jarves.mh.ui.design.joinSeparator()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val statusMax = maxWidth * 0.7f
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                project,
                style = OutlawType.bodySmall,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(sep, style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 1)
            Text(
                status,
                style = OutlawType.bodySmall,
                color = statusColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = statusMax),
            )
        }
    }
}

/** Long-press actions of a Récent row: the 0.4 drawer's rename / pin / archive / delete, nothing lost. */
private data class RowMenu(val row: PosteRow, val actions: PosteActions)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MissionLine(
    title: String,
    status: String,
    tone: RowTone,
    onClick: () -> Unit,
    project: String? = null,
    trailing: String? = null,
    pinned: Boolean = false,
    menu: RowMenu? = null,
) {
    val c = OutlawTheme.colors
    val large = isLargeText()
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val statusColor = when (tone) {
        RowTone.Parked -> c.accentText
        RowTone.Queued -> c.textTertiary
        RowTone.Success -> c.success
        RowTone.Error -> c.danger
        RowTone.Running, RowTone.Neutral -> c.textSecondary
    }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .combinedClickable(onClick = onClick, onLongClick = menu?.let { { menuOpen = true } })
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { ToneMark(tone) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) {
                        Icon(Icons.Outlined.PushPin, stringResource(R.string.n_row_pinned), Modifier.size(14.dp), tint = c.textTertiary)
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        title,
                        style = OutlawType.bodyMedium,
                        color = c.textPrimary,
                        maxLines = if (large) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (project != null && !large) {
                    ProjectStatusLine(project, status, statusColor)
                } else {
                    // At 150 % the project gets its own grey line above the status (DR_UXB1 SHOULD2: no mixed wrap).
                    if (project != null) {
                        Text(project, style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        status,
                        style = OutlawType.bodySmall,
                        color = statusColor,
                        maxLines = if (large) 4 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                Text(trailing, style = OutlawType.bodySmall.tabular(), color = c.textTertiary)
            }
        }
        if (menu != null) {
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                val r = menu.row
                DropdownMenuItem(text = { Text(stringResource(R.string.n_row_rename)) }, onClick = { menuOpen = false; renaming = true })
                DropdownMenuItem(
                    text = { Text(stringResource(if (r.pinned) R.string.n_row_unpin else R.string.n_row_pin)) },
                    onClick = { menuOpen = false; menu.actions.setPinned(r.projectId, r.missionId, !r.pinned) },
                )
                if (r.archived) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.n_row_unarchive)) }, onClick = { menuOpen = false; menu.actions.unarchive(r.projectId, r.missionId) })
                } else {
                    DropdownMenuItem(text = { Text(stringResource(R.string.n_row_archive)) }, onClick = { menuOpen = false; menu.actions.archive(r.projectId, r.missionId) })
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.n_row_delete), color = c.danger) },
                    onClick = { menuOpen = false; menu.actions.delete(r.projectId, r.missionId) },
                )
            }
            if (renaming) {
                RenameDialog(
                    initial = title,
                    onDismiss = { renaming = false },
                    onSave = { renaming = false; menu.actions.rename(menu.row.projectId, menu.row.missionId, it) },
                )
            }
        }
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.n_row_rename)) },
        text = { OutlawTextField(value = text, onValueChange = { text = it }, singleLine = true) },
        confirmButton = {
            com.jarves.mh.ui.design.OutlawButton(stringResource(R.string.n_save), { onSave(text.trim().ifBlank { null }) })
        },
        dismissButton = {
            com.jarves.mh.ui.design.OutlawButton(stringResource(R.string.n_cancel), onDismiss, kind = com.jarves.mh.ui.design.ButtonKind.Quiet)
        },
    )
}

@Composable
internal fun ToneMark(tone: RowTone) {
    val c = OutlawTheme.colors
    when (tone) {
        // DRFIX MUST 10: the app's one activity indicator (DS-E E5 three grey dots) in the 18 dp slot; BusyCursor's tall
        // amber block read as a rendering glitch at the head of a mission row.
        RowTone.Running -> Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            com.jarves.mh.ui.AnimatedThinkingDots(Modifier.wrapContentSize(unbounded = true))
        }
        RowTone.Parked -> Box(Modifier.size(10.dp).background(c.needsYouDot, CircleShape))
        RowTone.Queued -> Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp), tint = c.textTertiary)
        RowTone.Success -> Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = c.success)
        RowTone.Error -> Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp), tint = c.danger)
        // UXA A4 (UX_CHAT #9): a chat that simply ended has no mark (⊖ read as « forbidden »); the space keeps titles aligned.
        RowTone.Neutral -> Spacer(Modifier.size(18.dp))
    }
}

@Composable
private fun BlockedLine(blocked: BlockedRow, actions: PosteActions) {
    MissionLine(
        title = blocked.title.ifBlank { stringResource(R.string.n_blocked_engine) },
        status = stringResource(R.string.n_blocked),
        tone = RowTone.Error,
        onClick = {
            val p = blocked.projectId
            val m = blocked.missionId
            if (p != null && m != null) actions.openMission(p, m)
        },
    )
}


@Composable
private fun SearchResults(search: PosteSearch, actions: PosteActions) {
    val c = OutlawTheme.colors
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        if (search.query.isNotBlank() && search.results.isEmpty()) {
            item(key = "none") {
                Text(
                    stringResource(R.string.n_search_empty, search.query),
                    style = OutlawType.body,
                    color = c.textSecondary,
                    modifier = Modifier.padding(top = 24.dp),
                )
            }
        }
        items(search.results, key = { "s-" + it.missionId }) { row ->
            RowFor(row, actions, showProject = true)
        }
    }
}

@Composable
private fun statusText(row: PosteRow): String =
    if (row.archived) com.jarves.mh.ui.design.joinParts(stringResource(R.string.n_row_archived), liveStatusText(row)) else liveStatusText(row)

@Composable
private fun liveStatusText(row: PosteRow): String = when (val s = row.status) {
    is RowStatus.Running -> {
        val verb = s.verb?.takeIf { it.isNotBlank() } ?: stringResource(R.string.n_status_working)
        val step = if (s.stepCount != null && s.stepCount >= s.step) stringResource(R.string.n_status_step_of, s.step, s.stepCount)
        else stringResource(R.string.n_status_step, s.step)
        // R11 minor 1: at 1.5x the step goes on its own line, after the verb (never « Lance les / tests… »).
        if (isLargeText()) "$verb\n$step" else com.jarves.mh.ui.design.joinParts(verb, step)
    }
    is RowStatus.Queued -> when {
        s.offline -> stringResource(R.string.n_queued_offline)
        s.waitingOnTitle != null -> stringResource(R.string.n_queued_waiting, s.waitingOnTitle)
        else -> stringResource(R.string.n_queued_pos, s.position)
    }
    is RowStatus.Done -> when (s.verified) {
        VerifiedState.Verified -> stringResource(R.string.n_done_verified)
        VerifiedState.NotVerified -> stringResource(R.string.n_done_not_verified)
        null -> s.preview.ifBlank { stringResource(R.string.n_done) }
    }
    RowStatus.Stopped -> stringResource(R.string.n_stopped)
    is RowStatus.Failed -> when (s.kind) {
        FailKind.Timeout -> stringResource(R.string.n_failed_timeout)
        FailKind.Interrupted -> stringResource(R.string.n_failed_interrupted)
        FailKind.Offline -> stringResource(R.string.n_failed_offline)
        FailKind.NotEligible -> stringResource(R.string.n_blocked)
        FailKind.Error -> stringResource(R.string.n_failed_error)
    }
    RowStatus.Blocked -> stringResource(R.string.n_blocked)
    RowStatus.Draft -> stringResource(R.string.n_draft)
    RowStatus.Parked -> stringResource(R.string.n_parked)
}

/** UX-B S3: the Récent section headers (the drawer's Today/Yesterday/Earlier words, plus pinned and 7 days). */
private fun recentHeader(age: ChatAge?): Int = when (age) {
    null -> R.string.n_recent_pinned
    ChatAge.TODAY -> R.string.chat_today
    ChatAge.YESTERDAY -> R.string.chat_yesterday
    ChatAge.WEEK -> R.string.n_recent_week
    ChatAge.EARLIER -> R.string.chat_earlier
}

@Composable
private fun ageText(age: ChatAge): String = stringResource(
    when (age) {
        ChatAge.TODAY -> R.string.n_age_today
        ChatAge.YESTERDAY -> R.string.n_age_yesterday
        ChatAge.WEEK -> R.string.n_age_week
        ChatAge.EARLIER -> R.string.n_age_earlier
    },
)

/** The counter's words in the current language (strings_05n), shared with the notification. */
@Composable
fun progressTemplates(): MissionProgress.Templates = MissionProgress.Templates(
    stepOf = stringResource(R.string.n_notif_step_of),
    step = stringResource(R.string.n_notif_step),
    seconds = stringResource(R.string.n_dur_s),
    minutesSeconds = stringResource(R.string.n_dur_ms),
    hoursMinutes = stringResource(R.string.n_dur_hm),
)
