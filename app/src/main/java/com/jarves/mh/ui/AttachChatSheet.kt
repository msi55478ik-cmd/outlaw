package com.jarves.mh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.sheets.OutlawSheetHeader
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * UX-B S4 (chat-first): « Associer à un projet » — one tap attaches the conversation to a project, or to nothing
 * (a free chat, always « Demander »). Free chats’ hidden containers are never offered as projects. The current
 * place carries a check with its own content description. Opened from the chat header pill (S5).
 */
@Composable
internal fun ColumnScope.AttachChatSheetContent(
    projects: List<Project>,
    currentProjectId: String?,
    onPick: (String?) -> Unit,
    onClose: () -> Unit,
) {
    val current = projects.firstOrNull { it.id == currentProjectId }
    val currentIsFree = current == null || current.kind == ProjectKind.QUICK_PROJECT
    OutlawSheetHeader(title = stringResource(R.string.uxb_attach_title), icon = OutlawIcons.Folder, onClose = onClose)
    AttachRow(stringResource(R.string.uxb_attach_none), stringResource(R.string.uxb_attach_none_hint), selected = currentIsFree) { onPick(null) }
    projectsTabList(projects).forEach { p ->
        AttachRow(p.name, null, selected = p.id == currentProjectId) { onPick(p.id) }
    }
}

@Composable
private fun AttachRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.textPrimary, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium)
        }
        if (selected) {
            Spacer(Modifier.width(12.dp))
            Icon(OutlawIcons.Check, contentDescription = stringResource(R.string.uxb_attach_selected), tint = c.textSecondary, modifier = Modifier.size(20.dp))
        }
    }
}
