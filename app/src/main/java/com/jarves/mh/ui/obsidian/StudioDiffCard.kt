package com.jarves.mh.ui.obsidian

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/** What the Studio probe measured for a proposal (« ✓ Probe validée · Token delta : −12 tok »); null tokens = not measured. */
data class StudioProbe(val passed: Boolean, val tokenDelta: Int?)

/**
 * The Outlaw Studio proposal as a card in the Fil (Guest 2026-10-24 17:04Z): the same box-free look as the media
 * cards — glass fill, one 0.5 dp hairline — an amber Studio glyph and the proposal, its +/− counts (emerald / coral), the
 * first diff lines on the code block, the probe's status line right on the card, then « Rollback » (quiet) and
 * « Appliquer » (the one filled button). UI only: the callers own what Apply / Rollback do.
 */
@Composable
fun StudioDiffCard(
    title: String,
    path: String,
    lines: List<DiffLine>,
    probe: StudioProbe?,
    onApply: () -> Unit,
    onRollback: () -> Unit,
    modifier: Modifier = Modifier,
    maxLines: Int = 10,
) {
    val c = OutlawTheme.colors
    val adds = lines.count { it.type == DiffLineType.ADDITION }
    val dels = lines.count { it.type == DiffLineType.DELETION }
    // The media cards' frame: glass fill + 0.5 dp hairline (top specular in the dark), no shadow, no heavy border.
    androidx.compose.foundation.layout.Box(
        modifier.fillMaxWidth().obsidianGlass(RoundedCornerShape(18.dp), obsidianGlassFill(), specularBorder(), shadow = 0.dp).testTag(STUDIO_DIFF_CARD_TAG),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(OutlawIcons.Wand, null, Modifier.size(18.dp), tint = c.pendingBorder)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, color = c.textPrimary, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = c.success)) { append("+$adds") }
                            append(" ")
                            withStyle(SpanStyle(color = c.danger)) { append("\u2212$dels") }
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Text(path, style = CodeTextStyle, color = c.textSecondary)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                // The proposal's lines wrap (zero cut text): a Studio diff is prompt prose more than code.
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.codeBackground).padding(vertical = 6.dp)) {
                    run {
                        lines.take(maxLines).forEach { l ->
                            val (mark, color, bg) = when (l.type) {
                                DiffLineType.ADDITION -> Triple("+", c.diffAddText, c.success.copy(alpha = 0.14f))
                                DiffLineType.DELETION -> Triple("\u2212", c.diffDelText, c.danger.copy(alpha = 0.14f))
                                else -> Triple(" ", c.textSecondary, Color.Transparent)
                            }
                            Text(
                                "$mark ${l.text}",
                                style = CodeTextStyle,
                                color = color,
                                modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 10.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            }
            if (probe != null) {
                val status = if (probe.passed) "\u2713 " + stringResource(R.string.obs_studio_probe_ok) else "\u2715 " + stringResource(R.string.obs_studio_probe_failed)
                val delta = probe.tokenDelta?.let { d ->
                    stringResource(R.string.obs_studio_token_delta, if (d < 0) "\u2212${-d}" else "+$d")
                }
                Text(
                    listOfNotNull(status, delta).joinToString(com.jarves.mh.ui.design.joinSeparator()),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (probe.passed) c.success else c.danger,
                    modifier = Modifier.testTag(STUDIO_PROBE_TAG),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onRollback, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(50)) {
                    Text(stringResource(R.string.obs_studio_rollback), color = c.textPrimary, style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick = onApply,
                    enabled = probe?.passed != false,
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = c.primary, contentColor = c.onPrimary),
                ) { Text(stringResource(R.string.obs_studio_apply), style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

const val STUDIO_DIFF_CARD_TAG = "studio-diff-card"
const val STUDIO_PROBE_TAG = "studio-probe"
