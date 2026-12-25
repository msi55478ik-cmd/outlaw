package com.jarves.mh.ui.obsidian

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.selfimprove.Proposal
import com.jarves.mh.ui.OutlawSelfImproveUi
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * « Examiner & Valider » (spec v2.0.0 Studio): the self-improve proposals as swipeable glass cards over the real
 * [com.jarves.mh.outlaw.selfimprove.SelfImproveController] — summary, predicted gain, risk, the files as a coloured
 * diff; « Rejeter » discards, « Tester & appliquer » runs the controller's own A/B test (it applies only a win).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfImproveReviewSheet(ui: OutlawSelfImproveUi, onDismiss: () -> Unit, onHistory: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp).testTag(REVIEW_SHEET_TAG)) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                SemanticTile(com.jarves.mh.ui.design.OutlawIcons.Wand, ObsidianAccent.GOLD, size = 32.dp, iconSize = 17.dp, corner = 10.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.obs_self_improve), style = ObsidianType.section, color = c.textPrimary)
                    Text(
                        if (ui.pending.isEmpty()) stringResource(R.string.obs_review_none)
                        else pluralStringResource(R.plurals.obs_proposals_ready, ui.pending.size, ui.pending.size),
                        style = ObsidianType.caption,
                        color = c.textSecondary,
                    )
                }
            }
            Spacer(Modifier.size(14.dp))
            if (ui.pending.isNotEmpty()) {
                val pager = rememberPagerState { ui.pending.size }
                HorizontalPager(pager, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 20.dp), pageSpacing = 12.dp) { page ->
                    ProposalCard(ui.pending[page], ui)
                }
                if (ui.pending.size > 1) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center) {
                        repeat(ui.pending.size) { i ->
                            Box(
                                Modifier.padding(horizontal = 3.dp).size(6.dp).clip(CircleShape)
                                    .background(if (i == pager.currentPage) c.textPrimary else c.borderStrong),
                            )
                        }
                    }
                }
            }
            ui.lastResults.takeIf { it.isNotEmpty() }?.let { results ->
                Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    results.forEach { Text(it, style = ObsidianType.caption, color = c.textSecondary) }
                }
            }
            // 2.2 (DUPLICATES #17): Studio's version history lives here — the menu's « Studio » is its one entry.
            if (onHistory != null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onHistory)
                        .padding(horizontal = 20.dp).testTag(STUDIO_HISTORY_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.atelier_section_history), style = ObsidianType.row, color = c.textPrimary, modifier = Modifier.weight(1f))
                    Icon(com.jarves.mh.ui.design.OutlawIcons.ChevronRight, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ProposalCard(p: Proposal, ui: OutlawSelfImproveUi) {
    val c = OutlawTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .obsidianGlass(SquircleShape(20.dp), obsidianGlassFill(), specularBorder(), shadow = 0.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(p.summary, style = ObsidianType.row.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
        // F4 (audit B #20): no « gain prévu » / « risque » badges: they were the model's own guess about its proposal,
        // drawn like measured numbers. The bench result after « Tester & appliquer » is the measured one.
        if (p.cause.isNotBlank()) Text(p.cause, style = ObsidianType.caption, color = c.textSecondary)
        Column(
            Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(12.dp)).background(c.codeBackground).verticalScroll(rememberScrollState()).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                // F4 (audit B #19): a real diff against the live harness (changed lines and their context), not the whole
                // file with « + » on every line.
                ui.diffs[p.id].orEmpty().forEach { f ->
                    Text(f.path, style = ObsidianType.code.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (f.removed) {
                        Text("\u2212 " + stringResource(R.string.obs_review_file_removed), style = ObsidianType.code, color = c.diffDelText)
                    } else {
                        Column(Modifier.horizontalScroll(rememberScrollState())) {
                            f.lines.take(MAX_DIFF_LINES).forEach { l ->
                                val (shown, color) = when {
                                    l.startsWith("+") -> "+ " + l.substring(1) to c.diffAddText
                                    l.startsWith("-") -> "\u2212 " + l.substring(1) to c.diffDelText
                                    else -> "  " + l.removePrefix(" ") to c.textTertiary
                                }
                                Text(shown, style = ObsidianType.code, color = color, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassActionPill(stringResource(R.string.obs_review_reject), { ui.onDiscard(p.id) }, Modifier.weight(1f), enabled = !ui.busy)
            WhitePill(stringResource(R.string.obs_review_test_apply), { ui.onTest(p.id) }, Modifier.weight(1f).testTag(STUDIO_TEST_TAG + p.id), height = 48.dp, enabled = !ui.busy)
        }
    }
}

private const val MAX_DIFF_LINES = 400
const val REVIEW_SHEET_TAG = "obsidian-review-sheet"

/** F4: one card's « Tester & appliquer », tagged with its proposal id. */
const val STUDIO_TEST_TAG = "studio-test-"
const val STUDIO_HISTORY_TAG = "obsidian-studio-history"
