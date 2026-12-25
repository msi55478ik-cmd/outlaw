package com.jarves.mh.ui.tools

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme

/** Which tools page the workspace shows over the chat. */
enum class WorkspaceToolsPage { GIT, HOOKS, MCP, LOADED }

/**
 * The workspace header's overflow menu: "Résumer et continuer" (chat, lane L) plus the 0.4 tools of
 * the project (Git, Hooks et approbations). A null callback hides its item; [canCompact] null hides
 * the compaction item, false shows it disabled.
 */
@Composable
fun WorkspaceOverflowMenu(
    canCompact: Boolean?,
    onCompact: () -> Unit,
    onOpenGit: (() -> Unit)?,
    onOpenHooks: (() -> Unit)?,
    /** DSP-A2 (LAYOUT_PLAN §3): the chat's former top-bar icons (new mission, tools) live in this ONE « … » menu. */
    onNewMission: (() -> Unit)? = null,
    newMissionEnabled: Boolean = true,
    onOpenTools: (() -> Unit)? = null,
    /** IDEAS-1b (5): « Ce que l'agent a chargé » (rules, skills, agents, hooks, plugins, project MCP). */
    onOpenLoaded: (() -> Unit)? = null,
    /**
     * OBSIDIAN: the floating header's project pill opens this same menu (no « … » button in the header): it hosts the
     * state ([expanded], [onExpandedChange]) and passes [showButton] = false.
     */
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    showButton: Boolean = true,
    /** ChatGPT iOS: the open conversation's title heads the « ⋯ » menu (the header's centre pill names the engine only). */
    title: String? = null,
    /** B4.4 gap #10: « Partager » the conversation (text, Markdown or PDF); null when there is nothing to share yet. */
    onShare: (() -> Unit)? = null,
) {
    var ownOpen by remember { mutableStateOf(false) }
    val open = expanded ?: ownOpen
    val setOpen: (Boolean) -> Unit = { v ->
        if (onExpandedChange != null) {
            onExpandedChange(v)
        } else {
            ownOpen = v
        }
    }
    val c = OutlawTheme.colors
    Box {
        if (showButton) {
            IconButton(onClick = { setOpen(true) }) {
                Icon(Icons.Outlined.MoreHoriz, stringResource(R.string.l4_menu_more), tint = c.textPrimary)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { setOpen(false) }) {
            if (!title.isNullOrBlank()) {
                Text(
                    title,
                    style = com.jarves.mh.ui.theme.OutlawType.labelMedium,
                    color = c.textSecondary,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).widthIn(max = 260.dp)
                        .semantics { heading() },
                )
            }
            if (onNewMission != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.n_new_mission)) },
                    leadingIcon = { Icon(Icons.Outlined.EditNote, null) },
                    enabled = newMissionEnabled,
                    onClick = { setOpen(false); onNewMission() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            if (onOpenTools != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.n_mission_tools)) },
                    leadingIcon = { Icon(Icons.Outlined.Apps, null) },
                    onClick = { setOpen(false); onOpenTools() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            if (onShare != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.b44_share_title)) },
                    leadingIcon = { Icon(com.jarves.mh.ui.design.OutlawIcons.Share, null) },
                    onClick = { setOpen(false); onShare() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            if (canCompact != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.l4_menu_compact)) },
                    leadingIcon = { Icon(Icons.Outlined.Compress, null) },
                    enabled = canCompact,
                    onClick = { setOpen(false); onCompact() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            if (onOpenGit != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.d6_git_title)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.CallSplit, null) },
                    onClick = { setOpen(false); onOpenGit() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            if (onOpenHooks != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.d6_hooks_title)) },
                    leadingIcon = { Icon(Icons.Outlined.VerifiedUser, null) },
                    onClick = { setOpen(false); onOpenHooks() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
            if (onOpenLoaded != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ideas_loaded_title)) },
                    leadingIcon = { Icon(Icons.Outlined.Inventory2, null) },
                    onClick = { setOpen(false); onOpenLoaded() },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

/** A workspace tools page (Revue git, Automatisations, Serveurs MCP du projet), shown in an Outlaw sheet over the Fil. */
@Composable
fun WorkspaceToolsContent(page: WorkspaceToolsPage, projectPath: String, projectName: String?, onClose: () -> Unit) {
    val backends = LocalToolsBackends.current
    val git = remember(backends, projectPath) { backends.git?.invoke(projectPath) }
    val hooks = remember(backends, projectPath) { backends.hooks?.invoke(projectPath) }
    // Lane S3: shown inside an Outlaw sheet over the Fil (was a full-screen dialog); the pages' × closes the sheet.
    when (page) {
        WorkspaceToolsPage.GIT -> git?.let { GitRoute(it, onBack = onClose, projectName = projectName) }
        WorkspaceToolsPage.HOOKS -> hooks?.let { HooksRoute(it, onBack = onClose, projectName = projectName) }
        // v22-mcp (Guest 11:24): the agent « + » menu's MCP entry opens Connecteurs, the one entry point.
        // v22-mcp R2 (critic R2 S-1): closing goes back to the chat, so the back link names the chat, not « Réglages ».
        // F2: with the project's own servers one row away (its .outlaw/mcp.json, the existing editor).
        WorkspaceToolsPage.MCP -> com.jarves.mh.ui.connect.ConnectorsRoute(onBack = onClose, mcp = backends.mcp, backLabel = stringResource(R.string.tab_chat), project = projectPath to projectName)
        WorkspaceToolsPage.LOADED -> LoadedContextRoute(projectPath, onBack = onClose)
    }
}
