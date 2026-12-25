package com.jarves.mh.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.vault.VaultEntryInfo
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.RowIconTile
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.OutlawTheme
import java.text.DateFormat
import java.util.Date

/** The domain a key is filed under (« api.groq.com »), else its label. */
internal fun domainOf(e: VaultEntryInfo): String = e.service.ifBlank { e.label.ifBlank { e.handle.slot } }

/** « Identifiants » (Guest's refs: a list of domains with +): one row per key, its domain, its label, a chevron. */
@Composable
fun VaultIdentifiersSection(entries: List<VaultEntryInfo>, onOpen: (VaultEntryInfo) -> Unit) {
    val c = OutlawTheme.colors
    InsetGroupedSection(header = stringResource(R.string.cb2_vault_ids_header)) {
        if (entries.isEmpty()) InsetGroupedRow(title = stringResource(R.string.mcpx_vault_empty), divider = false)
        entries.sortedBy { domainOf(it) }.forEachIndexed { i, e ->
            InsetGroupedRow(
                title = domainOf(e),
                value = e.label.takeIf { it.isNotBlank() && it != domainOf(e) },
                leading = { RowIconTile(Icons.Outlined.Key, Color.White, IosTileColors.gray(c.isDark)) },
                chevron = true,
                divider = i < entries.lastIndex,
                onClick = { onOpen(e) },
                modifier = Modifier.testTag("vault_id_$i"),
            )
        }
    }
}

/**
 * One key: domain, label, the masked value (« •••• » until the phone's lock shows its last four), when it was saved,
 * « Remplacer » (lock first) and « Supprimer » (confirm). The full value is never displayed.
 */
@Composable
fun VaultDetailScreen(
    entry: VaultEntryInfo,
    lastFour: String?,
    onReveal: () -> Unit,
    onReplace: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    note: String? = null,
) {
    val c = OutlawTheme.colors
    BackHandler(onBack = onBack)
    LargeTitleScaffold(title = domainOf(entry), navigation = { IosBackLink(stringResource(R.string.mcpx_vault_title), onBack = onBack) }, grouped = true) {
        item(key = "key") {
            InsetGroupedSection(header = stringResource(R.string.cb2_vault_key_header)) {
                InsetGroupedRow(title = stringResource(R.string.cb2_vault_domain), trailing = { Text(domainOf(entry), style = IosType.body, color = c.textSecondary) })
                if (entry.label.isNotBlank()) InsetGroupedRow(title = stringResource(R.string.cb2_vault_label), trailing = { Text(entry.label, style = IosType.body, color = c.textSecondary) })
                InsetGroupedRow(
                    title = stringResource(R.string.cb2_field_api_key),
                    trailing = { Text("••••••••" + (lastFour ?: "••••"), style = IosType.body, color = c.textSecondary, modifier = Modifier.testTag("vault_masked")) },
                    below = if (lastFour == null) ({ ButtonRow { CapsuleButton(stringResource(R.string.cb2_vault_reveal), onReveal, Modifier.weight(1f), filled = false) } }) else null,
                )
                if (entry.storedAtMs > 0) InsetGroupedRow(
                    title = stringResource(R.string.cb2_vault_saved),
                    trailing = { Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.storedAtMs)), style = IosType.body, color = c.textSecondary) },
                    divider = false,
                )
            }
        }
        note?.let { n -> item(key = "note") { Text(n, style = IosType.footnote, color = c.danger, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp)) } }
        item(key = "actions") {
            InsetGroupedSection {
                InsetGroupedRow(title = stringResource(R.string.cb2_vault_replace), onClick = onReplace, modifier = Modifier.testTag("vault_replace"))
                InsetGroupedRow(title = stringResource(R.string.cb2_vault_delete), onClick = onDelete, destructive = true, divider = false, modifier = Modifier.testTag("vault_delete"))
            }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

/**
 * The secure entry sheet (Guest's ref « Stockage sécurisé… »: domain + Clé API, Ajouter / Annuler): the key is hidden,
 * pasted with « Coller », handed to the vault on « Ajouter » and never shown again. [fixedDomain] when replacing.
 */
@Composable
fun VaultEntrySheet(
    onSave: (domain: String, key: CharArray) -> Unit,
    onCancel: () -> Unit,
    fixedDomain: String? = null,
    initialDomain: String = "",
    initialKey: String = "",
    /** AUDIT B #25: why the last save failed (the Keystore's own words), or null. */
    error: String? = null,
) {
    val c = OutlawTheme.colors
    BackHandler(onBack = onCancel)
    var domain by remember { mutableStateOf(fixedDomain ?: initialDomain) }
    var key by remember { mutableStateOf(initialKey) }
    LargeTitleScaffold(
        title = stringResource(if (fixedDomain != null) R.string.cb2_vault_replace else R.string.cb2_vault_add),
        navigation = { IosBackLink(stringResource(R.string.cb2_cancel), onBack = onCancel) },
        grouped = true,
    ) {
        item(key = "sheet") {
            InsetGroupedSection(header = stringResource(R.string.cb2_vault_sheet_header)) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (fixedDomain == null) PlainField(domain, { domain = it.trim().lowercase() }, stringResource(R.string.cb2_vault_domain_hint), keyboard = KeyboardType.Uri, tag = "vault_sheet_domain")
                    else Text(fixedDomain, style = IosType.headline, color = c.textPrimary, modifier = Modifier.padding(4.dp))
                    SecureKeyField(key, { key = it }, stringResource(R.string.cb2_field_api_key), tag = "vault_sheet_key")
                    if (error != null) Text(error, style = IosType.footnote, color = c.danger, modifier = Modifier.padding(4.dp).testTag("vault_sheet_error"))
                }
            }
        }
        item(key = "buttons") {
            ButtonRow {
                CapsuleButton(stringResource(R.string.cb2_cancel), onCancel, Modifier.weight(1f).testTag("vault_sheet_cancel"), filled = false)
                CapsuleButton(stringResource(if (fixedDomain != null) R.string.cb2_vault_replace else R.string.cb2_vault_add_button), {
                    onSave(domain.trim(), key.trim().toCharArray()); key = ""
                }, Modifier.weight(1f).testTag("vault_sheet_save"), enabled = key.isNotBlank() && domain.matches(DOMAIN))
            }
        }
    }
}

/** A host name (« api.groq.com », « mcp.heygen.com ») or a short label (« private-key »). */
internal val DOMAIN = Regex("[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?")
