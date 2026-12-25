package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentActions
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.TestPayments
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 E2: the purchase card — the exact amount on « Payer », nothing paid before that tap, then « Payé ». */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Pay020UiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "")
    private val action = AgentActions.parseBlock("""{"kind":"pay","title":"Deux places pour Dune","amount":"37.90","currency":"EUR","merchant":"cinema.example"}""")!!

    @Test fun exactAmountThenPaidOnlyOnTheTap() {
        val dir = kotlin.io.path.createTempDirectory("pay").toFile()
        val p = TestPayments(InMemorySecretVault(), java.io.File(dir, "p.json")).apply { addCard("4242424242424242") }
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalChatAgent provides jules, LocalTestPayments provides p) { PayActionCard(action, "m#0") } }
        }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Visa •••• 4242 · mode test").assertExists() }.isSuccess }
        compose.onNodeWithTag(PAY_BUTTON_TAG).assertExists()
        compose.onNodeWithText("Payer 37,90", substring = true).assertExists()
        assertTrue(p.receipts().isEmpty())
        compose.onNodeWithTag(PAY_BUTTON_TAG).performClick()
        compose.waitUntil(5_000) { p.receipts().isNotEmpty() }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithTag(PAY_DONE_TAG).assertExists() }.isSuccess }
        assertEquals(3_790L, p.receipts().single().amountCents)
        assertEquals("a1", p.receipts().single().agentId)
    }

    @Test fun withoutACardPayerIsOff() {
        val dir = kotlin.io.path.createTempDirectory("pay").toFile()
        val p = TestPayments(InMemorySecretVault(), java.io.File(dir, "p.json"))
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalChatAgent provides jules, LocalTestPayments provides p) { PayActionCard(action, "m#0") } }
        }
        compose.onNodeWithTag(PAY_BUTTON_TAG).assertIsNotEnabled()
        compose.onNodeWithText("Ajoute une carte de test dans le Coffre pour payer.").assertExists()
    }
}
