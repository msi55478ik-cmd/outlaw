package com.jarves.mh.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.vault.TestCardInfo
import com.jarves.mh.outlaw.vault.TestCards
import com.jarves.mh.outlaw.vault.TestPayments
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val TEST_CARD_SECTION_TAG = "v020-test-card"
const val TEST_CARD_FIELD_TAG = "v020-test-card-field"
const val TEST_CARD_ADD_TAG = "v020-test-card-add"

/**
 * 0.2.0 lot L1 « Carte » in the Coffre — test mode only: one Stripe test number (anything else refused with « Mode test »),
 * shown as « Visa •••• 4242 », a per-purchase cap, « Retirer ». The number goes to the Coffre, never to the screen again.
 */
@Composable
fun TestCardSection(payments: TestPayments) {
    val c = OutlawTheme.colors
    var version by remember { mutableIntStateOf(0) }
    val state by produceState<Pair<TestCardInfo?, Long>?>(null, payments, version) { value = withContext(Dispatchers.IO) { payments.card() to payments.capCents } }
    val scope = rememberCoroutineScope()
    var number by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    val (card, cap) = state ?: return
    Column(Modifier.padding(top = 12.dp).testTag(TEST_CARD_SECTION_TAG)) {
        InsetGroupedSection(header = stringResource(R.string.v020_card_title)) {
            if (card != null) {
                InsetGroupedRow(
                    title = stringResource(R.string.v020_pay_card_short, card.brand, card.last4),
                    value = stringResource(R.string.v020_card_test_mode),
                    leading = { Icon(OutlawIcons.ShieldCheck, null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) },
                )
                InsetGroupedRow(title = stringResource(R.string.v020_card_cap), value = if (cap > 0) TestPayments.format(cap) else stringResource(R.string.v020_pay_none), divider = true)
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0L, 5_000L, 10_000L).forEach { cents ->
                        androidx.compose.material3.FilterChip(
                            selected = cap == cents,
                            onClick = { scope.launch { withContext(Dispatchers.IO) { payments.capCents = cents }; version++ } },
                            label = { Text(maxLines = 1, text = if (cents == 0L) stringResource(R.string.v020_pay_none) else TestPayments.formatWhole(cents)) },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(labelColor = OutlawTheme.colors.textPrimary, selectedLabelColor = OutlawTheme.colors.textPrimary),
                        )
                    }
                }
                InsetGroupedRow(
                    title = stringResource(R.string.v020_card_remove), destructive = true, divider = false,
                    onClick = { scope.launch { withContext(Dispatchers.IO) { payments.removeCard() }; version++ } },
                )
            } else {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = number, onValueChange = { number = it.filter { ch -> ch.isDigit() || ch == ' ' }.take(23); error = null }, singleLine = true,
                        label = { Text(stringResource(R.string.v020_card_number)) },
                        isError = error != null,
                        supportingText = error?.let { e -> { Text(stringResource(e)) } },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().testTag(TEST_CARD_FIELD_TAG),
                    )
                    TextButton(
                        enabled = number.isNotBlank(),
                        onClick = {
                            scope.launch {
                                when (withContext(Dispatchers.IO) { payments.addCard(number) }) {
                                    is TestCards.Check.Ok -> { number = ""; version++ }
                                    TestCards.Check.NotTest -> error = R.string.v020_card_not_test
                                    TestCards.Check.Invalid -> error = R.string.v020_card_invalid
                                }
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag(TEST_CARD_ADD_TAG),
                    ) { Text(stringResource(R.string.v020_card_add), color = c.textPrimary, style = MaterialTheme.typography.labelLarge) }
                }
            }
        }
    }
}
