package com.jarves.mh.ui.f5

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * F5 (AUDIT A P0 #2): after « Restaurer ici », the chat keeps the dialog's promise — « Fichiers restaurés : N » with
 * « Annuler la restauration », which puts the files back from the « Before restore » snapshot. It stays until the next
 * message (a later undo would also roll back that turn's work) or until closed.
 */
@Composable
fun RestoreUndoBar(count: Int, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(c.surfaceRaised)
            .heightIn(min = 48.dp)
            .padding(start = 14.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(RESTORE_UNDO_BAR_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.chat_restored, count),
            style = MaterialTheme.typography.bodyMedium,
            color = c.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = 48.dp).testTag(RESTORE_UNDO_ACTION_TAG)) {
            Text(stringResource(R.string.f5_restore_undo), color = c.textPrimary, style = MaterialTheme.typography.labelLarge)
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(OutlawIcons.Close, stringResource(R.string.f5_restore_close), Modifier.size(18.dp), tint = c.textSecondary)
        }
    }
}

const val RESTORE_UNDO_BAR_TAG = "f5_restore_undo_bar"
const val RESTORE_UNDO_ACTION_TAG = "f5_restore_undo"
