package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentActions
import com.jarves.mh.outlaw.agents.HatchProposal
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 « Éclore » EC1–EC3, screen half: three questions, the card, nothing created before « Créer ». */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Hatch020UiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun answer(text: String) {
        compose.onNodeWithTag(AGENT_TASK_FIELD_TAG).performTextInput(text)
        compose.onNodeWithContentDescription("Donner la tâche").performClick()
        compose.waitForIdle()
    }

    @Test fun threeQuestionsThenTheCardAndOnlyCreerCreates() {
        val created = mutableListOf<HatchProposal>()
        compose.setContent {
            ScreenshotFrame(false) { HatchScreen(setOf("Jules"), emptyList(), onCancel = {}, onManual = {}, onCreate = { created += it }) }
        }
        compose.onNodeWithText("Bonjour. À quoi va servir ton nouvel agent\u202F?").assertExists()
        compose.onNodeWithTag(HATCH_CARD_TAG).assertDoesNotExist()
        answer("Trier mes mails chaque matin")
        compose.onNodeWithText("Qu’est-ce qu’il ne doit jamais faire\u202F?").assertExists()
        answer("répondre à ma place ; supprimer")
        compose.onNodeWithText("À quels dossiers ou outils a-t-il droit\u202F?").assertExists()
        assertEquals("nothing is created while it asks", 0, created.size)
        answer("Ma boîte mail")
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(HATCH_CREATE_TAG))
        compose.onNodeWithText("Ne fait jamais").assertExists()
        compose.onNodeWithText("Répondre à ma place").assertExists()
        compose.onNodeWithText("Internet, clés et dossiers hors projet\u202F: il demande à chaque fois.").assertExists()
        assertEquals(0, created.size)
        compose.onNodeWithTag(HATCH_CREATE_TAG).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, created.size)
        assertEquals(listOf("Répondre à ma place", "Supprimer"), created.single().never)
    }

    @Test fun theFullFormIsOneTapAway() {
        var manual = 0
        compose.setContent { ScreenshotFrame(false) { HatchScreen(emptySet(), emptyList(), onCancel = {}, onManual = { manual++ }, onCreate = {}) } }
        compose.onNodeWithTag(HATCH_MANUAL_TAG).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, manual)
    }

    @Test fun anAgentsProposalCreatesOnlyOnCreer() {
        val action = AgentActions.parseBlock("""{"kind":"agent","title":"Factures","name":"Facto","body":"Range les factures","never":["payer"]}""")!!
        val made = mutableListOf<HatchProposal>()
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalAgentCreator provides { p -> made += p; "new-id" }) {
                    HatchActionCard(action, "m1#0")
                }
            }
        }
        compose.onNodeWithText("Outlaw propose un nouvel agent").assertExists()
        compose.onNodeWithText("Facto").assertExists()
        assertEquals(0, made.size)
        compose.onNodeWithTag(HATCH_CREATE_TAG).performClick()
        assertEquals(1, made.size)
        compose.onNodeWithText("Créé · Facto").assertExists()
        compose.onNodeWithTag(HATCH_CREATE_TAG).assertDoesNotExist()
    }

    @Test fun pasMaintenantNeverCreates() {
        val action = AgentActions.parseBlock("""{"kind":"agent","title":"Factures","name":"Facto","body":"Range les factures"}""")!!
        var made = 0
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalAgentCreator provides { _ -> made++; "x" }) { HatchActionCard(action, "m2#0") }
            }
        }
        compose.onNodeWithTag(HATCH_LATER_TAG).performClick()
        assertEquals(0, made)
        compose.onNodeWithText("Pas créé").assertExists()
    }

    @Test fun theAgentPageListsWhatItNeverDoes() {
        compose.setContent { ScreenshotFrame(false) { AgentPermissionsSection(emptyList(), never = listOf("Payer", "Supprimer des fichiers")) {} } }
        compose.onNodeWithTag(AGENT_NEVER_TAG).assertExists()
        compose.onNodeWithText("Ne fait jamais").assertExists()
        compose.onNodeWithText("Supprimer des fichiers").assertExists()
    }
}
