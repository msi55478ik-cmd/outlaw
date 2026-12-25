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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * F5 (AUDIT A P1 #24): the chat's line for an « Autoriser » that came after the hook stopped waiting — the hook took no
 * answer as a refusal, so the action was not done. Shown in place of the card until closed.
 */
@Composable
fun LateApprovalLine(summary: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surfaceRaised)
            .heightIn(min = 48.dp)
            .padding(start = 14.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(LATE_APPROVAL_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.f5_appr_late, summary.take(60)),
            style = MaterialTheme.typography.bodyMedium,
            color = c.textPrimary,
            modifier = Modifier.weight(1f).padding(vertical = 10.dp),
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp).testTag(LATE_APPROVAL_CLOSE_TAG)) {
            Icon(OutlawIcons.Close, stringResource(R.string.f5_restore_close), Modifier.size(18.dp), tint = c.textSecondary)
        }
    }
}

const val LATE_APPROVAL_TAG = "f5_late_approval"
const val LATE_APPROVAL_CLOSE_TAG = "f5_late_approval_close"
