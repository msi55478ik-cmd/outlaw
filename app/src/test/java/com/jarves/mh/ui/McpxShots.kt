package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.harness.AgyAccountBlock
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.outlaw.vault.VaultEntryInfo
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.runtime.AgyPin
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.ui.approval.VaultCard
import com.jarves.mh.ui.approval.VaultCardActions
import com.jarves.mh.ui.engines.EnginesScreen
import com.jarves.mh.ui.settings.VaultScreen
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/** MCPX-A goldens (plan §5.3, owned by the mcpx lane): the vault card (empty / filled / stored / OAuth), Réglages › Coffre, Meta (Muse) in Moteurs. */
abstract class McpxShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun golden(name: String, checkContrast: Boolean = true, content: @Composable () -> Unit) {
        val n = "${prefix}_mcpx_$name"
        shot(n, dark, checkContrast = checkContrast, content = content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }

    private val apiKey = SecretRequest(
        service = "Higgsfield",
        label = "Clé API",
        purpose = "Pour générer des images et des vidéos avec Higgsfield.",
        kind = SecretRequest.Kind.API_KEY,
        namespace = "mcp",
        slot = "higgsfield",
        mcpServer = "higgsfield",
        id = "req-1",
    )
    private val noop = VaultCardActions(save = { _, v -> v.fill('\u0000') }, cancel = {})

    @Composable private fun Page(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(OutlawTheme.colors.background).padding(16.dp)) { content() }
    }

    // « Mettre au coffre » is disabled until a key is typed (Material's dimmed disabled text, exempt from the contrast
    // rule, as in engines_outlaw); every other text of the card is checked in vault_card_filled.
    @Test fun vaultCardEmpty() = golden("vault_card_empty", checkContrast = false) { Page { VaultCard(apiKey, noop) } }

    @Test fun vaultCardFilled() = golden("vault_card_filled") { Page { VaultCard(apiKey, noop, initialValue = "sk-hf-0123456789abcdef") } }


    /** SEC12b (DR-SEC12 SHOULD): no OAuth preset matches → honest copy pointing to Réglages, no live « Se connecter ». */
    @Test fun vaultCardOauthUnavailable() = golden("vault_card_oauth_unavailable") {
        Page { VaultCard(apiKey.copy(kind = SecretRequest.Kind.OAUTH, service = "Notion", purpose = "Pour lire et mettre à jour tes pages Notion.", id = "req-4"), noop) }
    }

    @Test fun vaultCardOauth() = golden("vault_card_oauth") { Page { VaultCard(apiKey.copy(kind = SecretRequest.Kind.OAUTH, id = "req-2"), noop.copy(canConnect = { true })) } }

    @Test fun vaultScreen() = golden("vault_screen") {
        VaultScreen(
            entries = listOf(
                VaultEntryInfo(SecretHandle.of("mcp", "higgsfield"), "Clé API", "Higgsfield", 0L),
                VaultEntryInfo(SecretHandle.of("provider", "meta"), "Meta (Muse)", "Meta", 0L),
            ),
            lastFour = { if (it.ref.endsWith("meta")) "9f3a" else "cdef" },
            onRemove = {},
            onBack = {},
        )
    }

    // DR-MCPX MUST-1 (MCPX-A4-f): the confirm before « Retirer » erases a key.
    @Test fun vaultRemoveConfirm() = golden("vault_remove_confirm") {
        VaultScreen(
            entries = listOf(
                VaultEntryInfo(SecretHandle.of("mcp", "higgsfield"), "Clé API", "Higgsfield", 0L),
                VaultEntryInfo(SecretHandle.of("provider", "meta"), "Meta (Muse)", "Meta", 0L),
            ),
            lastFour = { if (it.ref.endsWith("meta")) "9f3a" else "cdef" },
            onRemove = {},
            onBack = {},
            confirming = SecretHandle.of("mcp", "higgsfield"),
            confirmInline = true,
        )
    }

    // DR-MCPX MUST-2 (MCPX-A4-e): the card names the project asking (same card in its mission chat and under « Te demande »).
    @Test fun vaultCardProject() = golden("vault_card_project") { Page { VaultCard(apiKey.copy(projectId = "p1", projectName = "site-vitrine", id = "req-3"), noop) } }

    // Same exemption as engines_outlaw: the keys card's « Enregistrer et vérifier » is disabled until a key is pasted.
    @Test fun metaEngine() = golden("meta_engine", checkContrast = false) {
        EnginesUnderTest(
            readyState(dark).copy(agentKind = AgentKind.OUTLAW),
            outlawKeys = OutlawKeyActions(keys = listOf(s1Key("meta:1", ProviderId.META, KeyStatus.OK), s1Key("gemini:1", ProviderId.GEMINI, KeyStatus.OK))),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class McpxShotsFrLight : McpxShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class McpxShotsFrDark : McpxShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class McpxShotsFrLightLargeFont : McpxShots("fr_light_font150", false)
