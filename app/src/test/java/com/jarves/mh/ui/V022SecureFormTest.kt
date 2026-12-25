package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.smartui.SmartUi
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.approval.SECURE_KEY_SAVED_TAG
import com.jarves.mh.ui.approval.VaultCard
import com.jarves.mh.ui.approval.VaultCardActions
import com.jarves.mh.ui.smartui.LocalSmartUiVault
import com.jarves.mh.ui.smartui.SMART_UI_SECRET_TAG
import com.jarves.mh.ui.smartui.SMART_UI_SEND_TAG
import com.jarves.mh.ui.smartui.SmartUiView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** 0.2.2 (Guest 3 Nov « Revoit les cartes sécuriser copie Meta Muse »): the agent's key form, as Guest saw it. */
internal const val V022_NVIDIA_FORM = """{"v":1,"type":"form","id":"nvidia","title":"Configuration Clé API NVIDIA","fields":[
{"id":"api_key","label":"Clé API NVIDIA","kind":"text","placeholder":"nvapi-…","value":"nvapi-leaked"},
{"id":"scope","label":"Portée","kind":"choice","options":["Ce projet","Tous les projets","Cette session"],"value":"Ce projet"},
{"id":"keep","label":"Garder après redémarrage","kind":"toggle","value":true}],"submit":"Enregistrer la clé en toute sécurité"}"""

internal const val V022_NVIDIA_FORM_AR = """{"v":1,"type":"form","id":"nvidia","title":"إعداد مفتاح API لـ NVIDIA","fields":[
{"id":"api_key","label":"مفتاح NVIDIA","kind":"secret"},
{"id":"scope","label":"النطاق","kind":"choice","options":["هذا المشروع","كل المشاريع","هذه الجلسة"],"value":"هذا المشروع"}],"submit":"حفظ"}"""

internal val V022_KEY_REQUEST = SecretRequest(
    service = "NVIDIA", label = "Clé API", purpose = "Pour lancer les modèles NVIDIA depuis ce projet.", kind = SecretRequest.Kind.API_KEY,
    namespace = "user", slot = "nvidia", host = "integrate.api.nvidia.com", projectName = "site-vitrine", id = "v022-req",
)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022SecureFormTest : ScreenshotBase() {
    private fun form(json: String = V022_NVIDIA_FORM) = SmartUi.parse(json)!!.blocks.single() as SmartUi.Form

    @Test fun aKeyFieldIsSecretWhateverTheAgentCalledIt() {
        val f = form()
        assertTrue(SmartUi.isSecretForm(f))
        val key = f.fields.first { it.id == "api_key" }
        assertTrue(key.secret)
        assertNull("an agent never pre-fills a key", key.value)
        assertFalse(f.fields.first { it.id == "scope" }.secret)
        assertEquals("NVIDIA", SmartUi.serviceOf(f))
        listOf("Clé API NVIDIA", "api_key", "Token GitHub", "Mot de passe", "OPENAI_API_KEY", "Secret").forEach { assertTrue(it, SmartUi.looksSecret(it)) }
        listOf("Keyboard layout", "Nom du projet", "Monkey", "Portée", "Clément").forEach { assertFalse(it, SmartUi.looksSecret(it)) }
    }

    @Test fun theAnswerNeverCarriesTheKey() {
        val f = form()
        val text = SmartUi.answer(f, mapOf("api_key" to "nvapi-SECRET-123456", "scope" to "Ce projet", "keep" to "true"))
        assertFalse(text, text.contains("nvapi-SECRET"))
        assertTrue(text, text.contains("Ce projet"))
    }

    @Test fun saveStoresInTheVaultAndSendsOnlyThatItIsStored() {
        val vault = InMemorySecretVault()
        val sent = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalSmartUiVault provides vault) { SmartUiView(SmartUi.parse(V022_NVIDIA_FORM)!!, onAnswer = { sent += it; true }) }
            }
        }
        compose.onNodeWithText("Configuration Clé API NVIDIA").assertDoesNotExist()
        compose.onNodeWithTag(SMART_UI_SECRET_TAG).performTextInput("nvapi-SECRET-a1b2")
        compose.onNodeWithTag(SMART_UI_SEND_TAG).performClick()
        assertEquals(1, sent.size)
        assertFalse(sent[0], sent[0].contains("SECRET"))
        assertTrue(sent[0], sent[0].contains("dans le Coffre"))
        val stored = vault.list().single()
        assertEquals("nvapi-SECRET-a1b2", String(vault.resolve(stored.handle)!!))
        compose.onNodeWithTag(SECURE_KEY_SAVED_TAG).assertExists()
        compose.onNodeWithText("Clé NVIDIA enregistrée").assertExists()
        compose.onNodeWithText("\u2066••••a1b2\u2069").assertExists()
    }

    @Test fun theVaultCardFoldsOnceSaved() {
        compose.setContent {
            ScreenshotFrame(false) { VaultCard(V022_KEY_REQUEST, VaultCardActions(save = { _, v -> v.fill('\u0000') }, cancel = {}, trySave = { _, v -> v.fill('\u0000'); true })) }
        }
        compose.onNodeWithTag("vault_card_field").performTextInput("nvapi-0123456789wxyz")
        compose.onNodeWithTag("vault_card_save").performClick()
        compose.onNodeWithText("Clé NVIDIA enregistrée").assertExists()
        compose.onNodeWithText("\u2066••••wxyz\u2069").assertExists()
        compose.onNodeWithText("nvapi-0123456789wxyz").assertDoesNotExist()
    }

    /** Root decision: the key goes into the engine's launch environment under the name the form asked for, never into a prompt. */
    @Test fun aSavedKeyReachesTheEngineEnvironmentAndNeverItsPrompt() {
        val vault = InMemorySecretVault()
        val store = com.jarves.mh.outlaw.vault.EngineKeyEnv.MemoryStore()
        val sent = mutableListOf<String>()
        val json = V022_NVIDIA_FORM.replace("\"id\":\"api_key\"", "\"id\":\"api_key\",\"env\":\"NVIDIA_API_KEY\"")
        val engine = com.jarves.mh.ui.smartui.SmartUiKeyEngine(com.jarves.mh.outlaw.vault.EngineKeyEnv.ANTIGRAVITY, "Antigravity", store)
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalSmartUiVault provides vault, com.jarves.mh.ui.smartui.LocalSmartUiKeyEngine provides engine) {
                    SmartUiView(SmartUi.parse(json)!!, onAnswer = { sent += it; true })
                }
            }
        }
        compose.onNodeWithTag(SMART_UI_SECRET_TAG).performTextInput("nvapi-SECRET-a1b2")
        compose.onNodeWithTag(SMART_UI_SEND_TAG).performClick()
        val env = com.jarves.mh.outlaw.vault.EngineKeyEnv.environment(store, vault, "antigravity")
        assertEquals(mapOf("NVIDIA_API_KEY" to "nvapi-SECRET-a1b2"), env)
        assertTrue(com.jarves.mh.outlaw.vault.EngineKeyEnv.environment(store, vault, "codex").isEmpty())
        // The transcript (the answer) and the agent's prompt carry the name at most, never the value.
        assertFalse(sent.single(), sent.single().contains("SECRET"))
        val prompt = com.jarves.mh.runtime.antigravityWorkspacePrompt("p", "salut", keyNames = env.keys)
        assertTrue(prompt, prompt.contains("La clé NVIDIA_API_KEY est disponible dans l'environnement"))
        assertFalse(prompt, prompt.contains("nvapi-SECRET"))
        compose.onNodeWithText("Utilisée par Antigravity").assertExists()
        compose.onNodeWithTag(com.jarves.mh.ui.smartui.SMART_UI_KEY_USED_TAG + "_remove").performClick()
        assertTrue(com.jarves.mh.outlaw.vault.EngineKeyEnv.environment(store, vault, "antigravity").isEmpty())
        compose.onNodeWithText("Utilisée par Antigravity").assertDoesNotExist()
    }

    @Test fun keyNamesAreSafeAndAForgottenKeyIsDropped() {
        listOf("PATH", "LD_PRELOAD", "home", "1KEY", "A").forEach { assertFalse(it, com.jarves.mh.outlaw.vault.EngineKeyEnv.validName(it)) }
        assertEquals("NVIDIA_API_KEY", com.jarves.mh.outlaw.vault.EngineKeyEnv.nameFor(null, "NVIDIA"))
        assertEquals("OPENAI_API_KEY", com.jarves.mh.outlaw.vault.EngineKeyEnv.nameFor("OPENAI_API_KEY", "x"))
        assertEquals("NVIDIA_API_KEY", com.jarves.mh.outlaw.vault.EngineKeyEnv.nameFor("PATH", "NVIDIA"))
        val vault = InMemorySecretVault()
        val store = com.jarves.mh.outlaw.vault.EngineKeyEnv.MemoryStore()
        val h = vault.store("user", "nvidia", "Clé", "k-123".toCharArray(), "NVIDIA")
        com.jarves.mh.outlaw.vault.EngineKeyEnv.bind(store, "antigravity", "NVIDIA_API_KEY", h, "NVIDIA")
        vault.remove(h)
        assertTrue(com.jarves.mh.outlaw.vault.EngineKeyEnv.environment(store, vault, "antigravity").isEmpty())
        assertTrue(store.all().isEmpty())
        assertNull(com.jarves.mh.outlaw.vault.EngineKeyEnv.promptNote(emptyList()))
    }
}
