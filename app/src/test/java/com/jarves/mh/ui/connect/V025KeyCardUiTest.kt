package com.jarves.mh.ui.connect

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.vault.KeyCheck
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 0.2.5 key card (inspi/CARTE_CLE_025.md « À copier », Hark base, Guest 15:06 « 1 »): one step, inline, NASA-blue « Enregistrer ». */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025KeyCardUiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val key = "nvapi-1a2b3c4d5e6f7g8h9i0j"
    private val r = SecretRequest("Nvidia", "Clé API", "Pour générer des images avec Nvidia.", SecretRequest.Kind.API_KEY, "user", "nvidia", host = "integrate.api.nvidia.com")
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { nd -> nd.config[SemanticsProperties.Text].map { it.text } }
    private fun tag(t: String) = compose.onNode(hasTestTag(t), useUnmergedTree = true)

    private fun show(verdict: KeyCheck.Verdict, stored: MutableList<String> = mutableListOf()) {
        compose.setContent {
            ScreenshotFrame(false) {
                ApiKeyCard(r, KeyCardActions(check = { _, _ -> verdict }, store = { _, v -> stored += String(v); v.fill('\u0000'); true }, cancel = {}, replace = {}))
            }
        }
        compose.waitForIdle()
    }

    @Test fun oneStepCardLikeHark() {
        show(KeyCheck.Verdict.OK)
        val all = texts()
        assertTrue(all.toString(), all.contains("Clé API Nvidia"))
        assertTrue(all.toString(), all.contains("Pour générer des images avec Nvidia."))
        assertTrue(all.toString(), all.contains("integrate.api.nvidia.com"))
        assertTrue(all.toString(), all.any { it.contains("Protégé par Outlaw") })
        tag(KEY_CARD_FIELD_TAG).assertExists()
        tag(KEY_CARD_EYE_TAG).assertExists()
        tag(KEY_CARD_PASTE_TAG).assertExists()
        tag(KEY_CARD_CLOSE_TAG).assertExists()
        tag(KEY_CARD_SAVE_TAG).assertIsNotEnabled()
        tag(KEY_CARD_FIELD_TAG).performTextInput(key)
        tag(KEY_CARD_SAVE_TAG).assertIsEnabled()
    }

    @Test fun savedFoldsToOneLineWithReplaceAndNoReveal() {
        val stored = mutableListOf<String>()
        show(KeyCheck.Verdict.OK, stored)
        tag(KEY_CARD_FIELD_TAG).performTextInput(key)
        tag(KEY_CARD_SAVE_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf(key), stored)
        val all = texts()
        assertTrue(all.toString(), all.any { it.contains("Clé Nvidia enregistrée") && it.contains("••••9i0j") })
        assertTrue(all.toString(), all.contains("Remplacer"))
        assertFalse("never the key on screen: $all", all.any { it.contains(key.take(8)) })
        tag(KEY_CARD_EYE_TAG).assertDoesNotExist()
    }

    @Test fun aRefusedKeyIsSaidAndKept() {
        val stored = mutableListOf<String>()
        show(KeyCheck.Verdict.REJECTED, stored)
        tag(KEY_CARD_FIELD_TAG).performTextInput(key)
        tag(KEY_CARD_SAVE_TAG).performClick()
        compose.waitForIdle()
        assertTrue(stored.isEmpty())
        assertTrue(texts().toString(), texts().any { it.contains("Cette clé ne marche pas avec Nvidia") })
        assertFalse("no « Enregistrer quand même » on a refused key", texts().any { it.contains("quand même") })
        tag(KEY_CARD_SAVE_TAG).assertIsEnabled()
    }

    @Test fun unreachableOffersSaveAnyway() {
        val stored = mutableListOf<String>()
        show(KeyCheck.Verdict.UNREACHABLE, stored)
        tag(KEY_CARD_FIELD_TAG).performTextInput(key)
        tag(KEY_CARD_SAVE_TAG).performClick()
        compose.waitForIdle()
        assertTrue(texts().toString(), texts().any { it.contains("Impossible de vérifier pour l’instant") })
        tag(KEY_CARD_SAVE_ANYWAY_TAG).performClick()
        compose.waitForIdle()
        assertEquals(listOf(key), stored)
    }

    @Test fun theChatAsksWithThisCardAndTheButtonIsTheAccent() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val chat = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("an API key request shows the one-step card", chat.contains("com.jarves.mh.ui.connect.ApiKeyCard("))
        val card = File(main, "com/jarves/mh/ui/connect/ApiKeyCard.kt").readText()
        assertTrue("the agent's purpose keeps its own direction in RTL", card.contains("textDirection = androidx.compose.ui.text.style.TextDirection.Content"))
        assertTrue("« Enregistrer » is the NASA-blue action colour", card.contains("containerColor = if (tonal) c.surfaceOverlay else c.primary") && !card.contains("Color(0xFF000000)"))
        assertFalse("no log of anything on the key card", card.contains("Log."))
        val res = listOf("values", "values-fr", "values-ar", "values-es", "values-hi", "values-ru", "values-zh").map { File(main.parentFile, "res/$it/strings_v025.xml").readText() }
        res.forEach { assertTrue("7 languages", it.contains("v025_key_title")) }
    }
}
