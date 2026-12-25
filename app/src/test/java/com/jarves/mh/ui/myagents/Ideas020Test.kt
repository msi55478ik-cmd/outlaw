package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentIdea
import com.jarves.mh.outlaw.agents.Ideas
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 lot S: one proposal with its reason, the yes only sends words, « moins / plus / stop » are understood. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Ideas020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun parsesAnIdeaWithItsReason() {
        val i = AgentCards.parse("outlaw-idea", """{"title":"Je peux répondre à Marc","why":"J’ai vu son mail de 9 h.","action":"Répondre"}""") as AgentIdea
        assertEquals("Répondre", i.action)
        assertNull(AgentCards.parse("outlaw-idea", """{"title":"Sans raison"}"""))
        assertTrue(AgentCards.briefHints(emptyList()).contains("une seule à la fois"))
    }

    @Test fun neverOnAnEmptyChatNeverWhenStopped() {
        assertFalse(Ideas.allowed(Ideas.Level.NORMAL, personMessages = 0))
        assertTrue(Ideas.allowed(Ideas.Level.NORMAL, personMessages = 1))
        assertFalse(Ideas.allowed(Ideas.Level.STOP, personMessages = 5))
    }

    @Test fun lessMoreStopAreUnderstood() {
        assertEquals(Ideas.Level.LESS, Ideas.levelFrom("Moins d’idées stp"))
        assertEquals(Ideas.Level.MORE, Ideas.levelFrom("plus d'idées !"))
        assertEquals(Ideas.Level.STOP, Ideas.levelFrom("Stop les idées"))
        assertEquals(Ideas.Level.STOP, Ideas.levelFrom("arrête avec tes idées"))
        assertNull(Ideas.levelFrom("Réserve une table pour 2"))
    }

    @Test fun theActionOnlySendsTheYesAndStopHidesIt() {
        val sent = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalAgentCardHandler provides AgentCardHandler(onAnswer = { sent += it; true })) {
                    AgentIdeaCard(AgentIdea("Je peux payer la facture EDF", "J’ai vu la facture du 2 nov.", "Payer"))
                }
            }
        }
        assertTrue(sent.isEmpty())
        compose.onNodeWithTag(AGENT_IDEA_YES_TAG).performClick()
        assertEquals(listOf("Oui, vas-y\u202f: Je peux payer la facture EDF"), sent)
        compose.onNodeWithText("Tu as dit oui").assertExists()
    }

    @Test fun stoppedIdeasDoNotShow() {
        Ideas.setLevel(ApplicationProvider.getApplicationContext(), Ideas.Level.STOP)
        compose.setContent { ScreenshotFrame(false) { AgentIdeaCard(AgentIdea("x", "y", null)) } }
        compose.onNodeWithTag(AGENT_IDEA_CARD_TAG).assertDoesNotExist()
        Ideas.setLevel(ApplicationProvider.getApplicationContext(), Ideas.Level.NORMAL)
    }
}
