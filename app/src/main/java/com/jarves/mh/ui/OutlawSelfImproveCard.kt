package com.jarves.mh.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.selfimprove.HarnessStore
import com.jarves.mh.outlaw.selfimprove.Proposal
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.ios.OutlawSwitch

/**
 * What the « Auto-amélioration » section shows and does (lane W1, over H4's SelfImproveController): the OFF switch
 * (OFF by default), the waiting proposals with « Tester maintenant », the version history with « Annuler la
 * dernière » / « Revenir à cette version ». Nothing here keeps a change: a kept change needs a better bench score AND
 * the person's « Valider » on the broker card.
 */
data class OutlawSelfImproveUi(
    val loaded: Boolean = false,
    val off: Boolean = true,
    val current: Int = 0,
    val history: List<HarnessStore.Version> = emptyList(),
    val pending: List<Proposal> = emptyList(),
    val busy: Boolean = false,
    val lastResults: List<String> = emptyList(),
    val onSetOff: (Boolean) -> Unit = {},
    val onTestNow: () -> Unit = {},
    /** F4: « Tester & appliquer » on one Studio card: that proposal only. */
    val onTest: (String) -> Unit = {},
    /** F4: per proposal id, the real diff of each file against the live harness. */
    val diffs: Map<String, List<com.jarves.mh.outlaw.selfimprove.SelfImproveController.FileDiff>> = emptyMap(),
    val onDiscard: (String) -> Unit = {},
    val onUndoLast: () -> Unit = {},
    val onRollback: (Int) -> Unit = {},
)

/**
 * The « Outlaw » engine's run row under the chat (lane W1): « Terminer sans vérifier » while a run is live (its
 * « Vérifié » gate lets it end UNVERIFIED), « Revenir au meilleur point » once the run kept a best point.
 */
data class OutlawRunActions(
    val live: Boolean = false,
    val hasBestPoint: Boolean = false,
    val notice: String? = null,
    val onFinishWithoutVerifying: () -> Unit = {},
    val onRestoreBest: () -> Unit = {},
    /** Steering the last run accepted but never read (RV-H1b SHOULD 3): the composer takes it once. */
    val handBack: String? = null,
    val onHandBackTaken: () -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OutlawRunControlsRow(actions: OutlawRunActions, modifier: Modifier = Modifier) {
    if (!actions.live && !actions.hasBestPoint && actions.notice == null) return
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (actions.live) {
                OutlinedButton(onClick = actions.onFinishWithoutVerifying) { Text(stringResource(R.string.outlaw_run_finish_unverified)) }
            }
            if (actions.hasBestPoint) {
                OutlinedButton(onClick = actions.onRestoreBest) { Text(stringResource(R.string.outlaw_run_restore_best)) }
            }
        }
        actions.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
    }
}
