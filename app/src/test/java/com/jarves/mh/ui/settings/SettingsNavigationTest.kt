package com.jarves.mh.ui.settings

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.readyState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** S4: every new Réglages row opens or does its real thing (no dead rows), and « Auto » is never one tap away (A2). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class SettingsNavigationTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)

    private fun scrollTo(text: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text))
    }

    private fun openAbout() {
        scrollTo(s(R.string.d6_st_about))
        compose.onNode(hasText(s(R.string.d6_st_about)) and hasClickAction()).performClick()
    }

    @Test fun moteursIsATabNotAReglagesRow() {
        // DSP-B (LAYOUT_PLAN §5): Moteurs is a top-level tab of the shell (ui.nav tests open it); the Réglages root
        // no longer duplicates it with a row — no clickable « Moteurs » node on the root.
        compose.setContent { S4Settings(readyState()) }
        compose.onAllNodes(hasText(s(R.string.s4_engines_row)) and hasClickAction()).assertCountEquals(0)
    }

    @Test fun approvalsRowHasNoSummaryAndOpensTheLevelsPage() {
        compose.setContent { S4Settings(readyState()) }
        // Critic F1 M1 (root decision): no summary under the row any more — it summed the removed A2 modes.
        compose.onNodeWithText(s(R.string.s4_mode_demander), substring = true).assertDoesNotExist()
        // Critic F1 N-R2-2: the row carries its title and no other text at all.
        val rowTexts = compose.onNode(hasText(s(R.string.s4_approvals_row)) and hasClickAction()).fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text].map { it.text }
        assertEquals(listOf(s(R.string.s4_approvals_row)), rowTexts)
        compose.onNodeWithText(s(R.string.s4_approvals_row)).performClick()
        // beta-4 F1: the row opens the levels page (the A2 « Demander / Plan / Auto » picker page is gone).
        compose.onNodeWithText(s(R.string.s4_approvals_section_modes)).assertExists()
        compose.onNode(hasText("Boutique") and isHeading()).assertExists()
        compose.onNodeWithText(s(R.string.appr_default_section)).assertExists()
    }

    /** 2.2 (Guest 11:30 « Ça sert à quoi »): no « Réseau et données » section, no Mode Sobre switch in Réglages. */
    @Test fun noNetworkAndDataSection() {
        compose.setContent { S4Settings(readyState()) }
        // Where the section stood: between Linux and Apparence.
        scrollTo(s(R.string.s4_sec_appearance_language))
        for (gone in listOf("Réseau et données", "Mode Sobre", "Météo réseau", "Remettre à zéro")) {
            assertEquals(gone, 0, compose.onAllNodesWithText(gone, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    @Test fun updatesCheckThenInstall() {
        var checks = 0
        var installs = 0
        compose.setContent {
            S4Settings(
                readyState(),
                updates = UpdatesUi(versionName = "1.0.0", availableVersion = "1.0.1", onCheck = { checks++ }, onInstall = { installs++ }),
            )
        }
        // DSP-B2: the update rows live on the pushed « À propos » page.
        openAbout()
        scrollTo(s(R.string.s4_update_check))
        compose.onNodeWithText(s(R.string.s4_update_check)).performClick()
        assertEquals(1, checks)
        scrollTo(s(R.string.s4_update_install))
        compose.onNodeWithText(s(R.string.s4_update_install)).performClick()
        assertEquals(1, installs)
    }

    @Test fun advancedKeepsTheOldRows() {
        compose.setContent { S4Settings(readyState()) }
        openAbout() // DSP-B2: licences sit on the pushed « À propos » page.
        scrollTo(s(R.string.d6_st_licences))
        compose.onNodeWithText(s(R.string.d6_st_licences)).performClick()
        // The licences dialog opened (the old À propos row is still real).
        org.junit.Assert.assertTrue(compose.onAllNodesWithText(s(R.string.d6_st_licences)).fetchSemanticsNodes().size >= 2)
    }
}
