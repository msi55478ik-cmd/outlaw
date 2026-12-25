package com.jarves.mh.ui.f5

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.approval.VAULT_CARD_ERROR_TAG
import com.jarves.mh.ui.approval.VaultCard
import com.jarves.mh.ui.approval.VaultCardActions
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P1 #30: when the Keystore refused « Mettre au coffre », the field emptied and the card stayed with no word.
 * Red on beta 3: no error line existed (the failure was only logged).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5VaultSaveTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val req = SecretRequest(service = "OpenAI", label = "Clé API", purpose = "Générer des images", kind = SecretRequest.Kind.API_KEY, namespace = "user", slot = "openai")

    @Test fun aRefusedSaveSaysSoAndTypingAgainClearsIt() {
        var tries = 0
        compose.setContent {
            ScreenshotFrame(false) {
                VaultCard(req, VaultCardActions(save = { _, v -> v.fill('\u0000') }, cancel = {}, trySave = { _, v -> v.fill('\u0000'); tries++; false }))
            }
        }
        compose.onNodeWithTag("vault_card_field").performTextInput("sk-123")
        compose.onNodeWithTag("vault_card_save").performClick()
        assertEquals(1, tries)
        compose.onNodeWithTag(VAULT_CARD_ERROR_TAG).assertExists()
        compose.onNodeWithText("Pas enregistrée, réessaie").assertExists()
        compose.onNodeWithTag("vault_card_field").performTextInput("sk-456")
        compose.onNodeWithTag(VAULT_CARD_ERROR_TAG).assertDoesNotExist()
    }

    @Test fun aStoredSaveShowsNoError() {
        compose.setContent {
            ScreenshotFrame(false) {
                VaultCard(req, VaultCardActions(save = { _, v -> v.fill('\u0000') }, cancel = {}, trySave = { _, v -> v.fill('\u0000'); true }))
            }
        }
        compose.onNodeWithTag("vault_card_field").performTextInput("sk-123")
        compose.onNodeWithTag("vault_card_save").performClick()
        compose.onNodeWithTag(VAULT_CARD_ERROR_TAG).assertDoesNotExist()
    }
}
