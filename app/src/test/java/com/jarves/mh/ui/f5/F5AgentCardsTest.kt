package com.jarves.mh.ui.f5

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentAction
import com.jarves.mh.outlaw.agents.AgentBookingCard
import com.jarves.mh.outlaw.agents.AgentPaymentCard
import com.jarves.mh.outlaw.agents.AgentQuestion
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AGENT_ACTION_LATER_TAG
import com.jarves.mh.ui.myagents.AGENT_ACTION_SEND_TAG
import com.jarves.mh.ui.myagents.AGENT_QUESTION_OPTION_TAG
import com.jarves.mh.ui.myagents.AgentActionCard
import com.jarves.mh.ui.myagents.AgentCardHandler
import com.jarves.mh.ui.myagents.AgentCardView
import com.jarves.mh.ui.myagents.LocalAgentActionHandler
import com.jarves.mh.ui.myagents.LocalAgentCardHandler
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P1 #21/#22/#28, P2 #65. Red on beta 3: « Validé » showed even when the chat refused the message; any card but an
 * email asked again once recomposed from scratch (restart, reopen); « Pas maintenant » said « Mis de côté pour plus tard »
 * though nothing keeps it; Paiement / Réservation showed a green « Payé » / « Confirmée » nobody checked.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5AgentCardsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val action = AgentAction("task", "Lancer les tests", "npm test sur la branche", null, null, null)

    @Test fun aRefusedSendLeavesTheCardAsking() {
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalAgentActionHandler provides { _, _ -> false }) { AgentActionCard(action) }
            }
        }
        compose.onNodeWithTag(AGENT_ACTION_SEND_TAG).performClick()
        compose.onNodeWithTag(AGENT_ACTION_SEND_TAG).assertExists()
        compose.onNodeWithText("Validé", substring = true).assertDoesNotExist()
    }

    @Test fun anAnswerSurvivesAFreshCompositionAndNotNowIsHonest() {
        val file = tmp.newFolder().resolve("c.json")
        val store = CardAnswerStore(file)
        val generation = mutableIntStateOf(0)
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(
                    LocalAgentActionHandler provides { _, _ -> true },
                    LocalCardAnswers provides store,
                ) {
                    // A new key = the card composed from scratch (what a restart or a reopened chat does).
                    androidx.compose.runtime.key(generation.intValue) { AgentActionCard(action) }
                }
            }
        }
        compose.onNodeWithTag(AGENT_ACTION_LATER_TAG).performClick()
        compose.onNodeWithText("Ignoré, rien n’a été envoyé").assertExists()
        compose.onNodeWithText("Mis de côté", substring = true).assertDoesNotExist()
        generation.intValue = 1
        compose.waitForIdle()
        compose.onNodeWithTag(AGENT_ACTION_SEND_TAG).assertDoesNotExist()
        compose.onNodeWithText("Ignoré, rien n’a été envoyé").assertExists()
        // And on disk, for the next process.
        assertEquals(CardAnswerStore.LATER, CardAnswerStore(file).get(CardAnswerStore.actionKey(action)))
    }

    @Test fun aQuestionKeepsItsPickAndARefusedPickStillAsks() {
        val store = CardAnswerStore(tmp.newFolder().resolve("q.json"))
        val q = AgentQuestion("Quel framework ?", listOf("React", "Vue"))
        var accept = false
        val generation = mutableIntStateOf(0)
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(
                    LocalAgentCardHandler provides AgentCardHandler(onAnswer = { accept }),
                    LocalCardAnswers provides store,
                ) { androidx.compose.runtime.key(generation.intValue) { AgentCardView(q) } }
            }
        }
        compose.onNodeWithText("React").performClick()
        assertEquals(-1, CardAnswerStore.choiceOf(store.get(CardAnswerStore.questionKey(q.key))))
        accept = true
        compose.onNodeWithText("React").performClick()
        assertEquals(0, CardAnswerStore.choiceOf(store.get(CardAnswerStore.questionKey(q.key))))
        generation.intValue = 1
        compose.waitForIdle()
        // Answered: the options are no longer buttons that send.
        compose.onAllNodesWithTag(AGENT_QUESTION_OPTION_TAG).assertCountEquals(2)
        compose.onNodeWithText("Répondu", useUnmergedTree = true).assertExists()
    }

    @Test fun paymentAndBookingAreTheAgentsWord() {
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    AgentCardView(AgentPaymentCard("Hébergement", "12", "€", paid = true, to = "OVH"))
                    AgentCardView(AgentBookingCard("Table", "Chez Ali", "20 h", "2", confirmed = true))
                }
            }
        }
        compose.onNodeWithText("Payé, selon l’agent").assertExists()
        compose.onNodeWithText("Payé").assertDoesNotExist()
        compose.onNodeWithText("Confirmée, selon l’agent").assertExists()
        compose.onNodeWithText("Confirmée").assertDoesNotExist()
    }

    /** CRITIC_F5 S6: the same card twice in a chat (« Envoyer le rapport » each morning) keeps two answers. Red on 3bc1252e. */
    @Test fun twoIdenticalCardsDoNotShareAnAnswer() {
        val store = CardAnswerStore(tmp.newFolder().resolve("twice.json"))
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(
                    LocalAgentActionHandler provides { _, _ -> true },
                    LocalCardAnswers provides store,
                ) {
                    androidx.compose.foundation.layout.Column {
                        AgentActionCard(action, cardScope = "m1#0")
                        AgentActionCard(action, cardScope = "m2#0")
                    }
                }
            }
        }
        compose.onAllNodesWithTag(AGENT_ACTION_LATER_TAG)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodesWithTag(AGENT_ACTION_SEND_TAG).assertCountEquals(1)
        assertEquals(CardAnswerStore.LATER, store.get(CardAnswerStore.actionKey(action, "m1#0")))
        assertEquals(null, store.get(CardAnswerStore.actionKey(action, "m2#0")))
    }
}
