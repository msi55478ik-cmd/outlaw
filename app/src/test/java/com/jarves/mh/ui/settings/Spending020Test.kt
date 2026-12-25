package com.jarves.mh.ui.settings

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
import com.jarves.mh.outlaw.vault.PayOutcome
import com.jarves.mh.outlaw.vault.PayRequest
import com.jarves.mh.outlaw.vault.TestPayments
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.myagents.LocalTestPayments
import com.jarves.mh.ui.myagents.PAY_BUTTON_TAG
import com.jarves.mh.ui.myagents.PayActionCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot AE: « Dépenses du mois », the month's ceiling (blocks, said in the chat), report, erase twice-confirmed. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Spending020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun payments() = TestPayments(InMemorySecretVault(), File(kotlin.io.path.createTempDirectory("spend").toFile(), "p.json")).apply { addCard("4242424242424242") }

    @Test fun spendingIsGroupedByAgentAndTheMonthCeilingBlocks() {
        val p = payments()
        assertTrue(p.pay(PayRequest("a", "Places", "cinema", 4_000)) is PayOutcome.Paid)
        assertTrue(p.pay(PayRequest("b", "Livre", "librairie", 2_000)) is PayOutcome.Paid)
        assertEquals(mapOf("a" to 4_000L, "b" to 2_000L), p.spentThisMonthByAgent())
        p.monthCapCents = 7_000
        val out = p.pay(PayRequest("b", "Thé", "boutique", 1_500))
        assertEquals(PayOutcome.OverMonth(7_000, 6_000), out)
        assertEquals(2, p.receipts().size)
        p.monthCapCents = 0
        assertTrue(p.pay(PayRequest("b", "Thé", "boutique", 1_500)) is PayOutcome.Paid)
    }

    @Test fun theCeilingIsSaidOnTheCardInTheChatAndPayStaysOff() {
        val p = payments().apply { monthCapCents = 1_000 }
        val action = AgentActions.parseBlock("""{"kind":"pay","title":"Deux places","amount":"37.90","currency":"EUR","merchant":"cinema.example"}""")!!
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalChatAgent provides PersonalAgent("a1", "Jules", ""), LocalTestPayments provides p) { PayActionCard(action, "m#0") } }
        }
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("Visa •••• 4242 · mode test").assertExists() }.isSuccess }
        compose.onNodeWithTag(PAY_BUTTON_TAG).performClick()
        compose.waitUntil(5_000) { runCatching { compose.onNodeWithText("plafond du mois", substring = true).assertExists() }.isSuccess }
        compose.onNodeWithTag(PAY_BUTTON_TAG).assertIsNotEnabled()
        assertTrue(p.receipts().isEmpty())
    }

    @Test fun thePageShowsBarsAndTheCeilingChoiceWithoutJargon() {
        var cap = -1L
        compose.setContent {
            ScreenshotFrame(false) { SpendingPage(listOf(SpendLine("Jules", 3_790), SpendLine("Todd", 1_200)), 0, onCap = { cap = it }, onBack = {}, onReport = {}, onErase = {}) }
        }
        compose.onNodeWithText("Dépenses du mois").assertExists()
        compose.onNodeWithTag(SPENDING_BAR_TAG + 0).assertExists()
        compose.onNodeWithText("Aucun").assertExists()
        compose.onNodeWithTag(SPENDING_CAP_TAG + 15_000).performClick()
        assertEquals(15_000L, cap)
        val words = listOf("cents", "API", "token", "null", "Exception")
        words.forEach { compose.onNodeWithText(it, substring = true).assertDoesNotExist() }
    }

    @Test fun theReportShowsNoTechnicalTextOnScreen() {
        var sent = ""
        compose.setContent { ScreenshotFrame(false) { ReportProblemSheet(onSend = { sent = it }, onCancel = {}) } }
        listOf("Exception", "logcat", "stack", "at com.", "Error:").forEach { compose.onNodeWithText(it, substring = true).assertDoesNotExist() }
        compose.onNodeWithText("Envoyer").performClick()
        assertEquals("", sent)
        val src = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, "java/com/jarves/mh/ui/SettingsScreen.kt").readText()
        val block = src.substringAfter("SettingsPage.SPENDING -> {").substringBefore("SettingsPage.LINUX ->")
        assertFalse("the report text never reaches the screen", block.contains("report.text"))
    }

    @Test fun eraseAsksTwiceBeforeAnything() {
        var erased = 0
        compose.setContent { ScreenshotFrame(false) { SpendingPage(emptyList(), 0, onCap = {}, onBack = {}, onReport = {}, onErase = { erased++ }) } }
        compose.onNodeWithTag(ERASE_ALL_TAG).performClick()
        compose.onNodeWithText("Effacer toutes tes données\u202f?").assertExists()
        compose.onNodeWithText("Continuer").performClick()
        assertEquals(0, erased)
        compose.onNodeWithText("C’est définitif").assertExists()
        compose.onNodeWithText("Tout effacer").performClick()
        assertEquals(1, erased)
    }
}
