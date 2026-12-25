package com.jarves.mh.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.vault.TestPayments
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.theme.OutlawTheme

const val SPENDING_PAGE_TAG = "v020-spending"
const val SPENDING_BAR_TAG = "v020-spending-bar-"
const val SPENDING_CAP_TAG = "v020-spending-cap-"
const val REPORT_PROBLEM_TAG = "v020-report-problem"
const val ERASE_ALL_TAG = "v020-erase-all"

/** One agent's line in « Dépenses du mois ». */
data class SpendLine(val name: String, val cents: Long)

/** The ceilings offered: none, then fixed amounts for all agents together. */
val MONTH_CAPS = listOf(0L, 5_000L, 15_000L, 30_000L)

/**
 * 0.2.0 AE1: Réglages › « Dépenses du mois » — what each agent spent this month (test purchases, a bar each, the total),
 * and the month's ceiling for all of them: Aucun, or a fixed amount. AE3 « Signaler un problème » and AE4 « Effacer
 * toutes mes données » close the page. No jargon: amounts, names, two words of state.
 */
@Composable
fun SpendingPage(
    lines: List<SpendLine>,
    capCents: Long,
    onCap: (Long) -> Unit,
    onBack: () -> Unit,
    onReport: (() -> Unit)? = null,
    onErase: (() -> Unit)? = null,
    currency: String = "EUR",
) {
    val c = OutlawTheme.colors
    androidx.activity.compose.BackHandler(onBack = onBack)
    val total = lines.sumOf { it.cents }
    val top = lines.maxOfOrNull { it.cents }?.coerceAtLeast(1) ?: 1
    var askErase by rememberSaveable { mutableStateOf(0) }
    LargeTitleScaffold(
        title = stringResource(R.string.v020_spend_title),
        grouped = true,
        navigation = { com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.settings_title), onBack = onBack) },
        modifier = Modifier.testTag(SPENDING_PAGE_TAG),
    ) {
        item(key = "total") {
            Column(Modifier.fillMaxWidth().padding(horizontal = IosMetrics.layoutMargin + 4.dp, vertical = 8.dp)) {
                Text(TestPayments.format(total, currency), style = IosType.title1.copy(fontWeight = FontWeight.W700), color = c.textPrimary, maxLines = 1, softWrap = false, modifier = Modifier.fillMaxWidth())
                Text(
                    if (capCents > 0) stringResource(R.string.v020_spend_of_cap, TestPayments.formatWhole(capCents, currency)) else stringResource(R.string.v020_spend_test_only),
                    style = IosType.footnote, color = c.textSecondary,
                )
            }
        }
        item(key = "bars") {
            InsetGroupedSection(header = stringResource(R.string.v020_spend_by_agent)) {
                if (lines.isEmpty()) InsetGroupedRow(title = stringResource(R.string.v020_spend_none), divider = false)
                lines.sortedByDescending { it.cents }.forEachIndexed { i, l ->
                    val amount = TestPayments.format(l.cents, currency)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) { contentDescription = l.name + ", " + amount }.testTag(SPENDING_BAR_TAG + i)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(l.name, style = IosType.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(amount, style = IosType.body, color = c.textSecondary)
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(c.textPrimary.copy(alpha = 0.08f))) {
                            Box(Modifier.fillMaxWidth((l.cents.toFloat() / top).coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(c.accent))
                        }
                    }
                }
            }
        }
        item(key = "cap") {
            InsetGroupedSection(header = stringResource(R.string.v020_spend_cap)) {
                MONTH_CAPS.forEachIndexed { i, cents ->
                    InsetGroupedRow(
                        title = if (cents == 0L) stringResource(R.string.v020_pay_none) else stringResource(R.string.v020_spend_fixed, TestPayments.formatWhole(cents, currency)),
                        trailing = { if (capCents == cents) Icon(OutlawIcons.Check, null, tint = c.accent, modifier = Modifier.size(18.dp)) },
                        divider = i < MONTH_CAPS.lastIndex,
                        onClick = { onCap(cents) },
                        modifier = Modifier.testTag(SPENDING_CAP_TAG + cents),
                    )
                }
            }
        }
        if (onReport != null && onErase != null) item(key = "account") { AccountSection(onReport) { askErase = 1 } }
    }
    EraseAllDialogs(askErase, { askErase = it }) { onErase?.invoke() }
}

/** AE3: « Signaler un problème » — a few words from the person; the report (logs, masked) goes in a file, never on screen. */
@Composable
fun ReportProblemSheet(onSend: (String) -> Unit, onCancel: () -> Unit) {
    val c = OutlawTheme.colors
    var text by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.v020_report_problem), style = IosType.title3, color = c.textPrimary)
        Text(stringResource(R.string.v020_report_hint), style = IosType.footnote, color = c.textSecondary)
        androidx.compose.material3.OutlinedTextField(text, { text = it.take(4_000) }, minLines = 4, maxLines = 8, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            com.jarves.mh.ui.myagents.CardCapsule(stringResource(R.string.action_cancel), filled = false, modifier = Modifier.weight(1f), onClick = onCancel)
            com.jarves.mh.ui.myagents.CardCapsule(stringResource(R.string.v020_report_send), filled = true, modifier = Modifier.weight(1f)) { onSend(text) }
        }
    }
}

/** AE3/AE4: « Signaler un problème » and « Effacer toutes mes données » (gauntlet R1: their own page in Réglages › À propos › Compte). */
@Composable
private fun AccountSection(onReport: () -> Unit, onAskErase: () -> Unit) {
    // The page's large title already says « Compte »: no repeated section header.
    InsetGroupedSection(header = null) {
        InsetGroupedRow(title = stringResource(R.string.v020_report_problem), chevron = true, onClick = onReport, modifier = Modifier.testTag(REPORT_PROBLEM_TAG))
        InsetGroupedRow(title = stringResource(R.string.v020_erase_all), destructive = true, divider = false, onClick = onAskErase, modifier = Modifier.testTag(ERASE_ALL_TAG))
    }
}

/** Gauntlet R1 (design S5): Réglages › À propos › « Compte » — where people look for « Signaler un problème » and « Tout effacer ». */
@Composable
fun AccountPage(onBack: () -> Unit, onReport: () -> Unit, onErase: () -> Unit, backLabel: String = stringResource(R.string.settings_title)) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    var askErase by rememberSaveable { mutableStateOf(0) }
    com.jarves.mh.ui.design.ios.LargeTitleScaffold(
        title = stringResource(R.string.v020_account),
        grouped = true,
        navigation = { com.jarves.mh.ui.engines.IosBackLink(backLabel, onBack = onBack) },
        modifier = Modifier.testTag(ACCOUNT_PAGE_TAG),
    ) {
        item(key = "account") { AccountSection(onReport) { askErase = 1 } }
    }
    EraseAllDialogs(askErase, { askErase = it }, onErase)
}

const val ACCOUNT_PAGE_TAG = "v020-account-page"

@Composable
private fun EraseAllDialogs(askErase: Int, setStep: (Int) -> Unit, onErase: () -> Unit) {
    // AE4: two confirmations — what goes, then « Tout effacer » typed out as the last word.
    when (askErase) {
        1 -> SettingsGlassDialog(
            title = stringResource(R.string.v020_erase_q1),
            body = stringResource(R.string.v020_erase_body1),
            confirm = stringResource(R.string.v020_erase_continue),
            destructive = true,
            onConfirm = { setStep(2) },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { setStep(0) },
        )
        2 -> SettingsGlassDialog(
            title = stringResource(R.string.v020_erase_q2),
            body = stringResource(R.string.v020_erase_body2),
            confirm = stringResource(R.string.v020_erase_confirm),
            destructive = true,
            onConfirm = { setStep(0); onErase() },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { setStep(0) },
        )
    }
}
