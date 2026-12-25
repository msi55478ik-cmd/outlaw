package com.jarves.mh.ui.approval

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.hooks.ApprovalHistory
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.2 B2 item 2 (Top 20 n°4 — ChatGPT / Claude / Grok settings, Hark's approvals history): one agent's
 * « Autorisations ». Each « Toujours » grant is a row with a switch (off = revoke, confirmed by the caller); « Récemment
 * bloqué » lists the refused or expired asks of the week with « Autoriser et réessayer » when the caller can retry; the
 * history reads like Hark's (« Installer lodash ? » / « Autorisé · il y a 5 jours »).
 */
@Composable
fun AutorisationsSections(
    grants: List<Pair<String, Int>>,
    history: List<ApprovalHistory.Entry>,
    now: Long,
    onRevoke: (String) -> Unit,
    onAllowRetry: ((ApprovalHistory.Entry) -> Unit)?,
    header: String? = null,
) {
    val c = OutlawTheme.colors
    Column(Modifier.testTag(AUTORISATIONS_TAG)) {
        if (grants.isNotEmpty()) {
            InsetGroupedSection(header = stringResource(R.string.v022b2_perm_t_always) + header.orEmpty()) {
                grants.forEachIndexed { i, (entry, daysLeft) ->
                    InsetGroupedRow(
                        // A command or a path reads left to right in every language (isolated in RTL).
                        title = "\u2066" + entry + "\u2069",
                        value = if (daysLeft > 0) androidx.compose.ui.res.pluralStringResource(R.plurals.b44_grant_days_left, daysLeft, daysLeft) else null,
                        trailing = { OutlawSwitch(true, { on -> if (!on) onRevoke(entry) }, Modifier.semantics { contentDescription = entry }) },
                        divider = i < grants.lastIndex,
                        modifier = Modifier.testTag(AUTORISATIONS_GRANT_TAG),
                    )
                }
            }
        }
        val blocked = ApprovalHistory.blocked(history, now)
        if (blocked.isNotEmpty()) {
            InsetGroupedSection(header = stringResource(R.string.v022b2_perm_t_blocked)) {
                blocked.forEachIndexed { i, e ->
                    InsetGroupedRow(
                        title = e.what,
                        below = {
                            Column {
                                Text(line(e, now), style = OutlawTheme.type.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (onAllowRetry != null) {
                                    TextButton(onClick = { onAllowRetry(e) }, modifier = Modifier.heightIn(min = 48.dp).testTag(AUTORISATIONS_RETRY_TAG)) {
                                        Text(stringResource(R.string.v022b2_perm_retry), color = c.accent, style = OutlawTheme.type.labelLarge)
                                    }
                                }
                            }
                        },
                        divider = i < blocked.lastIndex,
                    )
                }
            }
        }
        if (history.isNotEmpty()) {
            InsetGroupedSection(header = stringResource(R.string.v022b2_perm_t_history)) {
                val shown = history.take(30)
                shown.forEachIndexed { i, e ->
                    InsetGroupedRow(
                        title = e.what,
                        below = { Text(line(e, now), style = OutlawTheme.type.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        divider = i < shown.lastIndex,
                        modifier = Modifier.testTag(AUTORISATIONS_HISTORY_TAG),
                    )
                }
            }
        }
    }
}

/** « Autorisé · il y a 5 jours » (the phone's own relative time, in the app's language). */
@Composable
private fun line(e: ApprovalHistory.Entry, now: Long): String {
    val outcome = stringResource(
        when (e.outcome) {
            ApprovalHistory.Outcome.ALLOWED -> R.string.v022b2_perm_o_allowed
            ApprovalHistory.Outcome.ALWAYS -> R.string.v022b2_perm_o_always
            ApprovalHistory.Outcome.REFUSED -> R.string.v022b2_perm_o_refused
            ApprovalHistory.Outcome.EXPIRED -> R.string.v022b2_perm_o_expired
        },
    )
    val ago = DateUtils.getRelativeTimeSpanString(e.at, now, DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }
    return outcome + com.jarves.mh.ui.design.joinSeparator() + ago
}

const val AUTORISATIONS_TAG = "v022b2-autorisations"
const val AUTORISATIONS_GRANT_TAG = "v022b2-autorisations-grant"
const val AUTORISATIONS_RETRY_TAG = "v022b2-autorisations-retry"
const val AUTORISATIONS_HISTORY_TAG = "v022b2-autorisations-history"

/**
 * 0.2.2 B3: « Autoriser et réessayer » — provided by the agent's own workspace (its chat is the one that retries); null
 * elsewhere, and then the button is not shown (no dead button).
 */
val LocalAllowAndRetry = androidx.compose.runtime.staticCompositionLocalOf<((ApprovalHistory.Entry) -> Unit)?> { null }

internal object AllowRetry {
    /** The message the agent's chat receives: [template] holds one « %s » for what was blocked. */
    fun prompt(template: String, e: ApprovalHistory.Entry): String = template.replace("%s", e.what.trim().ifEmpty { e.category })

    /** The inline card's outcome as a history outcome (« Je le fais moi-même » is not an answer to the action: null). */
    fun outcomeOf(o: com.jarves.mh.ui.InlineApproval.Outcome): ApprovalHistory.Outcome? = when (o) {
        com.jarves.mh.ui.InlineApproval.Outcome.ALLOWED -> ApprovalHistory.Outcome.ALLOWED
        com.jarves.mh.ui.InlineApproval.Outcome.REFUSED -> ApprovalHistory.Outcome.REFUSED
        com.jarves.mh.ui.InlineApproval.Outcome.EXPIRED -> ApprovalHistory.Outcome.EXPIRED
        com.jarves.mh.ui.InlineApproval.Outcome.MYSELF -> null
    }
}

/** Writes one answer to the history (called off the main thread). */
fun recordAnswer(dir: java.io.File, slug: String, what: String, outcome: ApprovalHistory.Outcome, now: Long = System.currentTimeMillis()) =
    ApprovalHistory.record(dir, ApprovalHistory.Entry(now, slug, what, outcome))
