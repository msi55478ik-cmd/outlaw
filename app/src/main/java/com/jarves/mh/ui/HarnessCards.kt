package com.jarves.mh.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.harness.ContextSummary
import com.jarves.mh.harness.ReviewFinding
import com.jarves.mh.harness.ReviewVerdict
import com.jarves.mh.harness.TurnReview
import com.jarves.mh.ui.design.CodeTextStyle
import com.jarves.mh.ui.design.Motion
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/*
 * Cards of the 0.3 summary ("Résumer et continuer") and reviewer ("Relire") passes. Flat surfaces,
 * hairline borders, no shadow or blur (itel T606); 48 dp targets; code-ish text (paths) stays LTR.
 */

/**
 * The "Contexte résumé" divider: a rule with a centred chip; tap to read the summary. Undo stays
 * offered while no new turn followed it.
 */
@Composable
internal fun SummaryDivider(
    messageId: String,
    summary: ContextSummary,
    text: String,
    onUndo: (() -> Unit)?,
    initiallyOpen: Boolean = false,
) {
    val colors = OutlawTheme.colors
    var open by rememberSaveable(messageId) { mutableStateOf(initiallyOpen) }
    val toggleLabel = stringResource(if (open) R.string.l4_summary_hide else R.string.l4_summary_show)
    Column(Modifier.fillMaxWidth().animateContentSize(tween(Motion.short)), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f), color = colors.border)
            Surface(
                shape = CircleShape,
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier
                    .padding(horizontal = Space.s2)
                    .heightIn(min = 48.dp)
                    .padding(vertical = Space.s1)
                    .semantics { contentDescription = toggleLabel },
                onClick = { open = !open },
            ) {
                Row(
                    Modifier.padding(start = Space.s3, end = Space.s2, top = Space.s2, bottom = Space.s2),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Compress, null, Modifier.size(16.dp), tint = colors.textSecondary)
                    Spacer(Modifier.width(Space.s2))
                    Text(
                        stringResource(R.string.l4_summary_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.width(Space.s1))
                    Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.size(18.dp), tint = colors.textSecondary)
                }
            }
            HorizontalDivider(Modifier.weight(1f), color = colors.border)
        }
        if (open) {
            Surface(
                shape = Radius.shapeM,
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth().padding(top = Space.s2),
            ) {
                MarkdownText(markdown = text, color = colors.textPrimary, modifier = Modifier.padding(Space.s3))
            }
        }
        if (onUndo != null) {
            TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp), tint = colors.textSecondary)
                Spacer(Modifier.width(Space.s2))
                Text(stringResource(R.string.l4_summary_undo), color = colors.textSecondary)
            }
        }
    }
}

/** "Résumé de la conversation…" while the summary call runs, with Annuler. */
@Composable
internal fun CompactionRunningRow(onCancel: () -> Unit) {
    val colors = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.accentText)
        Spacer(Modifier.width(Space.s3))
        Text(
            stringResource(R.string.l4_summary_running),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.l4_cancel), color = colors.textSecondary)
        }
    }
}

/** "Relire" under a diff card (no review yet, nothing running). */
@Composable
internal fun ReviewActionRow(enabled: Boolean, onReview: () -> Unit) {
    val colors = OutlawTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onReview, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Outlined.RateReview, null, Modifier.size(18.dp), tint = if (enabled) colors.textPrimary else colors.textTertiary)
            Spacer(Modifier.width(Space.s2))
            Text(stringResource(R.string.l4_review_action), color = if (enabled) colors.textPrimary else colors.textTertiary)
        }
    }
}

/** The review card: running, failed, OK, findings, or agy's raw words when they had no structure. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewCard(
    review: TurnReview?,
    running: Boolean,
    error: String?,
    onCancel: () -> Unit,
    onFix: (() -> Unit)?,
    onReviewAgain: (() -> Unit)?,
    onReviewAll: (() -> Unit)? = null,
    errorLog: String? = null,
) {
    val colors = OutlawTheme.colors
    val fix = review != null && review.worthSending
    val partialOk = review?.partialOk == true
    val accentBorder = when {
        running -> colors.border
        error != null -> colors.danger.copy(alpha = 0.45f)
        partialOk -> colors.warning.copy(alpha = 0.45f)
        review?.verdict == ReviewVerdict.OK -> colors.success.copy(alpha = 0.45f)
        fix && !review.unstructured -> colors.warning.copy(alpha = 0.55f)
        else -> colors.border
    }
    Surface(
        shape = Radius.shapeM,
        color = colors.surface,
        border = BorderStroke(1.dp, accentBorder),
        modifier = Modifier.fillMaxWidth().animateContentSize(tween(Motion.short)),
    ) {
        Column(Modifier.padding(start = Space.s3, end = Space.s2, top = Space.s2, bottom = Space.s1)) {
            Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    running -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.accentText)
                    error != null -> Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp), tint = colors.danger)
                    partialOk -> Icon(Icons.Outlined.RateReview, null, Modifier.size(18.dp), tint = colors.warning)
                    review?.verdict == ReviewVerdict.OK -> Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = colors.success)
                    review != null && !review.unstructured -> Icon(Icons.Outlined.ReportProblem, null, Modifier.size(18.dp), tint = colors.warning)
                    else -> Icon(Icons.Outlined.RateReview, null, Modifier.size(18.dp), tint = colors.textSecondary)
                }
                Spacer(Modifier.width(Space.s2))
                Text(
                    when {
                        running -> stringResource(R.string.l4_review_running)
                        error != null -> if (error.isBlank()) stringResource(R.string.l4_review_failed_generic) else stringResource(R.string.l4_review_failed, error)
                        review == null -> stringResource(R.string.l4_review_title)
                        review.partialOk -> stringResource(R.string.fl2_review_partial_ok)
                        review.verdict == ReviewVerdict.OK && review.findings.isEmpty() -> stringResource(R.string.l4_review_ok)
                        review.unstructured -> stringResource(R.string.l4_review_title)
                        else -> pluralStringResource(R.plurals.l4_review_findings, review.findings.size, review.findings.size)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (running) {
                    TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.l4_cancel), color = colors.textSecondary)
                    }
                }
            }
            if (!running && error == null && review != null) {
                if (review.unstructured) {
                    MarkdownText(markdown = review.raw, color = colors.textPrimary, modifier = Modifier.padding(end = Space.s1, bottom = Space.s1))
                } else {
                    review.findings.forEach { FindingRow(it) }
                }
                if (review.truncated) {
                    Text(
                        stringResource(R.string.l4_review_partial),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(top = Space.s1),
                    )
                }
            }
            if (!running) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Space.s1, Alignment.End),
                ) {
                    if (error != null) CopyLogButton("review", { listOf("error" to error, "raw" to errorLog) })
                    if (onReviewAll != null && review?.truncated == true && error == null) {
                        if (partialOk) {
                            // Minor 3: only part was read, so reading all of it is the way forward.
                            Button(
                                onClick = onReviewAll,
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text(stringResource(R.string.l03_review_all)) }
                        } else {
                            TextButton(onClick = onReviewAll, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.l03_review_all), color = colors.textSecondary)
                            }
                        }
                    }
                    if (onReviewAgain != null) {
                        TextButton(onClick = onReviewAgain, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(
                                stringResource(if (error != null) R.string.l4_review_retry else R.string.l4_review_again),
                                color = colors.textSecondary,
                            )
                        }
                    }
                    if (fix && onFix != null && review.unstructured) {
                        // No verdict came back (minor 4): the text can be sent back, not "fixed".
                        TextButton(onClick = onFix, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.fl2_review_send_to_agent), color = colors.textPrimary)
                        }
                    } else if (fix && onFix != null) {
                        Button(
                            onClick = onFix,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.l4_review_fix)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun FindingRow(finding: ReviewFinding) {
    val colors = OutlawTheme.colors
    val severityLabel = when (finding.severity) {
        "high" -> stringResource(R.string.l4_severity_high)
        "medium" -> stringResource(R.string.l4_severity_medium)
        "low" -> stringResource(R.string.l4_severity_low)
        else -> null
    }
    val dot = when (finding.severity) {
        "high" -> colors.danger
        "medium" -> colors.warning
        else -> colors.textTertiary
    }
    Row(Modifier.fillMaxWidth().padding(vertical = Space.s1).padding(end = Space.s1), verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 7.dp)
                .size(8.dp)
                .background(dot, CircleShape)
                .semantics { severityLabel?.let { contentDescription = it } },
        )
        Spacer(Modifier.width(Space.s2))
        Column(Modifier.weight(1f)) {
            finding.file?.let { file ->
                // A path reads left to right in every language. At large text the folder part
                // ellipsizes; the file name and ":line" always stay visible (FL2).
                val style = CodeTextStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize)
                val dir = file.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
                val tail = file.substringAfterLast('/') + (finding.line?.let { ":$it" }.orEmpty())
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row {
                        if (dir.isNotEmpty()) {
                            Text(dir, style = style, color = colors.accentText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        }
                        Text(tail, style = style, color = colors.accentText, maxLines = 1, softWrap = false)
                    }
                }
            }
            // Findings often quote code (`localStorage`): inline Markdown, not literal backticks.
            MarkdownText(markdown = finding.text, color = colors.textPrimary)
        }
    }
}

/** Under a diff card: "Relire", or the review card (running, failed, result). */
@Composable
internal fun TurnReviewSection(
    messageId: String,
    changes: com.jarves.mh.harness.TurnChanges,
    review: TurnReview?,
    harness: HarnessState,
    actions: ChatHarnessActions?,
    busy: Boolean,
) {
    val running = harness.reviewingMessageId == messageId
    val error = harness.reviewError?.takeIf { it.first == messageId }?.second
    val allReverted = changes.files.all { it.decision == com.jarves.mh.harness.FileDecision.REVERTED }
    when {
        running || error != null || review != null -> ReviewCard(
            review = review,
            running = running,
            error = error,
            errorLog = harness.reviewErrorRaw,
            onCancel = { actions?.cancelReview() },
            onFix = actions?.takeIf { !busy }?.let { a -> { a.fixFromReview(messageId) } },
            onReviewAgain = actions?.takeIf { !busy && !allReverted }?.let { a -> { a.review(messageId) } },
            onReviewAll = actions?.takeIf { !busy && !allReverted }?.let { a -> { a.reviewAll(messageId) } },
        )
        actions != null && !allReverted -> ReviewActionRow(enabled = !busy, onReview = { actions.review(messageId) })
    }
}
