package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentRoutineOffer
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.2.3 (8): « Envoyer » only asks the agent (never sends by itself); « Créer la routine » books once; « Pas maintenant » books nothing. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V023DraftRoutineUiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val draft = AgentCards.parse("outlaw-draft", "{\"to\":\"marie@exemple.fr\",\"subject\":\"Devis\",\"body\":\"Bonjour Marie\"}")!!
    private val routine = AgentCards.parse("outlaw-routine", "{\"title\":\"Résumé du matin\",\"prompt\":\"Résume mes mails\",\"repeat\":\"daily\",\"hour\":8}")!!

    private class Fake : AgentRoutineOffers {
        val booked = mutableListOf<AgentRoutineOffer>()
        override fun create(offer: AgentRoutineOffer): Boolean { if (offer !in booked) booked += offer; return true }
        override fun created(offer: AgentRoutineOffer) = offer in booked
    }

    @Test fun sendAsksTheAgentOnce() {
        val said = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalAgentCardHandler provides AgentCardHandler(onAnswer = { said += it; true })) { AgentCardView(draft) }
            }
        }
        compose.onNodeWithTag(GENUI_DRAFT_SEND_TAG).performClick()
        assertEquals(listOf("Envoie ce brouillon."), said)
        compose.onNodeWithTag(GENUI_DRAFT_SEND_TAG).assertDoesNotExist()
    }

    @Test fun ignoreSaysNothing() {
        val said = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalAgentCardHandler provides AgentCardHandler(onAnswer = { said += it; true })) { AgentCardView(draft) }
            }
        }
        compose.onNodeWithTag(GENUI_DRAFT_IGNORE_TAG).performClick()
        assertEquals(emptyList<String>(), said)
        compose.onNodeWithText("Brouillon ignoré").assertExists()
    }

    @Test fun createBooksTheRoutineOnceAndNotNowBooksNothing() {
        val fake = Fake()
        compose.setContent { ScreenshotFrame(false) { CompositionLocalProvider(LocalAgentRoutineOffers provides fake) { AgentCardView(routine) } } }
        compose.onNodeWithText("Chaque jour · 08:00").assertExists()
        compose.onNodeWithTag(GENUI_ROUTINE_CREATE_TAG).performClick()
        assertEquals(1, fake.booked.size)
        compose.onNodeWithText("Routine créée · Chaque jour · 08:00").assertExists()
    }

    @Test fun notNowBooksNothing() {
        val fake = Fake()
        compose.setContent { ScreenshotFrame(false) { CompositionLocalProvider(LocalAgentRoutineOffers provides fake) { AgentCardView(routine) } } }
        compose.onNodeWithTag(GENUI_ROUTINE_LATER_TAG).performClick()
        assertEquals(0, fake.booked.size)
    }
}
