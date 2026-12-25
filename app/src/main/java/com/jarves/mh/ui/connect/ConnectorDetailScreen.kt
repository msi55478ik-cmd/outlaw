package com.jarves.mh.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.ConnectorAuth
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.ConnectorStatus
import com.jarves.mh.outlaw.connect.MailAccount
import com.jarves.mh.outlaw.connect.MailPreset
import com.jarves.mh.outlaw.connect.SmtpSecurity
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.OutlawTheme
import java.text.DateFormat
import java.util.Date

/** A test call's answer as the page shows it (secret-free). */
data class CheckMessage(val ok: Boolean, val text: String)

/** The new-mailbox form, as typed (the password goes straight to the vault; it is never kept in this object). */
data class MailDraftForm(
    val preset: MailPreset = MailPreset.GMAIL,
    val address: String = "",
    val displayName: String = "",
    val imapHost: String = "",
    val imapPort: String = "993",
    val smtpHost: String = "",
    val smtpPort: String = "465",
    val smtpSecurity: SmtpSecurity = SmtpSecurity.SSL,
)

/** What a connector page can ask of the app. Every call runs off the main thread in [ConnectorsRoute]. */
interface ConnectorActions {
    fun connect(id: ConnectorId, secret: CharArray, extra: Map<String, String>)
    fun test(id: ConnectorId)
    fun disconnect(id: ConnectorId)
    fun saveMail(form: MailDraftForm, password: CharArray)
    fun testMail(accountId: String)
    fun removeMail(accountId: String)
    fun addMcp(name: String, url: String, headerName: String, headerPrefix: String, key: CharArray?)
    fun removeMcp(name: String)
    /** OpenRouter: also file the key with the engines' own OpenRouter key list (the native engine uses it). */
    fun useForEngines(id: ConnectorId)

    object None : ConnectorActions {
        override fun connect(id: ConnectorId, secret: CharArray, extra: Map<String, String>) {}
        override fun test(id: ConnectorId) {}
        override fun disconnect(id: ConnectorId) {}
        override fun saveMail(form: MailDraftForm, password: CharArray) {}
        override fun testMail(accountId: String) {}
        override fun removeMail(accountId: String) {}
        override fun addMcp(name: String, url: String, headerName: String, headerPrefix: String, key: CharArray?) {}
        override fun removeMcp(name: String) {}
        override fun useForEngines(id: ConnectorId) {}
    }
}

private fun secretLabel(id: ConnectorId): Int = when (id) {
    ConnectorId.GITHUB -> R.string.cb2_field_github_token
    ConnectorId.NOTION -> R.string.cb2_field_notion_token
    ConnectorId.SLACK -> R.string.cb2_field_slack_token
    ConnectorId.TELEGRAM -> R.string.cb2_field_telegram_token
    ConnectorId.DISCORD -> R.string.cb2_field_discord_url
    ConnectorId.GOOGLE_CALENDAR -> R.string.cb2_field_ics_url
    ConnectorId.COMPOSIO -> R.string.cb2_field_composio_key
    else -> R.string.cb2_field_api_key
}

/**
 * 2.2 copy cut: the help is one link to the page where the key is made (Apple/Google settings style), not a paragraph
 * of menu paths. Connectors whose key is not made on one public page have no help row.
 */
internal fun helpLink(id: ConnectorId): Pair<Int, String>? = when (id) {
    ConnectorId.GITHUB -> R.string.cb2_help_github to "https://github.com/settings/personal-access-tokens/new"
    ConnectorId.NOTION -> R.string.cb2_help_notion to "https://www.notion.so/my-integrations"
    ConnectorId.SLACK -> R.string.cb2_help_slack to "https://api.slack.com/apps"
    ConnectorId.TELEGRAM -> R.string.cb2_help_telegram to "https://t.me/BotFather"
    ConnectorId.DISCORD -> R.string.cb2_help_discord to "https://support.discord.com/hc/articles/228383668"
    ConnectorId.GOOGLE_CALENDAR -> R.string.cb2_help_calendar to "https://calendar.google.com/calendar/r/settings"
    ConnectorId.COMPOSIO -> R.string.cb2_help_composio to "https://platform.composio.dev"
    ConnectorId.OPENROUTER -> R.string.cb2_help_openrouter to "https://openrouter.ai/keys"
    ConnectorId.GEMINI -> R.string.cb2_help_gemini to "https://aistudio.google.com/apikey"
    ConnectorId.GROQ -> R.string.cb2_help_groq to "https://console.groq.com/keys"
    ConnectorId.MAIL -> R.string.cb2_help_mail to "https://myaccount.google.com/apppasswords"
    else -> null
}

/**
 * One connector's page: the hero, then « Connecté en tant que … » with « Tester la connexion » / « Déconnecter », or the
 * form (the secret in a [SecureKeyField], filed in the Coffre under the connector's domain) with « Connecter ». The
 * result line is the real test call's answer — never a guess.
 */
@Composable
fun ConnectorDetailScreen(
    id: ConnectorId,
    status: ConnectorStatus?,
    ui: ConnectorsUi,
    actions: ConnectorActions,
    onBack: () -> Unit,
    busy: Boolean = false,
    message: CheckMessage? = null,
) {
    val c = OutlawTheme.colors
    BackHandler(onBack = onBack)
    val connected = ui.connected(id)
    // F2 (audit B #13): every erase on this page (key, mailbox, MCP server) asks first, naming the service.
    var asking by remember { mutableStateOf<RemoveAsk?>(null) }
    val mailbox = { accountId: String -> ui.mailAccounts.firstOrNull { it.id == accountId }?.address ?: id.brand }
    val raw = actions
    val guarded = remember(raw, ui.mailAccounts) {
        object : ConnectorActions by raw {
            override fun disconnect(id: ConnectorId) { asking = RemoveAsk(id.brand, RemoveAsk.Kind.KEY) { raw.disconnect(id) } }
            override fun removeMail(accountId: String) { asking = RemoveAsk(mailbox(accountId), RemoveAsk.Kind.MAIL) { raw.removeMail(accountId) } }
            override fun removeMcp(name: String) { asking = RemoveAsk(name, RemoveAsk.Kind.MCP) { raw.removeMcp(name) } }
        }
    }
    asking?.let { a -> RemoveConfirmDialog(a, onConfirm = { asking = null; a.run() }, onCancel = { asking = null }) }
    LargeTitleScaffold(
        title = connectorTitle(id),
        navigation = { IosBackLink(stringResource(R.string.cb2_connectors_title), onBack = onBack) },
        grouped = true,
    ) {
        item(key = "hero") { ConnectorHero(id) }
        // 0.2.2 B3 (ChatGPT plugin page): what it does in one line, then the form or the state, then prompts to try.
        com.jarves.mh.outlaw.connect.PluginGuide.description(id).takeIf { it != 0 }?.let { res -> item(key = "summary") { PluginSummary(stringResource(res)) } }
        if (!connected && com.jarves.mh.outlaw.connect.PluginGuide.grantsAccess(id)) pluginConsent(id)
        when (id.auth) {
            ConnectorAuth.MAIL -> mailItems(ui, guarded, busy)
            ConnectorAuth.MCP -> mcpItems(id, ui, guarded, busy)
            else -> if (connected) connectedItems(id, status, guarded, busy) else formItems(id, guarded, busy)
        }
        message?.let { m ->
            item(key = "msg") {
                Text(
                    (if (m.ok) stringResource(R.string.cb2_test_ok) else stringResource(R.string.cb2_test_failed)) + (if (m.text.isNotBlank()) " — " + m.text else ""),
                    style = IosType.footnote,
                    color = if (m.ok) okGreen(c.isDark) else c.danger,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp).testTag("connector_message"),
                )
            }
        }
        if (busy) item(key = "busy") { Text(stringResource(R.string.cb2_testing), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp)) }
        pluginExamples(com.jarves.mh.outlaw.connect.PluginGuide.examples(id))
        helpLink(id)?.let { (label, url) ->
            item(key = "help") {
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                InsetGroupedSection(header = stringResource(R.string.cb2_help_header)) {
                    InsetGroupedRow(
                        title = stringResource(label),
                        trailing = { androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.ExternalLink, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(16.dp)) },
                        divider = false,
                        onClick = { runCatching { uri.openUri(url) } },
                        modifier = Modifier.testTag("connector_help"),
                    )
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.connectedItems(id: ConnectorId, status: ConnectorStatus?, actions: ConnectorActions, busy: Boolean) {
    item(key = "status") {
        InsetGroupedSection(header = stringResource(R.string.cb2_status_header)) {
            InsetGroupedRow(
                title = if (status?.account.isNullOrBlank()) stringResource(R.string.cb2_connected) else stringResource(R.string.cb2_connected_as, status.account),
                value = status?.takeIf { it.testedAt > 0 }?.let { stringResource(R.string.cb2_tested_at, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.testedAt))) },
                divider = id == ConnectorId.TELEGRAM && !status?.extra?.get("chatId").isNullOrBlank(),
            )
            status?.extra?.get("chatId")?.takeIf { id == ConnectorId.TELEGRAM && it.isNotBlank() }?.let { chat ->
                InsetGroupedRow(title = stringResource(R.string.cb2_field_telegram_chat), trailing = { Text(chat, style = IosType.body, color = OutlawTheme.colors.textSecondary) }, divider = false)
            }
        }
    }
    item(key = "buttons") {
        ButtonRow {
            CapsuleButton(stringResource(R.string.cb2_test), { actions.test(id) }, Modifier.weight(1f).testTag("connector_test"), filled = false, enabled = !busy)
            CapsuleButton(stringResource(R.string.cb2_disconnect), { actions.disconnect(id) }, Modifier.weight(1f).testTag("connector_disconnect"), filled = false, danger = true, enabled = !busy)
        }
    }
    if (id == ConnectorId.OPENROUTER) item(key = "engines") {
        ButtonRow { CapsuleButton(stringResource(R.string.cb2_use_for_engines), { actions.useForEngines(id) }, Modifier.weight(1f), filled = false, enabled = !busy) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.formItems(id: ConnectorId, actions: ConnectorActions, busy: Boolean) {
    item(key = "form") {
        var secret by remember { mutableStateOf("") }
        var baseUrl by rememberSaveable { mutableStateOf("") }
        var chat by rememberSaveable { mutableStateOf("") }
        InsetGroupedSection(header = stringResource(R.string.cb2_secure_header)) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (id.auth == ConnectorAuth.BASE_URL_AND_KEY) PlainField(baseUrl, { baseUrl = it }, stringResource(R.string.cb2_field_base_url), keyboard = KeyboardType.Uri)
                SecureKeyField(secret, { secret = it }, stringResource(secretLabel(id)), tag = "connector_secret")
                if (id == ConnectorId.TELEGRAM) PlainField(chat, { chat = it }, stringResource(R.string.cb2_field_telegram_chat_optional), keyboard = KeyboardType.Number)
            }
        }
        ButtonRow {
            CapsuleButton(
                stringResource(R.string.cb2_connect),
                {
                    val extra = buildMap { if (baseUrl.isNotBlank()) put("baseUrl", baseUrl.trim()); if (chat.isNotBlank()) put("chatId", chat.trim()) }
                    actions.connect(id, secret.trim().toCharArray(), extra); secret = ""
                },
                Modifier.weight(1f).testTag("connector_connect"),
                enabled = !busy && secret.isNotBlank() && (id.auth != ConnectorAuth.BASE_URL_AND_KEY || baseUrl.startsWith("https://")),
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.mailItems(ui: ConnectorsUi, actions: ConnectorActions, busy: Boolean) {
    if (ui.mailAccounts.isNotEmpty()) item(key = "accounts") {
        InsetGroupedSection(header = stringResource(R.string.cb2_mail_accounts)) {
            ui.mailAccounts.forEachIndexed { i, a ->
                InsetGroupedRow(
                    title = a.address,
                    value = com.jarves.mh.ui.design.joinParts(a.imapHost, a.smtpHost),
                    leading = { ConnectorTile(ConnectorId.MAIL, preset = a.provider) },
                    below = {
                        ButtonRow {
                            CapsuleButton(stringResource(R.string.cb2_test), { actions.testMail(a.id) }, Modifier.weight(1f), filled = false, enabled = !busy)
                            CapsuleButton(stringResource(R.string.cb2_disconnect), { actions.removeMail(a.id) }, Modifier.weight(1f), filled = false, danger = true, enabled = !busy)
                        }
                    },
                    divider = i < ui.mailAccounts.lastIndex,
                )
            }
        }
    }
    item(key = "mailform") {
        var form by remember { mutableStateOf(MailDraftForm()) }
        var password by remember { mutableStateOf("") }
        InsetGroupedSection(header = stringResource(if (ui.mailAccounts.isEmpty()) R.string.cb2_mail_add else R.string.cb2_mail_add_another)) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PresetChooser(form.preset) { p -> form = form.copy(preset = p, smtpPort = if (p == MailPreset.CUSTOM) form.smtpPort else p.smtpPort.toString(), smtpSecurity = p.smtpSecurity) }
                PlainField(form.address, { form = form.copy(address = it) }, stringResource(R.string.cb2_field_mail_address), keyboard = KeyboardType.Email, tag = "mail_address")
                PlainField(form.displayName, { form = form.copy(displayName = it) }, stringResource(R.string.cb2_field_mail_name))
                if (form.preset == MailPreset.CUSTOM) {
                    PlainField(form.imapHost, { form = form.copy(imapHost = it) }, stringResource(R.string.cb2_field_imap_host), keyboard = KeyboardType.Uri)
                    PlainField(form.imapPort, { form = form.copy(imapPort = it.filter(Char::isDigit).take(5)) }, stringResource(R.string.cb2_field_imap_port), keyboard = KeyboardType.Number)
                    PlainField(form.smtpHost, { form = form.copy(smtpHost = it) }, stringResource(R.string.cb2_field_smtp_host), keyboard = KeyboardType.Uri)
                    PlainField(form.smtpPort, { v -> val p = v.filter(Char::isDigit).take(5); form = form.copy(smtpPort = p, smtpSecurity = if (p == "587") SmtpSecurity.STARTTLS else SmtpSecurity.SSL) }, stringResource(R.string.cb2_field_smtp_port), keyboard = KeyboardType.Number)
                }
                SecureKeyField(password, { password = it }, stringResource(if (form.preset == MailPreset.GMAIL) R.string.cb2_field_app_password else R.string.cb2_field_mail_password), tag = "mail_password")
            }
        }
        ButtonRow {
            val valid = form.address.contains('@') && password.isNotBlank() && (form.preset != MailPreset.CUSTOM || (form.imapHost.isNotBlank() && form.smtpHost.isNotBlank()))
            CapsuleButton(stringResource(R.string.cb2_connect), { actions.saveMail(form, password.toCharArray()); password = "" }, Modifier.weight(1f).testTag("mail_connect"), enabled = !busy && valid)
        }
    }
}

@Composable
private fun PresetChooser(current: MailPreset, onPick: (MailPreset) -> Unit) {
    androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MailPreset.entries.forEach { p ->
            val label = when (p) { MailPreset.GMAIL -> "Gmail"; MailPreset.OUTLOOK -> "Outlook"; MailPreset.CUSTOM -> stringResource(R.string.cb2_mail_other) }
            CapsuleButton(label, { onPick(p) }, Modifier.weight(1f).testTag("mail_preset_" + p.name.lowercase()), filled = p == current)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.mcpItems(id: ConnectorId, ui: ConnectorsUi, actions: ConnectorActions, busy: Boolean) {
    val isComposio = id == ConnectorId.COMPOSIO
    val mine = ui.mcpServers.filter { if (isComposio) it.first == ConnectorsUi.COMPOSIO_SERVER else it.first != ConnectorsUi.COMPOSIO_SERVER }
    if (mine.isNotEmpty()) item(key = "servers") {
        InsetGroupedSection(header = stringResource(R.string.cb2_mcp_servers)) {
            mine.forEachIndexed { i, (name, ok) ->
                InsetGroupedRow(
                    title = name,
                    value = stringResource(if (ok) R.string.cb2_connected else R.string.cb2_not_tested),
                    trailing = { androidx.compose.material3.TextButton(onClick = { actions.removeMcp(name) }, enabled = !busy) { Text(stringResource(R.string.cb2_disconnect), color = OutlawTheme.colors.danger) } },
                    divider = i < mine.lastIndex,
                )
            }
        }
    }
    if (isComposio && mine.isNotEmpty()) return
    item(key = "mcpform") {
        var name by rememberSaveable { mutableStateOf(if (isComposio) ConnectorsUi.COMPOSIO_SERVER else "") }
        var url by rememberSaveable { mutableStateOf(if (isComposio) COMPOSIO_URL else ui.draftMcpUrl ?: "https://") }
        var header by rememberSaveable { mutableStateOf(if (isComposio) "x-consumer-api-key" else "Authorization") }
        var prefix by rememberSaveable { mutableStateOf(if (isComposio) "" else "Bearer ") }
        var key by remember { mutableStateOf("") }
        InsetGroupedSection(header = stringResource(if (isComposio) R.string.cb2_composio_header else R.string.cb2_mcp_add)) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isComposio) {
                    PlainField(name, { name = it.take(40) }, stringResource(R.string.cb2_field_mcp_name), tag = "mcp_name")
                    PlainField(url, { url = it.trim() }, stringResource(R.string.cb2_field_mcp_url), keyboard = KeyboardType.Uri, tag = "mcp_url")
                    PlainField(header, { header = it.trim() }, stringResource(R.string.cb2_field_mcp_header))
                    PlainField(prefix, { prefix = it }, stringResource(R.string.cb2_field_mcp_prefix))
                }
                SecureKeyField(key, { key = it }, stringResource(if (isComposio) R.string.cb2_field_composio_key else R.string.cb2_field_mcp_key_optional), tag = "mcp_key")
            }
        }
        ButtonRow {
            val valid = url.startsWith("https://") && url.length > 9 && name.isNotBlank() && (!isComposio || key.isNotBlank())
            CapsuleButton(stringResource(if (isComposio) R.string.cb2_connect else R.string.cb2_mcp_add_button), {
                actions.addMcp(name.trim(), url, header, prefix, key.trim().takeIf { it.isNotEmpty() }?.toCharArray()); key = ""
            }, Modifier.weight(1f).testTag("mcp_add"), enabled = !busy && valid)
        }
    }
}

/** Composio Connect's MCP endpoint, as documented at https://docs.composio.dev/docs/composio-connect (read 2026-10-25). */
const val COMPOSIO_URL = "https://connect.composio.dev/mcp"
