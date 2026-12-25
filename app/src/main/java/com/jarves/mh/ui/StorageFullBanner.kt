package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * C8: sticky banner above the composer while transcript writes fail (disk full): « Stockage plein — la discussion
 * n’est plus enregistrée ». Same shape as the offline banner; announced once by TalkBack (polite live region).
 */
@Composable
internal fun StorageFullBanner(modifier: Modifier = Modifier) {
    val colors = OutlawTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .clip(Radius.shapeM)
            .background(colors.surface)
            .padding(horizontal = Space.s4, vertical = Space.s3)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.AlertTriangle, null, Modifier.size(18.dp), tint = colors.warning)
        Spacer(Modifier.width(Space.s3))
        Text(
            stringResource(R.string.rob_storage_full_banner),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
    }
}
