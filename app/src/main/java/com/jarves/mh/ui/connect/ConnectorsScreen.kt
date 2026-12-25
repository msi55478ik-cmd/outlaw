package com.jarves.mh.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.SegmentedButton
import com.jarves.mh.outlaw.connect.ConnectCatalog
import com.jarves.mh.outlaw.connect.PluginGuide
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.ConnectorCategory
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.ConnectorStatus
import com.jarves.mh.outlaw.connect.MailAccount
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.OutlawTheme

/** What the « Connecteurs » list shows (immutable; built by [ConnectorsRoute] off the main thread). */
data class ConnectorsUi(
    val statuses: Map<ConnectorId, ConnectorStatus> = emptyMap(),
    val mailAccounts: List<MailAccount> = emptyList(),
    /** User MCP servers added here or in Réglages › Serveurs MCP (name → connected). */
    val mcpServers: List<Pair<String, Boolean>> = emptyList(),
    /** « Connecteur personnalisé »: services linked with a secure card (any HTTPS host + key). */
    val custom: List<com.jarves.mh.outlaw.connect.CustomConnector> = emptyList(),
    /** v22-mcp: the remote MCP servers (catalog + the person's OAuth servers) with their state. */
    val remotes: List<ConnectCatalog.Remote> = emptyList(),
    /** v22-mcp: the person's own servers that failed (name → reason), shown as « Erreur ». */
    val mcpErrors: Map<String, String> = emptyMap(),
    /** v22-mcp: a URL typed in the search whose server has no OAuth — prefilled in « Ajouter un serveur MCP » (key). */
    val draftMcpUrl: String? = null,
    /** v22-mcp: Blender and Godot (registered by their lanes through [LocalApps]). */
    val localApps: List<ConnectCatalog.LocalApp> = emptyList(),
    /** 0.2.0 lot I2: connectors whose app is on the phone and that are not connected yet (« Suggérés »). */
    val suggested: List<ConnectorId> = emptyList(),
) {
    fun connected(id: ConnectorId): Boolean = when (id) {
        ConnectorId.MAIL -> mailAccounts.isNotEmpty()
        ConnectorId.MCP_SERVER -> mcpServers.any { it.first != COMPOSIO_SERVER }
        ConnectorId.COMPOSIO -> mcpServers.any { it.first == COMPOSIO_SERVER }
        else -> statuses[id]?.connected == true
    }

    companion object { const val COMPOSIO_SERVER = "composio" }
}

internal fun categoryTitle(c: ConnectorCategory): Int = when (c) {
    ConnectorCategory.PRODUCTIVITY -> R.string.cb2_cat_productivity
    ConnectorCategory.DEV -> R.string.cb2_cat_dev
    ConnectorCategory.SOCIAL -> R.string.cb2_cat_social
    ConnectorCategory.AI -> R.string.cb2_cat_ai
    ConnectorCategory.STORAGE -> R.string.cb2_cat_storage
}

internal fun connectorName(id: ConnectorId): Int = when (id) {
    ConnectorId.MAIL -> R.string.cb2_name_mail
    ConnectorId.MCP_SERVER -> R.string.cb2_name_mcp
    ConnectorId.OPENAI_COMPATIBLE -> R.string.cb2_name_openai_compatible
    else -> 0
}

@Composable
internal fun connectorTitle(id: ConnectorId): String = connectorName(id).takeIf { it != 0 }?.let { stringResource(it) } ?: id.brand


/**
 * v22-mcp (root decisions, 26 oct.; layout study « Connecteurs »): the one page for MCP and connectors — a search field,
 * the category chips, rows icon + name + « Connecter » or
 * « Connecté » (« Erreur » for a server that failed, the reason on tap), then « Ajouter une URL ». No intro, no footers,
 * no « Bientôt » rows, no built-in tools (always on, never listed).
 */
/** 0.2.0 lot I2: the « Suggérés » shelf. */
const val CONNECT_SUGGESTED_TAG = "v020-connect-suggested"

@Composable
fun ConnectorsScreen(
    ui: ConnectorsUi,
    onOpen: (ConnectorId) -> Unit,
    onBack: (() -> Unit)?,
    backLabel: String = stringResource(R.string.cb2_back_settings),
    onOpenCustom: (() -> Unit)? = null,
    onRemoteConnect: (ConnectCatalog.Remote) -> Unit = {},
    onRemoteDisconnect: (ConnectCatalog.Remote) -> Unit = {},
    onCustomUrl: (String) -> Unit = {},
    onOpenOwn: (String) -> Unit = { onOpen(ConnectorId.MCP_SERVER) },
    onLocalApp: (String) -> Unit = {},
    /** 0.2.2 B3: a built-in plugin's page (web, weather, maps): its description and prompts to try. */
    onOpenBuiltin: (String) -> Unit = {},
    /** F2: the open project's name when Connecteurs was opened from its workspace menu: one row to its own MCP servers. */
    projectServers: String? = null,
    onProjectServers: () -> Unit = {},
    initialQuery: String = "",
    initialChip: ConnectCatalog.Chip = ConnectCatalog.Chip.All,
    initialAddUrl: Boolean = false,
) {
    if (onBack != null) BackHandler(onBack = onBack)
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var chip by remember { mutableStateOf(initialChip) }
    var menu by remember { mutableStateOf<ConnectCatalog.Remote?>(null) }
    var ownMenu by remember { mutableStateOf<String?>(null) }
    var addUrl by rememberSaveable { mutableStateOf(initialAddUrl) }
    val api = ConnectCatalog.apiRows(ui::connected)
    val titles = api.associateWith { connectorTitle(it) }
    val items = ConnectCatalog.items(
        api = api,
        apiConnected = ui::connected,
        apiTitle = { titles[it] ?: it.brand },
        remotes = ui.remotes,
        own = ui.mcpServers.filter { it.first != ConnectorsUi.COMPOSIO_SERVER },
        ownErrors = ui.mcpErrors.keys,
        custom = ui.custom.map { it.name },
        local = ui.localApps,
        customVerified = ui.custom.filter { it.verifiedAt > 0 }.map { it.name }.toSet(),
    )
    val searching = query.isNotBlank()
    val url = if (searching) ConnectCatalog.customUrl(query)?.takeIf { u -> ui.remotes.none { r -> com.jarves.mh.outlaw.tool.builtin.RemotePresets.all.firstOrNull { it.id == r.id }?.url == u } } else null
    val shown = if (searching) ConnectCatalog.searchItems(query, items) else ConnectCatalog.filter(items, chip)
    val remotesById = ui.remotes.associateBy { it.id }
    val builtinTitles = PluginGuide.Builtin.entries.associateWith { stringResource(it.title) }
    val builtins = PluginGuide.Builtin.entries.let { all ->
        if (searching) all.filter { b -> builtinTitles[b].orEmpty().contains(query.trim(), ignoreCase = true) } else all
    }
    val showBuiltins = builtins.isNotEmpty() && (searching || chip == ConnectCatalog.Chip.All || chip == ConnectCatalog.Chip.Connected)

    @Composable
    fun ItemRow(it: ConnectCatalog.Item, divider: Boolean) {
        when (it.kind) {
            ConnectCatalog.Kind.API -> ConnectorId.of(it.key)?.let { id -> ApiRow(id, ui, divider, onOpen) }
            ConnectCatalog.Kind.REMOTE -> remotesById[it.key]?.let { r ->
                RemoteRow(r, divider) { if (r.state == ConnectCatalog.RemoteState.OFF) onRemoteConnect(r) else menu = r }
            }
            ConnectCatalog.Kind.OWN -> InsetGroupedRow(
                title = it.title,
                leading = { ConnectorTile(ConnectorId.MCP_SERVER) },
                trailing = { if (it.error || it.connected) StatusWord(error = it.error) },
                divider = divider,
                onClick = { if (it.error) ownMenu = it.key else onOpenOwn(it.key) },
                modifier = Modifier.testTag("mcp_own_" + it.key),
            )
            ConnectCatalog.Kind.CUSTOM -> InsetGroupedRow(
                title = it.title,
                leading = { CustomConnectorTile() },
                // F2 (audit B #11): « Connecté » only after a test reached the service, else « Clé enregistrée ».
                trailing = { if (it.connected) StatusWord(error = false) else PendingWord(R.string.mcp1_key_set) },
                divider = divider,
                onClick = { onOpenCustom?.invoke() },
                modifier = Modifier.testTag("connector_custom_" + it.key),
            )
            ConnectCatalog.Kind.LOCAL -> InsetGroupedRow(
                title = it.title,
                leading = { RemoteTile(it.key, it.title) },
                trailing = {
                    // F2: the built-in tools have nothing to install (no « Installé » / « Installer »), and an engine whose
                    // state is still being checked shows neither (critic S4).
                    if (it.key == LocalApps.BUILTIN || ui.localApps.any { a -> a.id == it.key && a.checking }) Unit
                    else if (it.connected) Text(stringResource(R.string.installed), style = IosType.body, color = OutlawTheme.colors.textSecondary, maxLines = 1)
                    else Pill(stringResource(R.string.install), filled = true)
                },
                divider = divider,
                onClick = { onLocalApp(it.key) },
                modifier = Modifier.testTag("local_" + it.key),
            )
        }
    }

    LargeTitleScaffold(
        title = stringResource(R.string.cb2_connectors_title),
        navigation = onBack?.let { b -> { IosBackLink(backLabel, onBack = b) } },
        grouped = true,
    ) {
        item(key = "search") { ConnectSearchField(query, { query = it }) }
        // 0.2.2 B3 (Hark « Disponible / Connectés »): two segments instead of the shelf chips; « Disponible » is the whole
        // catalogue (a connected row says so), « Connectés » only what is on — the built-in plugins included.
        if (!searching) item(key = "chips") { ConnectChips(chip) { chip = it } }
        if (url != null) item(key = "url") {
            InsetGroupedSection {
                InsetGroupedRow(
                    title = url,
                    leading = { ConnectorTile(ConnectorId.MCP_SERVER) },
                    trailing = { Pill(stringResource(R.string.cb2_connect), filled = true) },
                    divider = false,
                    onClick = { onCustomUrl(url) },
                    modifier = Modifier.testTag("connect_custom_url"),
                )
            }
        }
        if (shown.isEmpty() && url == null) {
            if (!showBuiltins) item(key = "empty") { ConnectEmpty() }
        } else if (chip == ConnectCatalog.Chip.All && !searching) {
            // 0.2.0 lot I2: « Suggérés » first — the apps the person already has on the phone.
            val suggested = ui.suggested.filter { !ui.connected(it) }
            if (suggested.isNotEmpty()) item(key = "shelf-suggested") {
                InsetGroupedSection(header = stringResource(R.string.v020_connectors_suggested), modifier = Modifier.testTag(CONNECT_SUGGESTED_TAG)) {
                    suggested.forEachIndexed { i, id -> ApiRow(id, ui, i < suggested.lastIndex, onOpen) }
                }
            }
            // « Tout »: one section per shelf, in the chips' order (a suggested connector is not listed a second time).
            val rest = shown.filterNot { it.kind == ConnectCatalog.Kind.API && ConnectorId.of(it.key) in suggested }
            ConnectCatalog.shelves(rest).forEach { shelf ->
                val rows = rest.filter { it.shelf == shelf }
                item(key = "shelf-" + shelf.name) {
                    InsetGroupedSection(header = stringResource(shelfTitle(shelf))) {
                        rows.forEachIndexed { i, it -> ItemRow(it, divider = i < rows.lastIndex) }
                    }
                }
            }
        } else if (shown.isNotEmpty()) {
            item(key = "rows") {
                InsetGroupedSection {
                    shown.forEachIndexed { i, it -> ItemRow(it, divider = i < shown.lastIndex) }
                }
            }
        }
        if (showBuiltins) item(key = "builtins") {
            InsetGroupedSection(header = stringResource(R.string.b3p_sec_web)) {
                builtins.forEachIndexed { i, b -> BuiltinRow(b, divider = i < builtins.lastIndex) { onOpenBuiltin(b.key) } }
            }
        }
        // F2 (beta 3 dropped it): a project's own servers (.outlaw/mcp.json) are edited in that project's list again.
        if (projectServers != null && !searching) item(key = "project-mcp") {
            InsetGroupedSection {
                InsetGroupedRow(
                    title = stringResource(R.string.ideas_loaded_mcp),
                    value = projectServers.takeIf { it.isNotBlank() },
                    leading = { ConnectorTile(ConnectorId.MCP_SERVER) },
                    chevron = true,
                    divider = false,
                    onClick = onProjectServers,
                    modifier = Modifier.testTag(PROJECT_MCP_TAG),
                )
            }
        }
        item(key = "add-url") {
            InsetGroupedSection {
                InsetGroupedRow(
                    title = stringResource(R.string.v22mcp_add_url),
                    leading = { AddUrlTile() },
                    divider = false,
                    onClick = { addUrl = true },
                    modifier = Modifier.testTag(CONNECT_ADD_URL_TAG),
                )
            }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
    menu?.let { r ->
        RemoteMenu(
            r,
            onConnect = { menu = null; onRemoteConnect(r) },
            onDisconnect = { menu = null; onRemoteDisconnect(r) },
            onDismiss = { menu = null },
        )
    }
    ownMenu?.let { name ->
        OwnErrorDialog(name, ui.mcpErrors[name].orEmpty(), onOpen = { ownMenu = null; onOpenOwn(name) }, onDismiss = { ownMenu = null })
    }
    if (addUrl) AddUrlDialog(onAdd = { u -> addUrl = false; onCustomUrl(u) }, onDismiss = { addUrl = false })
}

const val CONNECT_ADD_URL_TAG = "connect_add_url"

internal fun shelfTitle(s: ConnectCatalog.Shelf): Int = when (s) {
    ConnectCatalog.Shelf.DEV -> R.string.cb2_cat_dev
    ConnectCatalog.Shelf.PRODUCTIVITY -> R.string.cb2_cat_productivity
    ConnectCatalog.Shelf.SOCIAL -> R.string.cb2_cat_social
    ConnectCatalog.Shelf.AI -> R.string.cb2_cat_ai
    ConnectCatalog.Shelf.CREATIVE -> R.string.v22mcp_shelf_creative
    ConnectCatalog.Shelf.COMMERCE -> R.string.v22mcp_shelf_commerce
    ConnectCatalog.Shelf.STORAGE -> R.string.cb2_cat_storage
}

/** F2: Connecteurs' row to the open project's own MCP servers. */
const val PROJECT_MCP_TAG = "connectors_project_mcp"


/** The chips under the search: « Tout », « Connectés », then each shelf that has rows. Scrolls sideways; RTL mirrors. */
/**
 * 0.2.2 B3 — « Disponible / Connectés », a Material 3 segmented button (Hark's connectors page): emerald when selected,
 * 48 dp, one line per label (it wraps at large text instead of being cut).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ConnectChips(selected: ConnectCatalog.Chip, onSelect: (ConnectCatalog.Chip) -> Unit) {
    val c = OutlawTheme.colors
    val tabs = listOf(ConnectCatalog.Chip.All to R.string.b3p_tab_available, ConnectCatalog.Chip.Connected to R.string.b3p_tab_connected)
    androidx.compose.material3.SingleChoiceSegmentedButtonRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag(CONNECT_CHIPS_TAG),
    ) {
        tabs.forEachIndexed { i, (chip, label) ->
            SegmentedButton(
                selected = chip == selected || (i == 0 && selected is ConnectCatalog.Chip.Of),
                onClick = { onSelect(chip) },
                shape = androidx.compose.material3.SegmentedButtonDefaults.itemShape(index = i, count = tabs.size),
                colors = androidx.compose.material3.SegmentedButtonDefaults.colors(
                    activeContainerColor = c.accentContainer,
                    activeContentColor = c.accentText,
                    activeBorderColor = c.accent.copy(alpha = 0.5f),
                    inactiveContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    inactiveContentColor = c.textSecondary,
                    inactiveBorderColor = c.textPrimary.copy(alpha = 0.14f),
                ),
                icon = {},
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(label), style = IosType.subheadline.copy(fontWeight = FontWeight.W600)) }
        }
    }
}

const val CONNECT_CHIPS_TAG = "connect-chips"

/** The plugins' logo size in the catalogue (Hark: a larger, calmer logo than a settings icon). */
internal val PLUGIN_TILE = 36.dp

/** The one grey line under a plugin's name. */
@Composable
internal fun PluginDescription(text: String) {
    Text(text, style = IosType.footnote, color = OutlawTheme.colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** A built-in plugin (web, weather, maps): always on, nothing to connect; a tap opens its page. */
@Composable
internal fun BuiltinRow(b: PluginGuide.Builtin, divider: Boolean, onClick: () -> Unit) {
    InsetGroupedRow(
        title = stringResource(b.title),
        leading = { BuiltinTile(b, PLUGIN_TILE) },
        trailing = { Text(stringResource(R.string.b3p_on), style = IosType.body, color = OutlawTheme.colors.textSecondary, maxLines = 1) },
        below = { PluginDescription(stringResource(b.description)) },
        divider = divider,
        onClick = onClick,
        modifier = Modifier.testTag("plugin_" + b.key),
    )
}

/** The built-in plugin's logo: its Lucide icon on a soft emerald tile. */
@Composable
internal fun BuiltinTile(b: PluginGuide.Builtin, size: androidx.compose.ui.unit.Dp) {
    val c = OutlawTheme.colors
    Box(Modifier.size(size).clip(ContinuousCornerShape(size * 0.26f)).background(c.accentContainer), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Icon(
            when (b) {
                PluginGuide.Builtin.WEB -> com.jarves.mh.ui.design.OutlawIcons.Globe
                PluginGuide.Builtin.WEATHER -> com.jarves.mh.ui.design.OutlawIcons.Sun
                PluginGuide.Builtin.MAPS -> com.jarves.mh.ui.design.OutlawIcons.Compass
            },
            contentDescription = null, tint = c.accentText, modifier = Modifier.size(size * 0.55f),
        )
    }
}

@Composable
private fun ConnectEmpty() {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Plug, null, Modifier.size(48.dp), tint = c.textTertiary)
        Text(stringResource(R.string.v22mcp_empty), style = IosType.body, color = c.textSecondary)
    }
}

/** The leading tile of « Ajouter une URL »: a plus on the neutral tile. */
@Composable
private fun AddUrlTile(size: androidx.compose.ui.unit.Dp = 29.dp) {
    val c = OutlawTheme.colors
    Box(Modifier.size(size).background(c.textPrimary.copy(alpha = 0.1f), ContinuousCornerShape(size * 0.24f)), contentAlignment = Alignment.Center) {
        // beta-3 merge (UxAOneGlyphPerMeaningRedTest): a « + » is grey everywhere in the app.
        androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Plus, null, Modifier.size(17.dp), tint = c.textSecondary)
    }
}

/** « Ajouter une URL »: one https field and « Connecter » (OAuth when offered, else the key page, else an API page). */
@Composable
private fun AddUrlDialog(onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    val c = OutlawTheme.colors
    var text by rememberSaveable { mutableStateOf("https://") }
    val valid = ConnectCatalog.customUrl(text) != null
    val urlLabel = stringResource(R.string.v22mcp_add_url)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.v22mcp_add_url)) },
        text = {
            androidx.compose.foundation.text.BasicTextField(
                value = text,
                onValueChange = { text = it.trim() },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Go,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { if (valid) onAdd(text) }),
                // A URL reads left to right in every locale.
                textStyle = IosType.body.copy(color = c.textPrimary, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(ContinuousCornerShape(12.dp))
                    .background(c.textPrimary.copy(alpha = 0.06f))
                    .padding(horizontal = 12.dp, vertical = 13.dp)
                    .semantics { contentDescription = urlLabel }
                    .testTag("connect_add_url_field"),
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = { onAdd(text) }, enabled = valid, modifier = Modifier.heightIn(min = 48.dp).testTag("connect_add_url_go")) {
                Text(stringResource(R.string.cb2_connect))
            }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cb2_cancel)) } },
    )
}

/** An own server that failed: its name, the reason (never a secret: the repository scrubs it), « Ouvrir ». */
@Composable
private fun OwnErrorDialog(name: String, reason: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = reason.takeIf { it.isNotBlank() }?.let { r -> @Composable { Text(com.jarves.mh.outlaw.vault.VaultMask.scrub(r).take(300), style = IosType.footnote) } },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.v22mcp_open)) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cb2_cancel)) } },
    )
}

@Composable
private fun ApiRow(id: ConnectorId, ui: ConnectorsUi, divider: Boolean, onOpen: (ConnectorId) -> Unit) {
    val connected = ui.connected(id)
    InsetGroupedRow(
        title = connectorTitle(id),
        leading = { ConnectorTile(id, size = PLUGIN_TILE, preset = ui.mailAccounts.firstOrNull()?.provider.takeIf { id == ConnectorId.MAIL }) },
        trailing = { if (connected) StatusWord(error = false) else Pill(stringResource(R.string.cb2_connect), filled = true) },
        // 0.2.2 B3 (Hark / ChatGPT): one grey line under the name says what the plugin does.
        below = PluginGuide.description(id).takeIf { it != 0 }?.let { res -> { PluginDescription(stringResource(res)) } },
        divider = divider,
        onClick = { onOpen(id) },
        modifier = Modifier.testTag("connector_" + id.slot),
    )
}

@Composable
private fun RemoteRow(r: ConnectCatalog.Remote, divider: Boolean, onClick: () -> Unit) {
    InsetGroupedRow(
        title = r.title,
        leading = { RemoteTile(r.id, r.title) },
        trailing = {
            when (r.state) {
                ConnectCatalog.RemoteState.OFF -> Pill(stringResource(R.string.cb2_connect), filled = true)
                ConnectCatalog.RemoteState.CONNECTING -> Pill(stringResource(R.string.mcpxb_oauth_connecting), filled = false)
                ConnectCatalog.RemoteState.ENABLED -> PendingWord(R.string.uxv1_mcp_status_on)
                ConnectCatalog.RemoteState.CONNECTED -> StatusWord(error = false)
                ConnectCatalog.RemoteState.ERROR -> StatusWord(error = true)
            }
        },
        divider = divider,
        onClick = onClick,
        modifier = Modifier.testTag("remote_" + r.id),
    )
}

/** F2: the word of a row that is on or saved but not reached yet (« Actif », « Clé enregistrée »), never « Connecté ». */
@Composable
internal fun PendingWord(res: Int) {
    Text(stringResource(res), style = IosType.body, color = OutlawTheme.colors.textSecondary, maxLines = 1, modifier = Modifier.testTag(PENDING_WORD_TAG))
}

const val PENDING_WORD_TAG = "connector_pending_word"

/** « Connecté » or « Erreur », nothing else (v22-mcp: one word; the reason is behind the tap). */
@Composable
internal fun StatusWord(error: Boolean) {
    val c = OutlawTheme.colors
    Text(
        stringResource(if (error) R.string.d6_mcp_status_error else R.string.cb2_connected),
        style = IosType.body,
        color = if (error) c.danger else c.textSecondary,
        maxLines = 1,
    )
}

/** A connected or failing remote server's tap: the reason (when it failed), « Connecter » again, « Déconnecter ». */
@Composable
private fun RemoteMenu(r: ConnectCatalog.Remote, onConnect: () -> Unit, onDisconnect: () -> Unit, onDismiss: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(r.title) },
        // A bare kind (ACCESS_DENIED…) is not a sentence for Guest: the « Connecter » button says what to do.
        text = r.error?.takeIf { r.state == ConnectCatalog.RemoteState.ERROR && !it.matches(Regex("[A-Z_]+")) }?.let { e -> @Composable { Text(com.jarves.mh.mcp.McpStartFailures.safe(e), style = IosType.footnote) } },
        confirmButton = {
            Row {
                if (r.state == ConnectCatalog.RemoteState.ERROR && r.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.OAUTH) {
                    androidx.compose.material3.TextButton(onClick = onConnect, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cb2_connect)) }
                }
                androidx.compose.material3.TextButton(onClick = onDisconnect, modifier = Modifier.heightIn(min = 48.dp).testTag("remote_disconnect")) {
                    Text(stringResource(R.string.cb2_disconnect), color = OutlawTheme.colors.danger)
                }
            }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cb2_cancel)) } },
    )
}

/** The search capsule at the top of Connecteurs. */
@Composable
internal fun ConnectSearchField(query: String, onQuery: (String) -> Unit, hintText: String? = null) {
    val c = OutlawTheme.colors
    // 0.2.1 n°8: the Plugins page reuses this field with its own hint (« Rechercher des plugins »).
    val hint = hintText ?: stringResource(R.string.dspa_projects_search)
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .heightIn(min = 48.dp)
            .clip(ContinuousCornerShape(12.dp))
            .background(c.textPrimary.copy(alpha = 0.06f))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Search, null, Modifier.size(18.dp), tint = c.textSecondary)
        Spacer(Modifier.width(8.dp))
        androidx.compose.foundation.text.BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                autoCorrectEnabled = false,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
            ),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { focus.clearFocus() }),
            textStyle = IosType.body.copy(color = c.textPrimary),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = hint }.testTag(CONNECT_SEARCH_TAG),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text(hint, style = IosType.body, color = c.textSecondary, maxLines = 1, modifier = Modifier.clearAndSetSemantics { })
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            androidx.compose.material3.Icon(
                com.jarves.mh.ui.design.OutlawIcons.Close, stringResource(R.string.d03_drawer_search_clear),
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { onQuery("") }.padding(15.dp),
                tint = c.textSecondary,
            )
        }
    }
}

const val CONNECT_SEARCH_TAG = "connect-search"

/**
 * A remote server's tile: its CC0 mark when the app has one (Notion, GitHub, Dropbox), else its initial on a neutral
 * tile — never a drawn imitation of a logo.
 */
@Composable
internal fun RemoteTile(id: String, title: String, size: androidx.compose.ui.unit.Dp = 29.dp) {
    when (id) {
        "notion" -> return ConnectorTile(ConnectorId.NOTION, size)
        "github" -> return ConnectorTile(ConnectorId.GITHUB, size)
        "dropbox" -> return ConnectorTile(ConnectorId.DROPBOX, size)
    }
    val c = OutlawTheme.colors
    val shape = ContinuousCornerShape(size * 0.24f)
    Box(
        Modifier.size(size).background(c.textPrimary.copy(alpha = 0.1f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            // beta-3 merge: a bullet, not « · » (UxACodeBuiltJoinRedTest: no code-built middle dot in the UI).
            title.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "\u2022",
            style = IosType.subheadline.copy(fontWeight = FontWeight.W600),
            color = c.textPrimary,
        )
    }
}

/** The capsule of a row (« Connecter ») or a status (« Bientôt »). Decoration only: the row itself is the button. */
@Composable
internal fun Pill(text: String, filled: Boolean) {
    val c = OutlawTheme.colors
    Box(
        Modifier
            .clip(ContinuousCornerShape(14.dp))
            .background(if (filled) c.textPrimary.copy(alpha = 0.08f) else c.textPrimary.copy(alpha = 0.05f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = IosType.subheadline.copy(fontWeight = if (filled) FontWeight.W600 else FontWeight.W500),
            color = if (filled) c.accentText else c.textSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A tappable capsule used on connector pages (« Tester la connexion », « Associer »). */
@Composable
internal fun CapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
    /** One line at the label's natural width (the caller lets the capsules wrap as a whole, e.g. in a FlowRow). */
    singleLine: Boolean = false,
) {
    val c = OutlawTheme.colors
    Box(
        modifier
            // v21 (beta2 design R2 S5): a 48 dp touch target, like every other answer in the app.
            .heightIn(min = 48.dp)
            .clip(ContinuousCornerShape(24.dp))
            .background(
                when {
                    !enabled -> c.textPrimary.copy(alpha = 0.05f)
                    // Gauntlet R2 (design S1): one action colour — the filled capsule is emerald, like « Payer ».
                    filled && !danger -> c.accent
                    else -> c.textPrimary.copy(alpha = 0.07f)
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = IosType.headline.copy(fontSize = IosType.callout.fontSize),
            color = when {
                !enabled -> c.textTertiary
                danger -> c.danger
                filled -> c.onAccent
                else -> c.textPrimary
            },
            maxLines = if (singleLine) 1 else 2, softWrap = !singleLine, overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** The hero of a connector page: the big tile (the large title above already names it; 2.2 copy cut: no use line). */
@Composable
internal fun ConnectorHero(id: ConnectorId) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ConnectorTile(id, 64.dp)
    }
}

@Composable
internal fun ButtonRow(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}

/** The « connected / answered » green: iOS green in dark, its darker accessible tone on white (≥ 4.5:1). */
internal fun okGreen(dark: Boolean): androidx.compose.ui.graphics.Color =
    if (dark) com.jarves.mh.ui.design.IosTileColors.green(true) else androidx.compose.ui.graphics.Color(0xFF1B7A32)
