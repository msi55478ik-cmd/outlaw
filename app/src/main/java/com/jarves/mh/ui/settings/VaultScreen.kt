package com.jarves.mh.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import com.jarves.mh.outlaw.vault.VaultEntryInfo
import com.jarves.mh.outlaw.vault.lastFour
import com.jarves.mh.ui.design.TextButton
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.IosBackLink
import kotlinx.coroutines.launch
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/**
 * MCPX-A9: Réglages › Coffre — what the vault holds (label, service, « ••••1234 »), never a value.
 * DR-MCPX MUST-1 (MCPX-A4-f): « Retirer » is a destructive action: danger colour and a confirm naming the key before
 * anything is erased. [confirming] + [confirmInline] render the confirm in place (goldens; production uses a Dialog).
 */
@Composable
fun VaultScreen(
    entries: List<VaultEntryInfo>,
    lastFour: (SecretHandle) -> String?,
    onRemove: (SecretHandle) -> Unit,
    onBack: () -> Unit,
    backLabel: String = stringResource(R.string.mcpx_vault_back),
    confirming: SecretHandle? = null,
    confirmInline: Boolean = false,
    /** 2.0.0-beta2 « Identifiants » (Guest's refs): + adds a key (the secure sheet); null keeps the MCPX-A9 page as it was. */
    onAdd: (() -> Unit)? = null,
    /** 2.0.0-beta2: a row opens its detail page (masked key, Remplacer, Supprimer) instead of an inline « Retirer ». */
    onOpen: ((VaultEntryInfo) -> Unit)? = null,
    /** 0.2.0 lot I1: « Chercher mes clés dans l'Ubuntu » and what it found (null when there is no Ubuntu to search). */
    keyScan: (@Composable () -> Unit)? = null,
    /** 0.2.0 lot L1: « Carte de test » (Stripe test numbers only) and its per-purchase cap. */
    testCard: (@Composable () -> Unit)? = null,
    /** 0.2.0 U3: with these, the Coffre has four parts (Clés · Connexions · Adresses · Cartes); without, one page as before. */
    logins: (@Composable () -> Unit)? = null,
    addresses: (@Composable () -> Unit)? = null,
    initialTab: VaultTab = VaultTab.KEYS,
) {
    val c = OutlawTheme.colors
    val tabbed = logins != null && addresses != null
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initialTab) }
    var asking by remember(confirming) { mutableStateOf(entries.firstOrNull { it.handle == confirming }) }
    Box(Modifier.fillMaxSize()) {
        LargeTitleScaffold(
            title = stringResource(R.string.mcpx_vault_title),
            modifier = Modifier.testTag("vault_screen"),
            navigation = { IosBackLink(backLabel, onBack = onBack) },
            actions = {
                if (onAdd != null) {
                    androidx.compose.material3.IconButton(onClick = onAdd, modifier = Modifier.testTag("vault_add")) {
                        androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Plus, stringResource(R.string.cb2_vault_add), tint = c.textSecondary)
                    }
                }
            },
            grouped = true,
        ) {
            if (tabbed) item(key = "vault-tabs") { VaultTabs(tab, { tab = it }) }
            if (tabbed && tab == VaultTab.LOGINS) item(key = "vault-logins") { logins?.invoke() }
            else if (tabbed && tab == VaultTab.ADDRESSES) item(key = "vault-addresses") { addresses?.invoke() }
            else if (tabbed && tab == VaultTab.CARDS) { if (testCard != null) item(key = "vault-testcard") { testCard() } }
            else if (onOpen != null) {
                item(key = "vault-ids") { com.jarves.mh.ui.connect.VaultIdentifiersSection(entries, onOpen) }
            } else item(key = "vault") {
                InsetGroupedSection(header = stringResource(R.string.mcpx_vault_section)) {
                    if (entries.isEmpty()) InsetGroupedRow(title = stringResource(R.string.mcpx_vault_empty), divider = false)
                    entries.forEachIndexed { i, e ->
                        InsetGroupedRow(
                            title = nameOf(e),
                            value = listOfNotNull(e.service.takeIf { it.isNotBlank() }, lastFour(e.handle)?.let { "••••$it" })
                                .joinToString(com.jarves.mh.ui.design.joinSeparator()).ifEmpty { null },
                            trailing = {
                                TextButton(onClick = { asking = e }, modifier = Modifier.testTag("vault_remove_" + i)) {
                                    Text(stringResource(R.string.mcpx_vault_remove), color = c.danger)
                                }
                            },
                            divider = i < entries.lastIndex,
                        )
                    }
                }
            }
            if (keyScan != null && (!tabbed || tab == VaultTab.KEYS)) item(key = "vault-keyscan") { keyScan() }
            if (testCard != null && !tabbed) item(key = "vault-testcard") { testCard() }
        }
        asking?.let { e ->
            val confirm = @Composable {
                VaultRemoveConfirm(e, onConfirm = { asking = null; onRemove(e.handle) }, onCancel = { asking = null })
            }
            if (confirmInline) {
                // The platform dialog's own scrim (black .32), so the goldens show what the phone shows behind the Dialog.
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)).padding(24.dp), contentAlignment = Alignment.Center) { confirm() }
            } else {
                androidx.compose.ui.window.Dialog(onDismissRequest = { asking = null }) { confirm() }
            }
        }
    }
}

private fun nameOf(e: VaultEntryInfo) = e.label.ifBlank { e.service.ifBlank { e.handle.ref } }

/** 0.2.0 U3: namespaces shown in their own part of the Coffre, never as rows of keys. */
internal val VAULT_OWN_PARTS = setOf(
    com.jarves.mh.outlaw.vault.TestPayments.NS, com.jarves.mh.outlaw.vault.SiteLoginStore.NAMESPACE, com.jarves.mh.outlaw.vault.AddressBook.NS,
)

/** The confirm: names the key (and its service), Annuler first, « Retirer » in the danger colour. */
@Composable
fun VaultRemoveConfirm(entry: VaultEntryInfo, onConfirm: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val name = listOfNotNull(entry.service.takeIf { it.isNotBlank() }, nameOf(entry).takeIf { it != entry.service }).joinToString(com.jarves.mh.ui.design.joinSeparator())
    Column(
        modifier
            .widthIn(max = 420.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(OutlawTheme.radius.lg))
            .background(c.surfaceRaised)
            .padding(20.dp)
            .testTag("vault_remove_confirm"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.mcpx_vault_remove_confirm_title, name), style = OutlawType.titleMedium, color = c.textPrimary)
        Text(stringResource(R.string.mcpx_vault_remove_confirm_body), style = OutlawType.bodyMedium, color = c.textSecondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("vault_remove_cancel")) { Text(stringResource(R.string.mcpx_vault_card_cancel), color = c.textPrimary) }
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("vault_remove_ok")) { Text(stringResource(R.string.mcpx_vault_remove), color = c.danger) }
        }
    }
}

/**
 * The live page: reads the vault; 2.0.0-beta2 « Identifiants »: + opens the secure entry sheet, a row opens the key's
 * page (masked, last four after the phone's lock, Remplacer after the lock, Supprimer after a confirm).
 */
@Composable
fun VaultRoute(vault: SecretVault, onBack: () -> Unit, io: kotlin.coroutines.CoroutineContext = kotlinx.coroutines.Dispatchers.IO) {
    // SEC12 (RV-MCPX S-8): FLAG_SECURE while the Coffre is on screen (no screenshot, no recents thumbnail), and the
    // « ••••1234 » endings — a Keystore decrypt each — are read off the main thread, never during composition.
    com.jarves.mh.ui.approval.SecureWindow()
    val context = androidx.compose.ui.platform.LocalContext.current
    // The index too is read on [io] (beta2): nothing of the Coffre touches the main thread, and the list decrypts nothing.
    var entries by remember { mutableStateOf<List<VaultEntryInfo>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(vault) { entries = kotlinx.coroutines.withContext(io) { vault.list() } }
    var openRef by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) } // "" = add, ref = replace
    var revealed by remember { mutableStateOf<Pair<SecretHandle, String?>?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<VaultEntryInfo?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    val saveFailed = stringResource(R.string.f3_vault_save_failed)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val authTitle = stringResource(R.string.cb2_auth_title)
    val authCancel = stringResource(R.string.cb2_cancel)
    val noLock = stringResource(R.string.cb2_auth_no_lock)
    val authFailed = stringResource(R.string.cb2_auth_failed)
    fun reload() { scope.launch { entries = kotlinx.coroutines.withContext(io) { vault.list() } } }
    // 0.2.0 U3/U4: addresses (decrypted off the main thread) and the CSV import (read once from the stream, then deleted).
    var addresses by remember { mutableStateOf<List<com.jarves.mh.outlaw.vault.SavedAddress>>(emptyList()) }
    fun reloadAddresses() { scope.launch { addresses = kotlinx.coroutines.withContext(io) { com.jarves.mh.outlaw.vault.AddressBook(vault).all() } } }
    androidx.compose.runtime.LaunchedEffect(vault) { reloadAddresses() }
    var imported by remember { mutableStateOf<Int?>(null) }
    val csvPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            imported = kotlinx.coroutines.withContext(io) {
                runCatching {
                    val input = context.contentResolver.openInputStream(uri) ?: return@runCatching 0
                    com.jarves.mh.outlaw.vault.PasswordCsv.import(input, com.jarves.mh.outlaw.vault.SiteLoginStore(vault)) {
                        android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
                    }
                }.getOrDefault(0)
            }
            entries = kotlinx.coroutines.withContext(io) { vault.list() }
        }
    }
    fun unlock(then: () -> Unit) {
        com.jarves.mh.ui.connect.DeviceAuth.authenticate(context, authTitle, null, authCancel) { r ->
            when (r) {
                com.jarves.mh.ui.connect.DeviceAuth.Result.OK -> { note = null; then() }
                com.jarves.mh.ui.connect.DeviceAuth.Result.NO_LOCK -> note = noLock
                com.jarves.mh.ui.connect.DeviceAuth.Result.FAILED -> note = authFailed
                com.jarves.mh.ui.connect.DeviceAuth.Result.CANCELLED -> Unit
            }
        }
    }
    // 0.2.0 lot I1: the Ubuntu the key search reads (only when it is installed); the search runs on the person's tap only.
    val rootfs = remember(context) { runCatching { com.jarves.mh.runtime.RuntimeInstaller(context).rootfsDir() }.getOrNull()?.takeIf { java.io.File(it, "root").isDirectory } }
    var keyScanState by remember { mutableStateOf<KeyScanUi>(KeyScanUi.Idle) }
    val open = entries.firstOrNull { it.handle.ref == openRef }
    val sheetFor = sheet
    when {
        sheetFor != null -> {
            val replacing = entries.firstOrNull { it.handle.ref == sheetFor }
            com.jarves.mh.ui.connect.VaultEntrySheet(
                fixedDomain = replacing?.let { com.jarves.mh.ui.connect.domainOf(it) },
                onCancel = { sheet = null; saveError = null },
                error = saveError,
                onSave = { domain, key ->
                    scope.launch {
                        // AUDIT B #25: a Keystore failure (locked or invalidated key) is said on the sheet, which stays open.
                        val stored = kotlinx.coroutines.withContext(io) {
                            runCatching {
                                if (replacing != null) vault.store(replacing.handle.namespace, replacing.handle.slot, replacing.label, key, replacing.service)
                                else vault.store(com.jarves.mh.outlaw.connect.CoffreKeys.NS, domain, domain, key, domain)
                            }
                        }
                        stored.onSuccess { revealed = null; sheet = null; saveError = null; reload() }
                            .onFailure { e -> saveError = vaultSaveError(saveFailed, e) }
                    }
                },
            )
        }
        open != null -> com.jarves.mh.ui.connect.VaultDetailScreen(
            entry = open,
            lastFour = revealed?.takeIf { it.first == open.handle }?.second,
            onReveal = { unlock { scope.launch { val f = kotlinx.coroutines.withContext(io) { runCatching { vault.lastFour(open.handle) }.getOrNull() }; revealed = open.handle to f } } },
            onReplace = { unlock { sheet = open.handle.ref } },
            onDelete = { deleting = open },
            onBack = { openRef = null; revealed = null; note = null },
            note = note,
        )
        else -> {
            BackHandler(onBack = onBack)
            VaultScreen(
                // L1: the test card has its own section; its number is never a row of keys.
                entries = entries.filter { it.handle.namespace !in VAULT_OWN_PARTS },
                // 0.2.0 U2/U3/U4: sign-ins and addresses have their own parts.
                logins = {
                    VaultLoginsSection(
                        logins = entries.filter { it.handle.namespace == com.jarves.mh.outlaw.vault.SiteLoginStore.NAMESPACE }.map { com.jarves.mh.outlaw.vault.SiteLogin(it.handle.slot, it.label) },
                        onRemove = { site -> scope.launch { entries = kotlinx.coroutines.withContext(io) { com.jarves.mh.outlaw.vault.SiteLoginStore(vault).remove(site); vault.list() } } },
                        onImport = { csvPicker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/octet-stream")) },
                        imported = imported,
                    )
                },
                addresses = {
                    VaultAddressesSection(
                        addresses = addresses,
                        onSave = { a -> scope.launch { kotlinx.coroutines.withContext(io) { com.jarves.mh.outlaw.vault.AddressBook(vault).save(a) }; reloadAddresses() } },
                        onRemove = { n -> scope.launch { kotlinx.coroutines.withContext(io) { com.jarves.mh.outlaw.vault.AddressBook(vault).remove(n) }; reloadAddresses() } },
                    )
                },
                lastFour = { null },
                onRemove = { h -> scope.launch { entries = kotlinx.coroutines.withContext(io) { vault.remove(h); vault.list() } } },
                onBack = onBack,
                onAdd = { sheet = "" },
                onOpen = { openRef = it.handle.ref },
                testCard = { TestCardSection(remember(context) { com.jarves.mh.outlaw.vault.TestPayments.forApp(context) }) },
                keyScan = rootfs?.let { fs ->
                    {
                        KeyScanSection(
                            state = keyScanState,
                            onSearch = {
                                keyScanState = KeyScanUi.Searching
                                scope.launch { keyScanState = KeyScanUi.Done(kotlinx.coroutines.withContext(io) { com.jarves.mh.outlaw.connect.KeyScan.scan(fs) }) }
                            },
                            onStore = { i ->
                                val done = keyScanState as? KeyScanUi.Done
                                val found = done?.found?.getOrNull(i)
                                if (done != null && found != null) scope.launch {
                                    // The value is read again from its file only now, and goes straight to the Coffre.
                                    val ok = kotlinx.coroutines.withContext(io) {
                                        runCatching {
                                            val v = com.jarves.mh.outlaw.connect.KeyScan.valueOf(fs, found) ?: return@runCatching false
                                            try { vault.store(com.jarves.mh.outlaw.connect.CoffreKeys.NS, found.domain, found.domain, v, found.domain) } finally { v.fill('\u0000') }
                                            true
                                        }.getOrDefault(false)
                                    }
                                    if (ok) { keyScanState = done.copy(stored = done.stored + i); reload() }
                                }
                            },
                        )
                    }
                },
            )
        }
    }
    deleting?.let { e ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { deleting = null }) {
            VaultRemoveConfirm(e, onConfirm = {
                deleting = null
                scope.launch { entries = kotlinx.coroutines.withContext(io) { vault.remove(e.handle); vault.list() }; openRef = null; revealed = null }
            }, onCancel = { deleting = null })
        }
    }
}

/** AUDIT B #25: « Échec de l’enregistrement : <the Keystore's reason> » (never the key: an exception carries none). */
internal fun vaultSaveError(prefix: String, e: Throwable): String =
    prefix + " : " + (e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
