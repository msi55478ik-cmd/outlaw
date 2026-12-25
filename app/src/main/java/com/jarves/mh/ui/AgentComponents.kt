package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.sp
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.theme.PocketOrange
import com.jarves.mh.ui.design.byteSizeLabel

@Composable
internal fun PremiumSummaryRow(
    icon: ImageVector,
    title: String,
    /** 2.2 copy cut: a short state (≤ 4 words), or null for none. */
    value: String? = null,
    positive: Boolean = false,
    error: Boolean = false,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    // 0.4 D5: the kit's list-row language (20 dp line icon, no orange tile), 56 dp minimum.
    val c = com.jarves.mh.ui.theme.OutlawTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = c.textPrimary)
            if (value != null) Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    error -> c.danger
                    positive -> c.success
                    else -> c.textSecondary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
            contentDescription = if (expanded) stringResource(R.string.st_collapse) else stringResource(R.string.st_expand),
            tint = c.textTertiary,
        )
    }
}

/**
 * Compact Runtime Updates Card.
 */
@Composable
internal fun AgentUpdateBlock(
    state: AppUiState,
    onCheck: () -> Unit,
    onUpdate: (AgentKind) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.agent_runtime_updates), fontWeight = FontWeight.SemiBold, fontSize = TypeScale.caption, lineHeight = 16.sp)
                state.agentUpdateMessage?.let {
                    Text(
                        it,
                        fontSize = TypeScale.caption,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val canCheck = !state.agentUpdatesChecking && state.agentUpdating == null && state.agentInstalling == null
            Row(
                modifier = Modifier
                    .clickable(enabled = canCheck, onClick = onCheck)
                    .heightIn(min = 48.dp) // D8 a11y: 48 dp target
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.agentUpdatesChecking) {
                    CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.6.dp)
                } else {
                    Icon(OutlawIcons.RefreshCw, contentDescription = null, tint = PocketOrange, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.agent_check_updates), color = PocketOrange, fontSize = TypeScale.caption, fontWeight = FontWeight.SemiBold)
            }
        }

        state.agentUpdates.forEach { (agent, update) ->
                val updating = state.agentUpdating == agent
                val downloaded = state.agentUpdateDownloadedBytes
                val total = state.agentUpdateTotalBytes
                val fraction = if (updating && downloaded != null && total != null && total > 0L) {
                    (downloaded.toFloat() / total).coerceIn(0f, 1f)
                } else state.agentUpdateProgress.coerceIn(0f, 1f)

                Surface(
                    shape = Radius.shapeM,
                    color = PocketOrange.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, PocketOrange.copy(alpha = 0.28f)),
                ) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(agent.localizedTitle(), fontWeight = FontWeight.Bold, fontSize = TypeScale.labelMedium)
                            }
                            Text(stringResource(R.string.st_update_badge), color = PocketOrange, fontSize = TypeScale.caption, fontWeight = FontWeight.ExtraBold)
                        }
                        if (updating) {
                            state.agentUpdateMessage?.let { Text(it, fontSize = TypeScale.caption, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (state.agentUpdateIndeterminate) {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            } else {
                                com.jarves.mh.ui.design.OutlawProgressBar(fraction, fill = com.jarves.mh.ui.theme.OutlawTheme.colors.accent) // DRFIX6 N2
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (downloaded != null || total != null) {
                                        buildString {
                                            append(byteSizeLabel(downloaded ?: 0L))
                                            total?.let { append(" / ${byteSizeLabel(it)}") }
                                        }
                                    } else {
                                        stringResource(R.string.st_processing_files)
                                    },
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    buildString {
                                        append(com.jarves.mh.ui.design.localizedPercent((fraction * 100).toInt(), com.jarves.mh.ui.design.currentLocale()))
                                        state.agentUpdateBytesPerSecond?.takeIf { it > 0L }?.let {
                                            append(com.jarves.mh.ui.design.joinSeparator()).append("${byteSizeLabel(it)}/s")
                                        }
                                    },
                                    fontSize = TypeScale.caption,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Button(
                                onClick = { onUpdate(agent) },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = state.agentUpdating == null && state.agentInstalling == null,
                                shape = Radius.shapeS,
                            ) {
                                Text(stringResource(R.string.st_update_agent, agent.localizedTitle()), fontSize = TypeScale.caption)
                            }
                        }
                    }
                }
        }
    }
}


@Composable
internal fun AgentSelectionDot(selected: Boolean) {
    Box(
        Modifier.size(22.dp).border(if (selected) 2.dp else 1.5.dp, if (selected) PocketOrange else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(10.dp).background(PocketOrange, CircleShape))
    }
}
