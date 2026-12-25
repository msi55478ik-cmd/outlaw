package com.jarves.mh.ui.projects

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

/**
 * S2b: the project sheet with its real pickers (folder tree, zip document), shared by the first run and the Projets
 * screen. The picked folder / archive is kept with a persistable read grant so a process death loses nothing.
 */
@Composable
internal fun ProjectSheetHost(
    draft: ProjectDraft,
    usedSlugs: Set<String>,
    busy: Boolean,
    message: String?,
    onChange: (ProjectDraft) -> Unit,
    onCreate: (ProjectDraft) -> Unit,
    onDismiss: () -> Unit,
    inFirstRun: Boolean,
    installedAgents: Set<com.jarves.mh.model.AgentKind>? = null,
) {
    val context = LocalContext.current
    val current by rememberUpdatedState(draft)
    val change by rememberUpdatedState(onChange)
    fun picked(uri: Uri, source: ProjectSource) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        val label = runCatching {
            if (source == ProjectSource.FOLDER) {
                uri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')
            } else {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }
        }.getOrNull()
        change(current.copy(source = source, pickedUri = uri.toString(), pickedLabel = label ?: uri.lastPathSegment))
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { picked(it, ProjectSource.FOLDER) } }
    val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { picked(it, ProjectSource.ZIP) } }
    ProjectSheet(
        draft = draft,
        usedSlugs = usedSlugs,
        busy = busy,
        message = message,
        onChange = onChange,
        onPickFolder = { folderLauncher.launch(null) },
        onPickZip = { zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
        onCreate = onCreate,
        onLater = onDismiss,
        inFirstRun = inFirstRun,
        installedAgents = installedAgents,
    )
}
