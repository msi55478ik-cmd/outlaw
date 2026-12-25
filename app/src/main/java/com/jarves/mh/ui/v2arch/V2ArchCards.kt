package com.jarves.mh.ui.v2arch

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.ui.obsidian.StudioDiffCard
import com.jarves.mh.ui.obsidian.StudioProbe
import com.jarves.mh.v2arch.harness2.Harness2Loop
import com.jarves.mh.v2arch.harness2.LedgerEntry

/**
 * Outlaw 2.0 items 4–5: the Evidence-Backed Review card, the ask_user card (native approval look) and the Studio RRSI
 * ledger with the existing Studio diff card (Appliquer / Rollback). Tokens + outlined icons only.
 */
const val REVIEW_CARD_TAG = "v2_review_card"
const val RRSI_LEDGER_TAG = "v2_rrsi_ledger"

data class ReviewFile(val path: String, val added: Int, val removed: Int)

@Composable
private fun CardShell(tag: String, modifier: Modifier, content: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        modifier
            .testTag(tag)
            .fillMaxWidth()
            .background(c.surface, ContinuousCornerShape(18.dp))
            .border(0.5.dp, c.border, ContinuousCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun FilledButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(c.primary)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = IosType.subheadline, color = c.onPrimary, maxLines = 1) }
}

/**
 * Evidence-Backed Review: what the agent proves, not what it claims — the media it produced (a screenshot of the running
 * app), the files it changed with their +/− counts, the check badge (the build / tests the harness ran), one action.
 */
@Composable
fun EvidenceReviewCard(
    title: String,
    media: ImageBitmap?,
    files: List<ReviewFile>,
    checksPassed: Boolean?,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    CardShell(REVIEW_CARD_TAG, modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(OutlawIcons.Shield, contentDescription = null, tint = c.accentText, modifier = Modifier.size(16.dp))
            Text(
                stringResource(R.string.v2_review_title),
                style = IosType.footnote,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(title, style = IosType.headline, color = c.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (media != null) {
            Image(
                media,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(ContinuousCornerShape(12.dp)).border(0.5.dp, c.border, ContinuousCornerShape(12.dp)),
            )
        }
        if (files.isNotEmpty() || checksPassed != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (files.isNotEmpty()) stringResource(R.string.v2_review_files, files.size) else "",
                    style = IosType.footnote,
                    color = c.textSecondary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                if (checksPassed != null) CheckBadge(checksPassed)
            }
        }
        if (files.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                files.take(5).forEach { f ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(OutlawIcons.FileText, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(14.dp))
                        Text(f.path, style = IosType.footnote, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (f.added > 0) Text("+${f.added}", style = IosType.caption2, color = c.diffAddText)
                        if (f.removed > 0) Text("\u2212${f.removed}", style = IosType.caption2, color = c.diffDelText)
                    }
                }
            }
        }
        FilledButton(stringResource(R.string.v2_review_open), onOpen, Modifier.fillMaxWidth())
    }
}

@Composable
private fun CheckBadge(passed: Boolean) {
    val c = OutlawTheme.colors
    val tint = if (passed) c.success else c.danger
    Row(
        Modifier.border(0.5.dp, tint, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(if (passed) OutlawIcons.CheckCircle else OutlawIcons.AlertTriangle, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
        Text(
            stringResource(if (passed) R.string.v2_review_checks_ok else R.string.v2_review_checks_failed),
            style = IosType.caption2,
            color = c.textPrimary,
            maxLines = 1,
        )
    }
}

/**
 * Studio · RRSI: the candidate on the existing Studio diff card (Appliquer / Rollback) above the ledger — the last
 * attempts, newest first, with their probe status and token delta.
 */
@Composable
fun StudioRrsiLedger(
    candidate: Harness2Loop.Candidate?,
    probe: StudioProbe?,
    entries: List<LedgerEntry>,
    onApply: () -> Unit,
    onRollback: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    Column(modifier.testTag(RRSI_LEDGER_TAG).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        candidate?.changes?.firstOrNull()?.let { first ->
            StudioDiffCard(
                title = candidate.hypothesis,
                path = ".outlaw-harness/" + first.path,
                lines = first.unifiedDiff().lines().map { l ->
                    when {
                        l.startsWith("+") -> DiffLine(DiffLineType.ADDITION, l.drop(1))
                        l.startsWith("-") -> DiffLine(DiffLineType.DELETION, l.drop(1))
                        else -> DiffLine(DiffLineType.CONTEXT, l.drop(1))
                    }
                },
                probe = probe,
                onApply = onApply,
                onRollback = onRollback,
            )
        }
        Text(stringResource(R.string.v2_ledger_title).uppercase(), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(start = 16.dp))
        Column(
            Modifier.fillMaxWidth().background(c.surface, ContinuousCornerShape(16.dp)).border(0.5.dp, c.border, ContinuousCornerShape(16.dp)),
        ) {
            entries.takeLast(5).reversed().forEachIndexed { i, e ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 16.dp).heightIn(min = 0.5.dp, max = 0.5.dp).background(c.border))
                LedgerRow(e)
            }
        }
    }
}

@Composable
private fun LedgerRow(e: LedgerEntry) {
    val c = OutlawTheme.colors
    val (label, tint) = when (e.probeStatus) {
        "pass", "applied" -> stringResource(R.string.v2_probe_pass) to c.success
        "fail" -> stringResource(R.string.v2_probe_fail) to c.danger
        "rejected" -> stringResource(R.string.v2_probe_rejected) to c.danger
        "rolled_back" -> stringResource(R.string.v2_rollback) to c.textSecondary
        else -> stringResource(R.string.v2_probe_pending) to c.warning
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).background(tint, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(e.hypothesis, style = IosType.subheadline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(e.diffSummary.ifBlank { e.component }, style = IosType.caption1, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(label, style = IosType.caption2, color = c.textPrimary, maxLines = 1)
            e.tokenDelta?.let { d ->
                Text(
                    stringResource(R.string.v2_tokens_delta, (if (d > 0) "+" else if (d < 0) "\u2212" else "") + kotlin.math.abs(d)),
                    style = IosType.caption1,
                    color = c.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}
