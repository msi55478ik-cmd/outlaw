package com.jarves.mh.ui.myagents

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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentAction
import com.jarves.mh.outlaw.vault.PayOutcome
import com.jarves.mh.outlaw.vault.PayRequest
import com.jarves.mh.outlaw.vault.Receipt
import com.jarves.mh.outlaw.vault.TestCardInfo
import com.jarves.mh.outlaw.vault.TestPayments
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.obsidian.obsidianGlass
import com.jarves.mh.ui.obsidian.obsidianGlassFill
import com.jarves.mh.ui.obsidian.specularBorder
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The test payments of the app (null = the app's own, from its Coffre; goldens and tests provide one in memory). */
val LocalTestPayments = staticCompositionLocalOf<TestPayments?> { null }

@Composable
internal fun testPayments(): TestPayments {
    val provided = LocalTestPayments.current
    val context = androidx.compose.ui.platform.LocalContext.current
    return provided ?: remember(context) { TestPayments.forApp(context) }
}

const val PAY_CARD_TAG = "v020-pay-card"
const val PAY_BUTTON_TAG = "v020-pay-button"
const val PAY_REFUSE_TAG = "v020-pay-refuse"
const val PAY_DONE_TAG = "v020-pay-done"

/** The request an agent's ```outlaw-action {"kind":"pay"}``` block stands for, or null when its amount is not a plain sum. */
fun payRequestOf(action: AgentAction, agentId: String): PayRequest? {
    val cents = TestPayments.parseAmount(action.amount) ?: return null
    val cur = action.currency?.takeIf { runCatching { java.util.Currency.getInstance(it) }.isSuccess } ?: "EUR"
    return PayRequest(agentId, action.title, action.merchant ?: action.to.orEmpty(), cents, cur)
}

const val PAY_KIND = "pay"

/**
 * E2 + L1: an agent's purchase in its chat — who asks, what, where, the card (« Visa •••• 4242 · mode test »), then
 * Refuser / « Payer 37,90 € » (the exact amount on the button). Only that tap pays, and only within the cap and the
 * agent's budget; it then reads « Payé » with a check. Test mode: no money moves, no site is charged.
 */
@Composable
fun PayActionCard(action: AgentAction, cardScope: String) {
    val agent = LocalChatAgent.current
    val payments = testPayments()
    val req = remember(action, agent) { payRequestOf(action, agent?.id ?: "main") } ?: return
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val key = remember(action, cardScope) { com.jarves.mh.ui.f5.CardAnswerStore.actionKey(action, cardScope) }
    var state by rememberSaveable(key) {
        mutableIntStateOf(when (answers?.get(key)) { com.jarves.mh.ui.f5.CardAnswerStore.SENT -> 1; com.jarves.mh.ui.f5.CardAnswerStore.LATER -> 2; else -> 0 })
    }
    var blocked by remember(key) { mutableStateOf<PayOutcome?>(null) }
    val card by produceState<TestCardInfo?>(null, payments) { value = withContext(Dispatchers.IO) { payments.card() } }
    val scope = rememberCoroutineScope()
    // Gauntlet R1 (code S4): a double tap on « Payer » records one payment, not two.
    var paying by remember(key) { mutableStateOf(false) }
    PurchaseCard(
        agentName = agent?.name ?: stringResource(R.string.app_name), req = req, card = card, state = state, blocked = blocked,
        onPay = {
            if (!paying && state == 0) {
                paying = true
                scope.launch {
                    try {
                        when (val out = withContext(Dispatchers.IO) { payments.pay(req) }) {
                            is PayOutcome.Paid -> { state = 1; blocked = null; answers?.put(key, com.jarves.mh.ui.f5.CardAnswerStore.SENT) }
                            else -> blocked = out
                        }
                    } finally { paying = false }
                }
            }
        },
        onRefuse = { state = 2; answers?.put(key, com.jarves.mh.ui.f5.CardAnswerStore.LATER) },
    )
}

@Composable
fun PurchaseCard(agentName: String, req: PayRequest, card: TestCardInfo?, state: Int, blocked: PayOutcome?, onPay: () -> Unit, onRefuse: () -> Unit) {
    val c = OutlawTheme.colors
    val amount = TestPayments.format(req.amountCents, req.currency)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(PAY_CARD_TAG).obsidianGlass(
            RoundedCornerShape(com.jarves.mh.ui.obsidian.ObsidianFinesse.agentChatBubbleRadius), obsidianGlassFill(), specularBorder(), shadow = 0.dp,
        ),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(OutlawIcons.ShieldCheck, null, tint = c.pendingBorder, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.v020_pay_wants, agentName), style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.W600), color = c.textPrimary, modifier = Modifier.semantics { heading() })
            }
            Text(req.title, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
            if (req.merchant.isNotBlank()) Text(req.merchant, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1)
            Text(
                card?.let { stringResource(R.string.v020_pay_card_line, it.brand, it.last4) } ?: stringResource(R.string.v020_pay_no_card),
                style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
            )
            when (state) {
                1 -> Row(Modifier.heightIn(min = 48.dp).testTag(PAY_DONE_TAG), verticalAlignment = Alignment.CenterVertically) {
                    Icon(OutlawIcons.CheckCircle, null, tint = c.success, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.v020_pay_paid, amount), style = MaterialTheme.typography.titleSmall, color = c.textPrimary)
                }
                2 -> Text(stringResource(R.string.v020_srv_refused), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.heightIn(min = 32.dp))
                else -> {
                    blocked?.let { b ->
                        val why = when (b) {
                            is PayOutcome.OverCap -> stringResource(R.string.v020_pay_over_cap, TestPayments.format(b.capCents, req.currency))
                            is PayOutcome.OverBudget -> stringResource(R.string.v020_pay_over_budget, agentName, TestPayments.format(b.spentCents, req.currency), TestPayments.format(b.budgetCents, req.currency))
                            // 0.2.0 AE2: the month's ceiling for all agents — said plainly on the card, in the chat.
                            is PayOutcome.OverMonth -> stringResource(R.string.v020_pay_over_month, TestPayments.format(b.spentCents, req.currency), TestPayments.format(b.capCents, req.currency))
                            PayOutcome.NoCard -> stringResource(R.string.v020_pay_no_card)
                            is PayOutcome.Paid -> null
                        }
                        why?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.danger) }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.FilledTonalButton(
                            onClick = onRefuse, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(PAY_REFUSE_TAG), shape = RoundedCornerShape(50),
                            colors = androidx.compose.material3.ButtonDefaults.filledTonalButtonColors(containerColor = com.jarves.mh.ui.obsidian.ObsidianFinesse.agentBubbleFill(), contentColor = c.textPrimary),
                        ) { Text(stringResource(R.string.ws_reject), style = MaterialTheme.typography.labelLarge, maxLines = 1) }
                        androidx.compose.material3.Button(
                            onClick = onPay, enabled = card != null && blocked !is PayOutcome.OverMonth && blocked !is PayOutcome.OverBudget, modifier = Modifier.weight(1.4f).heightIn(min = 48.dp).testTag(PAY_BUTTON_TAG), shape = RoundedCornerShape(50),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = c.success, contentColor = if (c.isDark) c.background else androidx.compose.ui.graphics.Color.White),
                        ) { Text(stringResource(R.string.v020_pay_button, amount), style = MaterialTheme.typography.labelLarge, maxLines = 1) }
                    }
                }
            }
        }
    }
}

/** L1: the agent's test purchases, as lines of its Activité (« Payé 37,90 € · Monoprix »). Nothing when there are none. */
@Composable
fun AgentPurchasesSection(agentId: String) {
    val payments = testPayments()
    val receipts by produceState(emptyList<Receipt>(), payments, agentId) { value = withContext(Dispatchers.IO) { payments.receipts(agentId).take(20) } }
    if (receipts.isEmpty()) return
    // 0.2.2 polish A1: « Hier », « mardi », « 31 oct. » — never « 31/10/2026 ».
    val timeWords = com.jarves.mh.ui.design.relativeWords()
    val clockNow = LocalAgentClock.current
    InsetGroupedSection(header = stringResource(R.string.v020_pay_purchases), modifier = Modifier.padding(top = 12.dp).testTag("v020-purchases")) {
        receipts.forEachIndexed { i, r ->
            InsetGroupedRow(
                title = stringResource(R.string.v020_pay_receipt, TestPayments.format(r.amountCents, r.currency), r.merchant.ifBlank { r.title }),
                value = com.jarves.mh.ui.design.RelativeTime.format(r.at, clockNow(), timeWords),
                leading = { Icon(OutlawIcons.CheckCircle, null, tint = OutlawTheme.colors.textSecondary, modifier = Modifier.size(16.dp)) },
                divider = i < receipts.lastIndex,
            )
        }
    }
}

/** L1: the agent's monthly budget for test purchases (Aucun / 50 / 150 / 300 €), shown once a test card is in the Coffre. */
@Composable
fun AgentBudgetSection(agentId: String) {
    val payments = testPayments()
    var version by remember { mutableIntStateOf(0) }
    val info by produceState<Triple<TestCardInfo?, Long, Long>?>(null, payments, agentId, version) {
        value = withContext(Dispatchers.IO) { Triple(payments.card(), payments.budgetCents(agentId), payments.spentThisMonth(agentId)) }
    }
    val (card, budget, spent) = info ?: return
    if (card == null) return
    val scope = rememberCoroutineScope()
    InsetGroupedSection(header = stringResource(R.string.v020_pay_budget), modifier = Modifier.testTag("v020-budget")) {
        InsetGroupedRow(title = stringResource(R.string.v020_pay_spent), value = TestPayments.format(spent), divider = true)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0L, 10_000L, 30_000L).forEach { cents ->
                val selected = budget == cents
                androidx.compose.material3.FilterChip(
                    selected = selected, onClick = { scope.launch { withContext(Dispatchers.IO) { payments.setBudget(agentId, cents) }; version++ } },
                    label = { Text(maxLines = 1, text = if (cents == 0L) stringResource(R.string.v020_pay_none) else TestPayments.formatWhole(cents)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(labelColor = OutlawTheme.colors.textPrimary, selectedLabelColor = OutlawTheme.colors.textPrimary),
                )
            }
        }
    }
}
