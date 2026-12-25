package com.jarves.mh.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.vault.AddressBook
import com.jarves.mh.outlaw.vault.SavedAddress
import com.jarves.mh.outlaw.vault.SiteLogin
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.SegmentedControl
import com.jarves.mh.ui.theme.OutlawTheme

/** OUTLAW 0.2.0 U3: the Coffre's four parts. */
enum class VaultTab { KEYS, LOGINS, ADDRESSES, CARDS }

const val VAULT_TABS_TAG = "v020-vault-tabs"
const val VAULT_LOGINS_TAG = "v020-vault-logins"
const val VAULT_IMPORT_TAG = "v020-vault-import"
const val VAULT_ADDRESSES_TAG = "v020-vault-addresses"
const val VAULT_CITY_TAG = "v020-vault-city"

@Composable
fun VaultTabs(selected: VaultTab, onSelect: (VaultTab) -> Unit, modifier: Modifier = Modifier) {
    SegmentedControl(
        options = listOf(
            stringResource(R.string.v020_vault_keys), stringResource(R.string.v020_vault_logins_tab),
            stringResource(R.string.v020_vault_addresses), stringResource(R.string.v020_vault_cards),
        ),
        selectedIndex = selected.ordinal,
        onSelect = { onSelect(VaultTab.entries[it]) },
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag(VAULT_TABS_TAG),
    )
}

/** U2/U4: the saved sign-ins (site, user name — never the password), « Retirer », and « Importer un fichier CSV ». */
@Composable
fun VaultLoginsSection(logins: List<SiteLogin>, onRemove: (String) -> Unit, onImport: () -> Unit, imported: Int? = null) {
    val c = OutlawTheme.colors
    Column(Modifier.testTag(VAULT_LOGINS_TAG)) {
        InsetGroupedSection(header = stringResource(R.string.v020_vault_logins)) {
            if (logins.isEmpty()) InsetGroupedRow(title = stringResource(R.string.v020_vault_logins_empty), divider = false)
            logins.forEachIndexed { i, l ->
                InsetGroupedRow(
                    title = l.site, value = l.user.ifBlank { null },
                    trailing = { RemoveTwice(l.site, onRemove) },
                    divider = i < logins.lastIndex,
                )
            }
        }
        InsetGroupedSection(header = null) {
            InsetGroupedRow(
                title = stringResource(R.string.v020_vault_import), divider = false, chevron = true,
                below = { Text(stringResource(R.string.v020_vault_import_note), style = com.jarves.mh.ui.design.ios.IosType.footnote, color = c.textSecondary) },
                modifier = Modifier.testTag(VAULT_IMPORT_TAG), onClick = onImport,
            )
        }
        imported?.let { Text(pluralStringResourceSafe(it), style = com.jarves.mh.ui.design.ios.IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(horizontal = 32.dp)) }
    }
}

@Composable
private fun pluralStringResourceSafe(n: Int): String = androidx.compose.ui.res.pluralStringResource(R.plurals.v020_vault_imported, n, n)

/** U3: saved addresses, and a small form — a postal code the app knows proposes its city, a known street is proposed. */
@Composable
fun VaultAddressesSection(addresses: List<SavedAddress>, onSave: (SavedAddress) -> Unit, onRemove: (String) -> Unit) {
    val c = OutlawTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    var street by rememberSaveable { mutableStateOf("") }
    var postal by rememberSaveable { mutableStateOf("") }
    var city by rememberSaveable { mutableStateOf("") }
    val proposedCity = remember(postal) { AddressBook.cityOf(postal) }
    val streets = remember(street, addresses) { AddressBook.streetsLike(street, addresses) }
    Column(Modifier.testTag(VAULT_ADDRESSES_TAG)) {
        InsetGroupedSection(header = stringResource(R.string.v020_vault_addresses)) {
            if (addresses.isEmpty()) InsetGroupedRow(title = stringResource(R.string.v020_vault_addresses_empty), divider = false)
            addresses.forEachIndexed { i, a ->
                InsetGroupedRow(
                    title = a.name, below = { Text(a.oneLine(), style = com.jarves.mh.ui.design.ios.IosType.footnote, color = c.textSecondary) },
                    trailing = { RemoveTwice(a.name, onRemove) },
                    divider = i < addresses.lastIndex,
                )
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text(stringResource(R.string.v020_addr_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(street, { street = it.take(120) }, label = { Text(stringResource(R.string.v020_addr_street)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            streets.forEach { s -> TextButton(onClick = { street = s }) { Text(s, color = c.accent) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(postal, { postal = it.filter(Char::isDigit).take(5) }, label = { Text(stringResource(R.string.v020_addr_postal)) }, singleLine = true, modifier = Modifier.weight(0.4f))
                OutlinedTextField(city, { city = it.take(60) }, label = { Text(stringResource(R.string.v020_addr_city)) }, singleLine = true, modifier = Modifier.weight(0.6f))
            }
            if (proposedCity != null && !proposedCity.equals(city, true)) {
                TextButton(onClick = { city = proposedCity }, modifier = Modifier.testTag(VAULT_CITY_TAG)) { Text(stringResource(R.string.v020_addr_city_is, proposedCity), color = c.accent) }
            }
            val ok = name.isNotBlank() && street.isNotBlank() && postal.length == 5 && city.isNotBlank()
            TextButton(
                onClick = { onSave(SavedAddress(name.trim(), street.trim(), postal, city.trim())); name = ""; street = ""; postal = ""; city = "" },
                enabled = ok, modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.v020_addr_save), color = if (ok) c.accent else c.textTertiary) }
        }
    }
}

const val VAULT_REMOVE_TAG = "v020-vault-remove-"

/**
 * Gauntlet R1 (design S6): a saved sign-in or address is removed in two taps — « Retirer », then « Retirer pour de bon »
 * (a stored password cannot be taken back).
 */
@Composable
private fun RemoveTwice(key: String, onRemove: (String) -> Unit) {
    val c = OutlawTheme.colors
    var armed by remember(key) { mutableStateOf(false) }
    TextButton(onClick = { if (armed) { armed = false; onRemove(key) } else armed = true }, modifier = Modifier.testTag(VAULT_REMOVE_TAG + key)) {
        Text(
            stringResource(if (armed) R.string.v020_vault_remove_sure else R.string.mcpx_vault_remove),
            color = c.danger,
            fontWeight = if (armed) androidx.compose.ui.text.font.FontWeight.W600 else null,
        )
    }
}
