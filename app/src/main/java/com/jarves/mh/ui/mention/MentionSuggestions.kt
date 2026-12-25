package com.jarves.mh.ui.mention

import androidx.compose.foundation.background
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ellipsisIsIntended
import com.jarves.mh.ui.obsidian.SquircleShape
import com.jarves.mh.ui.obsidian.obsidianGlass
import com.jarves.mh.ui.obsidian.obsidianGlassFill
import com.jarves.mh.ui.obsidian.obsidianPress
import com.jarves.mh.ui.obsidian.specularBorder
import com.jarves.mh.ui.theme.OutlawTheme

const val MENTION_LIST_TAG = "mention_list"

/** beta2: the « @ » suggestions above the composer — the same glass as the composer, one 52 dp row per candidate. */
@Composable
fun MentionSuggestions(candidates: List<MentionCandidate>, onPick: (MentionCandidate) -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.b2_mention_list)
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 48.dp, bottom = 6.dp)
            .obsidianGlass(SquircleShape(18.dp), obsidianGlassFill(elevated = true), specularBorder(), shadow = 10.dp, specularTop = true)
            .padding(vertical = 4.dp)
            .semantics { contentDescription = label }
            .testTag(MENTION_LIST_TAG),
    ) {
        candidates.forEach { c -> MentionRow(c, onPick) }
    }
}

@Composable
private fun MentionRow(c: MentionCandidate, onPick: (MentionCandidate) -> Unit) {
    val colors = OutlawTheme.colors
    val title = when (c) {
        is MentionCandidate.FileRef -> c.shortName
        is MentionCandidate.SessionRef -> c.entry.name
    }
    val subtitle = when (c) {
        is MentionCandidate.FileRef -> c.folder.ifEmpty { stringResource(R.string.b2_mention_root) }
        is MentionCandidate.SessionRef -> c.entry.engine + com.jarves.mh.ui.design.joinSeparator() +
            stringResource(if (c.entry.busy) R.string.b2_mention_busy else R.string.b2_mention_idle)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .obsidianPress(onClickLabel = "@$title", onClick = { onPick(c) })
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
            when (c) {
                is MentionCandidate.FileRef -> Icon(OutlawIcons.FileText, null, Modifier.size(18.dp), tint = colors.textSecondary)
                is MentionCandidate.SessionRef -> {
                    Icon(OutlawIcons.Bot, null, Modifier.size(18.dp), tint = colors.textSecondary)
                    // Status dot: emerald = working now, grey = idle (state only, never decoration).
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(8.dp)
                            .background(if (c.entry.busy) colors.success else colors.textTertiary, CircleShape),
                    )
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.ellipsisIsIntended())
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.ellipsisIsIntended())
        }
        Spacer(Modifier.width(2.dp))
    }
}
