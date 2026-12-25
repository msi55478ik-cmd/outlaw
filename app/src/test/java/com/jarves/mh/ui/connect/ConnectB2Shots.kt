package com.jarves.mh.ui.connect

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.ConnectorStatus
import com.jarves.mh.outlaw.connect.CustomConnector
import com.jarves.mh.outlaw.connect.MailAccount
import com.jarves.mh.outlaw.connect.MailPreset
import com.jarves.mh.outlaw.connect.AgentMailbox
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.VaultEntryInfo
import com.jarves.mh.ui.ScreenshotBase
import org.junit.Test
import org.robolectric.annotation.Config

/** 2.0.0-beta2 lane v2h review shots (not goldens): Connecteurs, a connector page, the Coffre sheet, Associer cards, mailbox. */
abstract class ConnectB2Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "${prefix}_cb2_$name"

    private val mail = MailAccount("m1", "Gmail", "guest.outlaw@gmail.com", "Guest", "guest.outlaw@gmail.com", "imap.gmail.com", smtpHost = "smtp.gmail.com", passwordRef = "vault:connect/mail-m1", provider = MailPreset.GMAIL)
    // F2: a tested connector (« Connecté »); an untested one reads « Clé enregistrée » (F2ConnectedOnlyAfterAProbeTest).
    private val custom = CustomConnector("api-example-com", "Factures", "https://api.example.com", "X-Api-Key", "", 0L, verifiedAt = 1L)
    private val ui = ConnectorsUi(
        statuses = mapOf(ConnectorId.GITHUB to ConnectorStatus(true, "guest-dev", 1L), ConnectorId.TELEGRAM to ConnectorStatus(true, "@outlaw_bot", 1L)),
        mailAccounts = listOf(mail),
        mcpServers = listOf("context7" to true),
        custom = listOf(custom),
    )

    @Test fun connectors() = shot(n("connectors"), dark) { ConnectorsScreen(ui, onOpen = {}, onBack = {}, onOpenCustom = {}) }

    // v22-mcp: the merged page — connected remote servers with their status word, and the search over the catalog.
    private val remotes = com.jarves.mh.outlaw.tool.builtin.RemotePresets.all.map { p ->
        val state = when (p.id) {
            "notion", "context7" -> com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.CONNECTED
            "higgsfield" -> com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.ERROR
            else -> com.jarves.mh.outlaw.connect.ConnectCatalog.RemoteState.OFF
        }
        com.jarves.mh.outlaw.connect.ConnectCatalog.Remote(
            p.id, p.title, p.auth, state, if (p.id == "higgsfield") "NEEDS_REAUTH" else null,
            keyRequired = p.auth == com.jarves.mh.outlaw.tool.builtin.RemotePresets.AuthKind.KEY && p.keyRequired,
        )
    }
    private val merged = ui.copy(
        remotes = remotes, mcpServers = listOf("echo" to false), mcpErrors = mapOf("echo" to "python3: not found"),
        localApps = listOf(com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp("blender", "Blender", false), com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp("godot", "Godot", true)),
    )

    @Test fun v22Connectors() = shot(n("v22_connectors"), dark) { ConnectorsScreen(merged, onOpen = {}, onBack = {}, onOpenCustom = {}) }

    @Test fun v22Search() = shot(n("v22_search"), dark) { ConnectorsScreen(merged, onOpen = {}, onBack = {}, onOpenCustom = {}, initialQuery = "n") }

    @Test fun v22Connected() = shot(n("v22_connected"), dark) {
        ConnectorsScreen(merged, onOpen = {}, onBack = {}, onOpenCustom = {}, initialChip = com.jarves.mh.outlaw.connect.ConnectCatalog.Chip.Connected)
    }

    @Test fun v22Creative() = shot(n("v22_creative"), dark) {
        ConnectorsScreen(merged, onOpen = {}, onBack = {}, onOpenCustom = {}, initialChip = com.jarves.mh.outlaw.connect.ConnectCatalog.Chip.Of(com.jarves.mh.outlaw.connect.ConnectCatalog.Shelf.CREATIVE))
    }

    // Hotfix beta 3.1 (review shots): Connecteurs from the real registrations (LocalApps.entries), whole list and Créatif.
    @androidx.compose.runtime.Composable
    private fun b3h1Local(): List<com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp> {
        val builtin = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.f2_local_builtin_title)
        return LocalApps.entries.map { com.jarves.mh.outlaw.connect.ConnectCatalog.LocalApp(it.id, it.title.ifEmpty { builtin }, false) }
    }

    @Test fun b3h1LocalApps() = shot(n("b3h1_local_apps"), dark) {
        ConnectorsScreen(ui.copy(localApps = b3h1Local()), onOpen = {}, onBack = {}, onOpenCustom = {})
    }

    @Test fun b3h1Creative() = shot(n("b3h1_creative"), dark) {
        ConnectorsScreen(
            ui.copy(localApps = b3h1Local()), onOpen = {}, onBack = {}, onOpenCustom = {},
            initialChip = com.jarves.mh.outlaw.connect.ConnectCatalog.Chip.Of(com.jarves.mh.outlaw.connect.ConnectCatalog.Shelf.CREATIVE),
        )
    }

    // The « Ajouter une URL » dialog is not shot: a Material AlertDialog never reports idle under Robolectric here (60 s).

    // Guest 12:55: Connecteurs lives in the menu (drawer), between Linux and Studio; Réglages has no row for it.
    @Test fun v22Drawer() = shot(n("v22_drawer"), dark, checkContrast = false) {
        com.jarves.mh.ui.obsidian.ObsidianDrawerContent(
            com.jarves.mh.ui.obsidian.DrawerUi(linuxReady = true, agentCount = 3),
            com.jarves.mh.ui.obsidian.DrawerActions(),
        )
    }

    @Test fun v22SearchUrl() = shot(n("v22_search_url"), dark) { ConnectorsScreen(merged, onOpen = {}, onBack = {}, onOpenCustom = {}, initialQuery = "https://mcp.example.com/mcp") }

    @Test fun githubPage() = shot(n("github_form"), dark) {
        ConnectorDetailScreen(ConnectorId.NOTION, ConnectorStatus(false), ui, ConnectorActions.None, onBack = {})
    }

    @Test fun customPage() = shot(n("custom_page"), dark) {
        CustomConnectorPage(listOf(custom), busy = false, message = CheckMessage(true, "api.example.com · HTTP 200"), onSave = {}, onTest = {}, onRemove = {}, onBack = {})
    }

    @Test fun vaultSheet() = shot(n("vault_sheet"), dark) { VaultEntrySheet(onSave = { _, _ -> }, onCancel = {}, initialDomain = "api.groq.com", initialKey = "gsk_0123456789abcdef") }

    @Test fun vaultList() = shot(n("vault_list"), dark) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
            VaultIdentifiersSection(
                listOf(
                    VaultEntryInfo(SecretHandle.of("connect", "github"), "GitHub", "api.github.com", 1_761_382_800_000L),
                    VaultEntryInfo(SecretHandle.of("custom", "api-example-com"), "Factures", "api.example.com", 1_761_382_800_000L),
                    VaultEntryInfo(SecretHandle.of("keys", "api.groq.com"), "api.groq.com", "api.groq.com", 1_761_382_800_000L),
                ),
                onOpen = {},
            )
        }
    }

    @Test fun associateCards() = shot(n("associate_cards"), dark) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            ConnectorAssociateCard(ConnectorId.GITHUB, "Pour ouvrir l’issue sur ton dépôt outlaw-app.")
            androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp))
            CustomAssociateCard("api.example.com", "Pour lire tes factures du mois.", preview = null, expandedPreview = false)
        }
    }

    @Test fun associateCustomOpen() = shot(n("associate_custom_open"), dark) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            CustomAssociateCard("api.example.com", "Pour lire tes factures du mois.", expandedPreview = true)
        }
    }

    @Test fun mailbox() = shot(n("agent_mailbox"), dark) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
            AgentMailboxContent(AgentMailboxUi(listOf(mail), AgentMailbox("a1", "m1", "Léa, assistante de Guest", false)), onPick = {}, onSignature = {})
            AgentMailboxContent(AgentMailboxUi(), onPick = {}, onSignature = {})
        }
    }
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ConnectB2ShotsFrLight : ConnectB2Shots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ConnectB2ShotsFrDark : ConnectB2Shots("fr_dark", true)

@Config(sdk = [33], qualifiers = "ar-w360dp-h806dp-night-xhdpi")
class ConnectB2ShotsArDark : ConnectB2Shots("ar_dark", true)
