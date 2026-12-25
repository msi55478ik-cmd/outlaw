package com.jarves.mh.outlaw.agents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 item 6 (threebot « Ask » card, RokaSwK/threebot MIT): the agent asks before ONE exact step — one line, what it will
 * cause — « Envoyer » / « Pas encore » / « Autre chose »; once answered the card is one line.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025AskCardTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun parsed() {
        val c = AgentCards.parse(AgentCards.ASK, """{"question":"J’envoie le devis à Claire ?","consequence":"Elle le reçoit ce soir","action":"Envoyer"}""")
        assertEquals(AgentAsk("J’envoie le devis à Claire ?", "Elle le reçoit ce soir", "Envoyer"), c)
        assertNull(AgentCards.parse(AgentCards.ASK, """{"consequence":"x"}"""))
        assertTrue(AgentCards.asksSomething("ok\n```outlaw-ask\n{\"question\":\"On y va ?\"}\n```"))
        assertTrue(AgentCards.briefHints(emptyList(), need = "envoie le devis à Claire").contains("outlaw-ask"))
        assertTrue(!AgentCards.briefHints(emptyList()).contains("outlaw-ask"))
        assertTrue(AgentCards.preview("```outlaw-ask\n{\"question\":\"On y va ?\"}\n```").contains("On y va ?"))
    }

    @Test fun answeredFolds() {
        val sent = ArrayList<String>()
        var own = 0
        val handler = com.jarves.mh.ui.myagents.AgentCardHandler(onAnswer = { sent += it; true }, onWriteOwn = { own++ })
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(com.jarves.mh.ui.myagents.LocalAgentCardHandler provides handler) {
                    androidx.compose.foundation.layout.Column {
                        com.jarves.mh.ui.myagents.AgentAskCard(AgentAsk("J’envoie le devis à Claire ?", "Elle le reçoit ce soir", null))
                        com.jarves.mh.ui.myagents.AgentAskCard(AgentAsk("Je supprime la branche ?", "", "Supprimer"))
                    }
                }
            }
        }
        compose.onNode(hasText("→ Elle le reçoit ce soir"), useUnmergedTree = true).assertExists()
        compose.onAllNodes(hasTestTag(com.jarves.mh.ui.myagents.AGENT_ASK_LATER_TAG), useUnmergedTree = true)[0].assertHeightIsAtLeast(48.dp)
        compose.onAllNodes(hasTestTag(com.jarves.mh.ui.myagents.AGENT_ASK_SEND_TAG), useUnmergedTree = true)[0].assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("Oui, vas-y\u00a0: J’envoie le devis à Claire ?"), sent)
        compose.onAllNodes(hasTestTag(com.jarves.mh.ui.myagents.AGENT_ASK_DONE_TAG), useUnmergedTree = true)[0].assertExists()
        compose.onNode(hasTestTag(com.jarves.mh.ui.myagents.AGENT_ASK_OTHER_TAG), useUnmergedTree = true).performClick()
        assertEquals(1, own)
        assertEquals(1, sent.size)
    }
}
