package com.jarves.mh.ui.connect

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.tool.builtin.RequestSecretTool
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * OUTLAW 0.2.0 « carte sécurisée » (Muse refs): a key request is a connector card (never a text field in the thread);
 * « Associer » opens « Stockage sécurisé »; « Ajouter » hands the typed value to the vault save only — it never shows in
 * the rendered text, and the card then reads « Associé ».
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ConnectorKeyCard020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val fake = "nvapi-FAKE-0000-not-a-real-key"
    private val nvidia = SecretRequest("NVIDIA", "", "générer des images", SecretRequest.Kind.API_KEY, "user", "nvidia", host = "integrate.api.nvidia.com")

    private fun allText(): String = compose.onAllNodes(androidx.compose.ui.test.isRoot().not().or(androidx.compose.ui.test.isRoot()), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n ->
            n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
                (if (n.config.contains(SemanticsProperties.EditableText)) listOf(n.config[SemanticsProperties.EditableText].text) else emptyList())
        }.joinToString(" | ")

    @Test fun theCardHasNoTextFieldAndSaysConnector() {
        compose.setContent { ScreenshotFrame(true) { ConnectorKeyCard(nvidia, associated = false, onAssociate = {}) } }
        compose.onNodeWithText("Nvidia").assertExists()
        compose.onNodeWithText("Connecteur").assertExists()
        compose.onNodeWithText("Ce que tu saisis va directement au coffre, je ne le vois jamais.").assertExists()
        compose.onNodeWithTag(CONNECTOR_KEY_ASSOCIATE_TAG).assertExists()
        assertEquals("no field on the card", 0, compose.onAllNodes(androidx.compose.ui.test.hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun addGivesTheValueToTheVaultSaveOnlyAndItNeverRenders() {
        val saved = mutableListOf<String>()
        compose.setContent { ScreenshotFrame(true) { ConnectorKeySheetContent(nvidia, onAdd = { saved += String(it); true }, onCancel = {}) } }
        compose.onNodeWithText("Stockage sécurisé").assertExists()
        compose.onNodeWithText("integrate.api.nvidia.com").assertExists()
        compose.onNodeWithTag(CONNECTOR_KEY_FIELD_TAG).performTextInput(fake)
        assertFalse("the field is masked", allText().contains(fake))
        compose.onNodeWithTag(CONNECTOR_KEY_ADD_TAG).performClick()
        assertEquals(listOf(fake), saved)
        assertFalse("wiped after Ajouter", allText().contains(fake))
    }

    @Test fun associatedReadsDone() {
        compose.setContent { ScreenshotFrame(false) { ConnectorKeyCard(nvidia, associated = true, onAssociate = {}) } }
        compose.onNodeWithTag(CONNECTOR_KEY_DONE_TAG).assertExists()
        compose.onNodeWithText("Associé").assertExists()
        compose.onNodeWithTag(CONNECTOR_KEY_ASSOCIATE_TAG).assertDoesNotExist()
    }

    @Test fun theToolTakesOnlyABareHostAndTheChatUsesTheOneSecretPath() {
        assertEquals("integrate.api.nvidia.com", RequestSecretTool.hostOf("https://integrate.api.nvidia.com/v1/chat"))
        assertNull(RequestSecretTool.hostOf("not a host; rm -rf /"))
        assertNull(RequestSecretTool.hostOf(""))
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val chat = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        val add = chat.substringAfter("com.jarves.mh.ui.connect.ConnectorKeySheet(").substringBefore("onCancel =")
        assertTrue("the sheet stores through the vault card's save, nothing else", add.contains("vaultActions.trySave?.invoke(r, chars)"))
        assertFalse("the value never goes to the messages or the composer", add.contains("onSend") || add.contains("prompt") || add.contains("messages +"))
    }
}
