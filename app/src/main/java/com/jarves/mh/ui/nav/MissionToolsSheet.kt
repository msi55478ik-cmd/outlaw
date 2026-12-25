package com.jarves.mh.ui.nav

import com.jarves.mh.ui.design.OutlawIcons
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawRow
import com.jarves.mh.ui.design.SectionLabel
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/** Lane N: every 0.4 workspace tool reachable from a mission (DESIGN_DOC §6 "nothing lost"). Lane S restyles. */
enum class MissionTool(@param:StringRes val labelRes: Int, val icon: ImageVector) {
    FILES(R.string.n_tool_files, Icons.Outlined.Folder),
    TERMINAL(R.string.n_tool_terminal, Icons.Outlined.Terminal),
    PREVIEW(R.string.n_tool_preview, OutlawIcons.Globe),
    REVIEW(R.string.n_tool_review, Icons.Outlined.AccountTree),
    MEMORY(R.string.n_tool_memory, Icons.Outlined.Psychology),
    HOOKS(R.string.n_tool_hooks, Icons.Outlined.AutoFixHigh),
    // v22-mcp: the chat menu's « Serveurs MCP » is « Connecteurs » (the one page for MCP and connectors).
    MCP(R.string.cb2_connectors_title, com.jarves.mh.ui.design.OutlawIcons.Plug),
    ANDROID(R.string.n_tool_android, Icons.Outlined.Android),
    EXPORT(R.string.n_tool_export, OutlawIcons.Upload),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MissionToolsSheet(tools: List<MissionTool>, onDismiss: () -> Unit, onPick: (MissionTool) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = OutlawTheme.colors.surfaceRaised,
    ) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = Space.screen).padding(bottom = Space.s4)) {
            SectionLabel(stringResource(R.string.n_mission_tools))
            tools.forEach { tool ->
                OutlawRow(title = stringResource(tool.labelRes), leadingIcon = tool.icon, onClick = { onPick(tool) })
            }
        }
    }
}
