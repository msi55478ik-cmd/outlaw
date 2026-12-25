package com.jarves.mh.ui.engines

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredHeightIn
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.SetupDownloads
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.byteSizeLabel
import com.jarves.mh.ui.localizeAgentInstallMessage
import com.jarves.mh.ui.theme.OutlawTheme

/** « Vérifier les mises à jour » above the list (every installed engine, OpenCode included). */
@Composable
internal fun EnginesHeader(checking: Boolean, onCheckUpdates: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
        if (checking) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.6.dp)
            Spacer(Modifier.width(Space.s2))
            Text(stringResource(R.string.engines_checking_updates), style = MaterialTheme.typography.labelLarge, color = OutlawTheme.colors.textSecondary)
        } else {
            TextButton(onClick = onCheckUpdates, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.engines_check_updates), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

internal const val ENGINE_DOWNLOAD_TAG = "engine-download-line"

/** UXV1 (D-UXV1-3): « 28 Mo · ~1 min en 4G » for an engine that downloads something, else null. */
@Composable
internal fun engineDownloadLine(id: EngineId): String? = EngineDownloads.bytes(id)?.let { b ->
    stringResource(R.string.uxv1_engine_download, EngineDownloads.megabytes(b), EngineDownloads.minutesOn4g(b))
}

/** The status line under the engine's name: install · pin · sign-in · update, in plain words. */
@Composable
internal fun engineStatusLine(row: EngineRowState): String {
    val parts = mutableListOf<String>()
    parts += when {
        row.installing -> stringResource(R.string.engine_state_installing)
        row.builtIn -> stringResource(R.string.engine_state_builtin)
        row.installed -> stringResource(R.string.engine_state_installed)
        else -> stringResource(R.string.engine_state_not_installed)
    }
    // UXV1 (D-UXV1-3): the download's cost before the tap — « 28 Mo · ~1 min en 4G ».
    if (!row.installed && !row.installing) engineDownloadLine(row.id)?.let { parts += it }
    // 2.2 (Guest 11:28): no version in the list; the engine's own page keeps its « Version » section.
    when (row.connection) {
        EngineConnection.CONNECTED -> parts += stringResource(R.string.engine_state_connected)
        EngineConnection.TO_CONNECT -> parts += stringResource(R.string.engine_state_to_connect)
        EngineConnection.ACCOUNT_BLOCKED -> parts += stringResource(R.string.engine_state_account_blocked)
        EngineConnection.KEY_REFUSED -> parts += stringResource(R.string.engine_state_key_refused)
        EngineConnection.NOT_APPLICABLE -> Unit
        EngineConnection.KEY_SAVED -> parts += stringResource(R.string.mcp1_key_set)
    }
    // HF126: DeepSeek Harness never asks, so it only runs in « Auto » projects — the list says so.
    if (row.id == EngineId.DEEPSEEK) parts += stringResource(R.string.engine_state_auto_only)
    if (row.updateTo != null) parts += stringResource(R.string.f3_update_available) // no number (Guest 10-27)
    return parts.joinToString(com.jarves.mh.ui.design.joinSeparator())
}

@Composable
private fun engineDotColor(row: EngineRowState): Color {
    val c = OutlawTheme.colors
    return when {
        row.installing || row.updating -> MaterialTheme.colorScheme.primary
        row.connection == EngineConnection.ACCOUNT_BLOCKED || row.connection == EngineConnection.KEY_REFUSED -> c.warning
        row.installed && (row.connection == EngineConnection.CONNECTED || row.connection == EngineConnection.NOT_APPLICABLE) -> c.success
        else -> c.textSecondary.copy(alpha = 0.5f)
    }
}

/** One engine of the Moteurs list; a tap opens or closes its detail. */
@Composable
internal fun EngineRow(row: EngineRowState, expanded: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val stateText = stringResource(if (expanded) R.string.d7_state_expanded else R.string.d7_state_collapsed)
    Surface(
        shape = Radius.shapeM,
        color = if (expanded) c.surfaceRaised else c.surface,
        border = BorderStroke(1.dp, if (row.active) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else c.border),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics(mergeDescendants = true) { stateDescription = stateText }
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = Space.s4, vertical = Space.s3), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(engineDotColor(row), CircleShape))
            Spacer(Modifier.width(Space.s3))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(com.jarves.mh.ui.design.keepTogether(row.id.brand), style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                    if (row.active) {
                        Spacer(Modifier.width(Space.s2))
                        Text(stringResource(R.string.engine_badge_active), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(engineStatusLine(row), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = c.textSecondary)
        }
    }
}


/** A running install or update: its words and progress (null = indeterminate). */
@Composable
internal fun EngineProgress(text: String, progress: Float?) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = OutlawTheme.colors.textPrimary)
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else com.jarves.mh.ui.design.OutlawProgressBar(progress, fill = OutlawTheme.colors.accent) // DRFIX6 N2: no stop dot
    }
}

/**
 * The open engine: what it is, install / update / « Utiliser », the pinned-version note, then [content]
 * (that engine's own sign-in: Outlaw keys, Google + Gemini key, provider keys, Cursor/Copilot login, OpenCode).
 */
/** 0.2.1: the « Revenir à la version précédente » row of an engine page. */
internal const val ENGINE_ROLLBACK_TAG = "engine_rollback"

/** 0.2.1: « Tout mettre à jour » above the engines list. */
internal const val ENGINES_UPDATE_ALL_TAG = "engines_update_all"

@Composable
internal fun EngineDetail(
    row: EngineRowState,
    state: AppUiState,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onUse: () -> Unit,
    onCheck: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val c = OutlawTheme.colors
    val openCode = row.id == EngineId.OPENCODE
    // DSP-B2 (LAYOUT_PLAN §4): the engine page is grouped like iOS Settings — identity row, the update as a row (no
    // number), then actions and the engine's own account/key sections.
    val updateTo = row.updateTo?.takeIf { row.installed && !row.updating }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.s2),
        verticalArrangement = Arrangement.spacedBy(Space.s1),
    ) {
        com.jarves.mh.ui.design.ios.InsetGroupedSection {
            com.jarves.mh.ui.design.ios.InsetGroupedRow(
                title = com.jarves.mh.ui.design.keepTogether(row.id.brand), // DRFIX6 MUST 8
                value = engineShortStatus(row).ifBlank { null },
                leading = { EngineGlyph(row) },
                divider = false,
            )
        }
        // 0.2.2 n°3 (Guest's screenshot): the version row — « Version 1.4.12 · À jour », or « 1.4.12 → 1.5.0 » with an emerald
        // « Mettre à jour », « Vérifier » when the last check is old. « Revenir à la version précédente » is under ⋯ (top bar).
        EngineVersionSection(
            row = row,
            checkedAt = state.agentUpdatesCheckedAt,
            checking = state.agentUpdatesChecking,
            onUpdate = if (updateTo != null && state.agentUpdating == null && state.agentInstalling == null && !state.openCodeInstalling) onUpdate else null,
            onCheck = onCheck,
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = com.jarves.mh.ui.design.ios.IosMetrics.layoutMargin, vertical = Space.s2),
            verticalArrangement = Arrangement.spacedBy(Space.s3),
        ) {
        when {
            row.installing -> EngineProgress(
                text = (if (openCode) state.openCodeInstallMessage else state.agentMessage)?.let { localizeAgentInstallMessage(it) }
                    ?: stringResource(R.string.agent_installing_binary),
                progress = if (openCode) state.openCodeInstallProgress else state.agentProgress,
            )
            row.updating -> EngineProgress(
                text = state.agentUpdateMessage?.let { localizeAgentInstallMessage(it) } ?: stringResource(R.string.engine_updating),
                progress = if (state.agentUpdateIndeterminate) null else state.agentUpdateProgress,
            )
            !row.installed -> {
                // UXV1 (D-UXV1-3): the time on 4G next to the button (OpenCode included).
                engineDownloadLine(row.id)?.let { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.testTag(ENGINE_DOWNLOAD_TAG))
                }
                PrimaryButton(
                    text = stringResource(R.string.engine_action_install, row.id.brand),
                    onClick = onInstall,
                    enabled = state.agentInstalling == null && !state.openCodeInstalling,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (row.installed && row.id.agent != null && !row.active) {
            PrimaryButton(
                text = stringResource(R.string.engine_action_use, row.id.brand),
                onClick = onUse,
                enabled = !state.agentBusy && state.agentInstalling == null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (row.id == EngineId.ANTIGRAVITY || row.id == EngineId.CLAUDE_CODE || row.id == EngineId.DEEPSEEK) {
            }
        }
            content()
        }
    }
}


// ── DSP-B (LAYOUT_PLAN §4): Moteurs as an inset-grouped list; each engine is a pushed page. ──

/**
 * iOS back link (« ‹ Moteurs ») for a pushed page's nav bar — DRFIX8 (DR-DRFIX6 M2): the app's ONE back control, the chat
 * header's model: chevron + the parent's name in the text colour, the page title centred by [com.jarves.mh.ui.design.OutlawTopBar].
 * [description] is merged over the label for TalkBack when the visible word alone is not enough (« Retour au Poste »).
 * DRFIX10 (RV-DRFIX8 SHOULD 1/2): the click is announced as « Retour » (onClickLabel d6_back), and a [description] never
 * replaces the visible word — the spoken name always STARTS with the label (« Projets, Retour au Poste ») so Voice Access
 * users can say what they see (WCAG 2.5.3).
 */
@Composable
internal fun IosBackLink(label: String, description: String? = null, onBack: () -> Unit) {
    val c = OutlawTheme.colors
    val backAction = stringResource(R.string.d6_back)
    val spoken = description?.let { if (it.startsWith(label)) it else stringResource(R.string.back_link_name_format, label, it) }
    Row(
        // DSP-B4: 48 dp touch target inside the 44 dp nav row (overflows it symmetrically); ONE label (the Text) — no
        // contentDescription repeating it, which TalkBack read twice (« Réglages Réglages »); [description] only when it adds words.
        Modifier
            .requiredHeightIn(min = 48.dp)
            .testTag(BACK_LINK_TAG)
            .clickable(role = Role.Button, onClickLabel = backAction, onClick = onBack)
            .then(if (spoken != null) Modifier.semantics(mergeDescendants = true) { contentDescription = spoken } else Modifier)
            .padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(com.jarves.mh.ui.design.ios.IosIcons.ChevronLeft, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(22.dp))
        Text(label, style = com.jarves.mh.ui.design.ios.IosType.body, color = c.textPrimary, maxLines = 1)
    }
}

/**
 * Design loop r9 (judges r8 + r8b: four header shapes — a round ‹, « ‹ Outlaw », « ‹ Retour », a grouped capsule): the
 * top-level pages (Agents, Réglages) take the chats' 40 dp round ‹ in its 48 dp target (Muse / Dot, the client's choice);
 * [label] is what TalkBack reads. Same tag as the back link.
 */
@Composable
internal fun RoundBackButton(label: String, onBack: () -> Unit) =
    com.jarves.mh.ui.HeaderCircleButton(com.jarves.mh.ui.design.OutlawIcons.ChevronLeft, label, onBack, Modifier.testTag(BACK_LINK_TAG))

/** Test tag of the shared back link (DRFIX8). */
internal const val BACK_LINK_TAG = "ios_back_link"

/** Nav-bar « … » menu of the Moteurs page: « Vérifier les mises à jour » lives here, not as a floating text button. */
@Composable
internal fun EnginesMoreMenu(checking: Boolean, onCheckUpdates: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (checking) {
            Box(Modifier.requiredSize(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
        } else {
            IconButton(onClick = { open = true }, modifier = Modifier.requiredSize(48.dp).testTag("engines_more")) {
                Icon(Icons.Outlined.MoreHoriz, contentDescription = stringResource(R.string.dspb_more), tint = MaterialTheme.colorScheme.primary)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.engines_check_updates)) },
                onClick = { open = false; onCheckUpdates() },
                modifier = Modifier.testTag("engines_check_updates"),
            )
        }
    }
}

/** Status capsule of the active engine: coloured dot + neutral text (the colour never carries the meaning alone). */
@Composable
internal fun StatusPill(dot: Color, text: String) = StatusLabel(text, dot)

/**
 * DRFIX MUST 7: the ONE trailing status accessory of the Moteurs list (current engine, « Mise à jour », « En cours »,
 * MausBot badge): Footnote 13 in secondary text, an optional 6 dp coloured dot, no capsule, never a black fill.
 */
@Composable
internal fun StatusLabel(text: String, dot: Color? = null) {
    val c = OutlawTheme.colors
    Row(Modifier.testTag(STATUS_LABEL_TAG), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(STATUS_DOT).background(dot, CircleShape))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, style = com.jarves.mh.ui.design.ios.IosType.footnote, color = c.textSecondary, maxLines = 1)
    }
}

internal const val STATUS_LABEL_TAG = "engine_status_label"
internal val STATUS_DOT = 6.dp

/** DRFIX MUST 7: what the trailing edge of an engine row says (one accessory at most). */
internal enum class EngineTrailing { NONE, UPDATE, ACTIVE }

internal fun engineTrailing(row: EngineRowState): EngineTrailing = when {
    row.updateTo != null && row.installed -> EngineTrailing.UPDATE
    row.active -> EngineTrailing.ACTIVE
    else -> EngineTrailing.NONE
}

/**
 * DSP-B4: black or white ink, whichever contrasts more with [fill] composited over the cell surface (white on the
 * success green / translucent grey tiles was 2.2:1, on dark-mode primary 1.18:1).
 */
@Composable
internal fun inkOn(fill: Color): Color {
    val bg = fill.compositeOver(MaterialTheme.colorScheme.surface).luminance()
    val vsWhite = 1.05f / (bg + 0.05f)
    val vsBlack = (bg + 0.05f) / 0.05f
    return if (vsWhite >= vsBlack) Color.White else Color.Black
}

/**
 * The engine's 29 dp tile: its official logo (LOGOS-1). DRFIX MUST 7: no status dot on the corner any more — the
 * subtitle under the name already says the state, and the dot repeated it.
 */
@Composable
internal fun EngineGlyph(row: EngineRowState) {
    Box(Modifier.size(29.dp)) {
        BrandTile(row.id.logo(), 29.dp, letterFill = engineDotColor(row))
    }
}

/** ONE status per engine row: installing / updating / not installed / its sign-in. Versions live on the engine page. */
@Composable
internal fun engineShortStatus(row: EngineRowState): String = when {
    row.installing -> stringResource(R.string.engine_state_installing)
    row.updating -> stringResource(R.string.engine_updating)
    !row.builtIn && !row.installed -> stringResource(R.string.engine_state_not_installed)
    row.connection == EngineConnection.CONNECTED -> stringResource(R.string.engine_state_connected)
    row.connection == EngineConnection.TO_CONNECT -> stringResource(R.string.engine_state_to_connect)
    row.connection == EngineConnection.ACCOUNT_BLOCKED -> stringResource(R.string.engine_state_account_blocked)
    row.connection == EngineConnection.KEY_REFUSED -> stringResource(R.string.engine_state_key_refused)
    row.connection == EngineConnection.KEY_SAVED -> stringResource(R.string.mcp1_key_set)
    row.builtIn -> stringResource(R.string.engine_state_builtin)
    else -> stringResource(R.string.engine_state_installed)
}

/**
 * 0.2.1 (Guest 2 Nov, « un système pour mettre à jour les moteurs » — promised « chaque moteur affiche sa version »): the
 * ONE exception to « no version on screen » (Guest 10-27). An installed engine's own number, plain (« 1.4.12 »), only in the
 * « Tous les moteurs » list ([EngineListRow]); never Outlaw's version, never the update's number. Null while it installs or
 * updates, for the built-in engine, or when the recorded version holds no number. Isolated left-to-right for Arabic.
 */
internal fun engineInstalledVersion(row: EngineRowState): String? {
    if (row.builtIn || !row.installed || row.installing || row.updating) return null
    val number = row.version?.let { Regex("""\d+(\.\d+)+""").find(it)?.value } ?: return null
    return com.jarves.mh.ui.design.ltrIsolate(number)
}

/** One row of « Tous les moteurs »: tile, name, one status line (and its version), trailing « Actif » or « Mise à jour », chevron. */
@Composable
internal fun EngineListRow(row: EngineRowState, divider: Boolean, onClick: () -> Unit) {
    com.jarves.mh.ui.design.ios.InsetGroupedRow(
        // DRFIX6 (DR-UXA MUST 8): the engine name never splits (« Claude / Code » at 150 %); its status goes under it.
        title = com.jarves.mh.ui.design.keepTogether(row.id.brand),
        stackTrailingAtLargeText = true,
        value = listOfNotNull(engineShortStatus(row).ifBlank { null }, engineInstalledVersion(row))
            .joinToString(com.jarves.mh.ui.design.joinSeparator()).ifBlank { null },
        leading = { EngineGlyph(row) },
        trailing = {
            // DRFIX MUST 7: one StatusLabel style (was a black filled « Mise à jour » pill and a 17 sp « En cours »).
            when (engineTrailing(row)) {
                EngineTrailing.UPDATE -> StatusLabel(stringResource(R.string.dspb_update_badge), dot = OutlawTheme.colors.accent)
                // OBSIDIAN v3 « moteurs »: the active engine wears the emerald glow badge.
                EngineTrailing.ACTIVE -> com.jarves.mh.ui.obsidian.EmeraldBadge(stringResource(R.string.engine_badge_active))
                EngineTrailing.NONE -> Unit
            }
        },
        chevron = true,
        divider = divider,
        onClick = onClick,
        modifier = Modifier.testTag("engine_" + row.id.name),
    )
}
