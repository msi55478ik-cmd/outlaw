package com.jarves.mh.ui.v021.plugins

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.connect.CapsuleButton
import com.jarves.mh.ui.connect.ConnectSearchField
import com.jarves.mh.ui.connect.RemoteTile
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.OutlawTheme

/** What a plugin is for the person right now (from the app's own MCP settings and OAuth store). */
enum class PluginStatus { AVAILABLE, CONNECTING, ACTIVE, DISABLED, NEEDS_SIGN_IN }

/**
 * Pure: [on] = switched on in the app's MCP settings, [signedIn] = OAuth tokens in the Coffre, [needsReauth] = the store
 * asks for a new sign-in or the last one failed, [keySaved] = a KEY plugin's token is saved.
 */
fun pluginStatus(auth: PluginAuth, on: Boolean, signedIn: Boolean, needsReauth: Boolean, connecting: Boolean, keySaved: Boolean): PluginStatus = when (auth) {
    PluginAuth.OAUTH -> when {
        on && connecting -> PluginStatus.CONNECTING
        on && signedIn && !needsReauth -> PluginStatus.ACTIVE
        on -> PluginStatus.NEEDS_SIGN_IN
        signedIn -> PluginStatus.DISABLED
        else -> PluginStatus.AVAILABLE
    }
    PluginAuth.KEY -> if (on && keySaved) PluginStatus.ACTIVE else PluginStatus.AVAILABLE
    PluginAuth.NONE -> if (on) PluginStatus.ACTIVE else PluginStatus.AVAILABLE
}

val PluginStatus.added: Boolean get() = this != PluginStatus.AVAILABLE

const val PLUGINS_SEARCH_TAG = "v021p-search"
fun pluginRowTag(id: String) = "v021p-row-$id"
fun pluginAddTag(id: String) = "v021p-add-$id"
const val PLUGIN_PAGE_ADD_TAG = "v021p-page-add"
const val PLUGIN_TAB_ACCOUNTS_TAG = "v021p-tab-accounts"
fun pluginPromptTag(i: Int) = "v021p-prompt-$i"

@Composable
internal fun shelfTitle(s: PluginShelf?): String = stringResource(
    when (s) {
        null -> R.string.v021p_shelf_featured
        PluginShelf.DEV -> R.string.v021p_shelf_dev
        PluginShelf.PRODUCTIVITY -> R.string.v021p_shelf_productivity
        PluginShelf.HOSTING -> R.string.v021p_shelf_hosting
    },
)

/** The word a row shows for a plugin that is already in (no button: the row opens its page). */
@Composable
internal fun statusWord(s: PluginStatus): String = stringResource(
    when (s) {
        PluginStatus.CONNECTING -> R.string.v021p_connecting
        PluginStatus.DISABLED -> R.string.v021p_off
        PluginStatus.NEEDS_SIGN_IN -> R.string.v021p_needs_sign_in
        else -> R.string.v021p_added
    },
)

/** Antigravity's Marketplace on a phone: search, then the shelves; each row = logo, name, one line, « Ajouter » / state. */
@Composable
fun PluginsScreen(
    plugins: List<Plugin>,
    status: (String) -> PluginStatus,
    onOpen: (Plugin) -> Unit,
    onAdd: (Plugin) -> Unit,
    onBack: (() -> Unit)?,
    backLabel: String,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = PluginCatalog.search(plugins, query)
    LargeTitleScaffold(
        title = stringResource(R.string.v021p_title),
        navigation = onBack?.let { b -> { IosBackLink(backLabel, onBack = b) } },
        grouped = true,
    ) {
        item(key = "search") { Box(Modifier.testTag(PLUGINS_SEARCH_TAG)) { ConnectSearchField(query, { query = it }, hintText = stringResource(R.string.v021p_search)) } }
        if (shown.isEmpty()) {
            item(key = "empty") {
                Text(
                    stringResource(R.string.v021p_none_found), style = IosType.body, color = OutlawTheme.colors.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 24.dp),
                )
            }
        } else if (query.isNotBlank()) {
            item(key = "results") {
                InsetGroupedSection { shown.forEachIndexed { i, p -> PluginRow(p, status(p.id), i < shown.lastIndex, onOpen, onAdd) } }
            }
        } else {
            PluginCatalog.shelves(shown).forEach { (shelf, rows) ->
                item(key = "shelf-" + (shelf?.name ?: "featured")) {
                    InsetGroupedSection(header = shelfTitle(shelf)) {
                        rows.forEachIndexed { i, p -> PluginRow(p, status(p.id), i < rows.lastIndex, onOpen, onAdd) }
                    }
                }
            }
        }
        item(key = "bottom") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun PluginRow(p: Plugin, s: PluginStatus, divider: Boolean, onOpen: (Plugin) -> Unit, onAdd: (Plugin) -> Unit) {
    val c = OutlawTheme.colors
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button) { onOpen(p) }
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
                .testTag(pluginRowTag(p.id)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoteTile(p.preset, p.name, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = IosType.body.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.line, style = IosType.subheadline, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            if (s == PluginStatus.AVAILABLE) {
                AddPill(stringResource(R.string.v021p_add), Modifier.testTag(pluginAddTag(p.id))) { onAdd(p) }
            } else {
                Text(
                    statusWord(s), style = IosType.subheadline, maxLines = 1,
                    color = if (s == PluginStatus.NEEDS_SIGN_IN) c.warning else c.textSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
        if (divider) HorizontalDivider(Modifier.padding(start = 64.dp), thickness = 0.5.dp, color = c.border)
    }
}

/**
 * « Ajouter » on a row: the App Store's « Obtenir » capsule — emerald words on a light tint (the action colour without
 * a column of filled buttons), with a 48 dp touch target.
 */
@Composable
internal fun AddPill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        modifier.heightIn(min = 48.dp).clip(ContinuousCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = IosType.subheadline.copy(fontWeight = FontWeight.W600), color = c.accentText, maxLines = 1,
            modifier = Modifier.clip(ContinuousCornerShape(16.dp)).background(c.textPrimary.copy(alpha = 0.07f)).padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}

/**
 * A plugin's page: logo, name, developer, the main action; tabs « À propos » (what it does, what it brings, example
 * requests that open a new conversation with the words ready, its site) and, for a plugin that signs in, « Comptes ».
 */
@Composable
fun PluginPage(
    p: Plugin,
    status: PluginStatus,
    onAdd: () -> Unit,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onRemove: () -> Unit,
    onReconnect: () -> Unit,
    /** Null: the examples are plain text (no conversation can be opened from here). */
    onPrompt: ((String) -> Unit)?,
    onSite: () -> Unit,
    onBack: () -> Unit,
    backLabel: String,
    initialAccounts: Boolean = false,
) {
    val c = OutlawTheme.colors
    BackHandler(onBack = onBack)
    var tab by rememberSaveable(p.id) { mutableIntStateOf(if (initialAccounts && p.auth != PluginAuth.NONE) 1 else 0) }
    LargeTitleScaffold(
        title = p.name, largeTitle = false,
        navigation = { IosBackLink(backLabel, onBack = onBack) },
        grouped = true,
    ) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                RemoteTile(p.preset, p.name, 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = IosType.title3.copy(fontWeight = FontWeight.W700), color = c.textPrimary, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.v021p_by, p.developer), style = IosType.subheadline, color = c.textSecondary)
                }
            }
        }
        item(key = "action") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (status) {
                    PluginStatus.AVAILABLE -> CapsuleButton(stringResource(R.string.v021p_add), onAdd, Modifier.fillMaxWidth().testTag(PLUGIN_PAGE_ADD_TAG))
                    PluginStatus.DISABLED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CapsuleButton(stringResource(R.string.v021p_enable), onEnable, Modifier.weight(1f).testTag(PLUGIN_PAGE_ADD_TAG))
                        CapsuleButton(stringResource(R.string.v021p_remove), onRemove, Modifier.weight(1f), filled = false, danger = true)
                    }
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (p.auth == PluginAuth.OAUTH) CapsuleButton(stringResource(R.string.v021p_disable), onDisable, Modifier.weight(1f), filled = false)
                        CapsuleButton(stringResource(R.string.v021p_remove), onRemove, Modifier.weight(1f), filled = false, danger = true)
                    }
                }
            }
        }
        if (p.auth != PluginAuth.NONE) item(key = "tabs") { PageTabs(tab) { tab = it } }
        if (tab == 0 || p.auth == PluginAuth.NONE) {
            item(key = "about") {
                Text(p.about, style = IosType.body, color = c.textPrimary, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp))
            }
            item(key = "brings") {
                InsetGroupedSection(header = stringResource(R.string.v021p_brings_header)) {
                    InfoRow(OutlawIcons.Plug, stringResource(R.string.v021p_brings_mcp), divider = p.auth != PluginAuth.NONE)
                    when (p.auth) {
                        PluginAuth.OAUTH -> InfoRow(OutlawIcons.User, stringResource(R.string.v021p_brings_signin, p.name), divider = false)
                        PluginAuth.KEY -> InfoRow(OutlawIcons.Key, stringResource(R.string.v021p_brings_key, p.name), divider = false)
                        PluginAuth.NONE -> Unit
                    }
                }
            }
            if (p.prompts.isNotEmpty()) item(key = "prompts") {
                InsetGroupedSection(header = stringResource(R.string.v021p_prompts_header)) {
                    p.prompts.forEachIndexed { i, text ->
                        if (onPrompt == null) {
                            InfoRow(OutlawIcons.Chat, text, divider = i < p.prompts.lastIndex)
                        } else {
                            val spoken = stringResource(R.string.v021p_prompt_a11y, text)
                            ActionRow(OutlawIcons.Chat, text, i < p.prompts.lastIndex, Modifier.testTag(pluginPromptTag(i)).semantics(mergeDescendants = true) { contentDescription = spoken }) { onPrompt(text) }
                        }
                    }
                }
            }
            item(key = "site") {
                InsetGroupedSection {
                    ActionRow(OutlawIcons.ExternalLink, stringResource(R.string.v021p_site, p.name), divider = false, onClick = onSite)
                }
            }
            item(key = "note") {
                Text(
                    stringResource(R.string.v021p_third_party), style = IosType.footnote, color = c.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp),
                )
            }
        } else {
            item(key = "accounts") { AccountsTab(p, status, onAdd, onReconnect, onRemove) }
        }
        item(key = "bottom") { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
private fun PageTabs(selected: Int, onSelect: (Int) -> Unit) {
    val c = OutlawTheme.colors
    val labels = listOf(stringResource(R.string.v021p_tab_about), stringResource(R.string.v021p_tab_accounts))
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            labels.forEachIndexed { i, label ->
                val on = i == selected
                Column(
                    Modifier.width(IntrinsicSize.Max).heightIn(min = 48.dp).clickable(role = Role.Tab) { onSelect(i) }
                        .semantics { this.selected = on }
                        .let { if (i == 1) it.testTag(PLUGIN_TAB_ACCOUNTS_TAG) else it },
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text(label, style = IosType.body.copy(fontWeight = if (on) FontWeight.W600 else FontWeight.W400), color = if (on) c.textPrimary else c.textSecondary, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
                    Box(Modifier.height(2.dp).fillMaxWidth().background(if (on) c.textPrimary else androidx.compose.ui.graphics.Color.Transparent))
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = c.border)
    }
}

@Composable
private fun InfoRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, divider: Boolean) {
    val c = OutlawTheme.colors
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(text, style = IosType.body, color = c.textPrimary)
        }
        if (divider) HorizontalDivider(Modifier.padding(start = 48.dp), thickness = 0.5.dp, color = c.border)
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, divider: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Column {
        Row(
            modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = c.accentText, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(text, style = IosType.body, color = c.textPrimary, modifier = Modifier.weight(1f))
        }
        if (divider) HorizontalDivider(Modifier.padding(start = 48.dp), thickness = 0.5.dp, color = c.border)
    }
}

/** « Comptes »: the one account Outlaw keeps for this plugin — add, reconnect, disconnect (tokens in the Coffre). */
@Composable
private fun AccountsTab(p: Plugin, status: PluginStatus, onAdd: () -> Unit, onReconnect: () -> Unit, onDisconnect: () -> Unit) {
    val c = OutlawTheme.colors
    val connected = status == PluginStatus.ACTIVE || status == PluginStatus.DISABLED
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        InsetGroupedSection {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                RemoteTile(p.preset, p.name, 29.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = IosType.body.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
                    Text(
                        stringResource(
                            when {
                                status == PluginStatus.NEEDS_SIGN_IN -> R.string.v021p_needs_sign_in
                                status == PluginStatus.CONNECTING -> R.string.v021p_connecting
                                connected -> R.string.v021p_account_connected
                                else -> R.string.v021p_account_none
                            },
                        ),
                        style = IosType.subheadline,
                        color = if (status == PluginStatus.NEEDS_SIGN_IN) c.warning else c.textSecondary,
                    )
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                status == PluginStatus.AVAILABLE -> CapsuleButton(
                    stringResource(if (p.auth == PluginAuth.KEY) R.string.v021p_key_add else R.string.v021p_account_add), onAdd, Modifier.fillMaxWidth(),
                )
                status == PluginStatus.CONNECTING -> Unit
                else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p.auth == PluginAuth.OAUTH) CapsuleButton(stringResource(R.string.v021p_account_reconnect), onReconnect, Modifier.weight(1f), filled = status == PluginStatus.NEEDS_SIGN_IN)
                    CapsuleButton(stringResource(R.string.v021p_account_disconnect), onDisconnect, Modifier.weight(1f), filled = false, danger = true)
                }
            }
            Text(stringResource(R.string.v021p_account_note), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(horizontal = 12.dp))
        }
    }
}
