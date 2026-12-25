package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.performTextInput
import com.jarves.mh.ui.v021.turn.SUBAGENT_CARD_TAG
import com.jarves.mh.ui.v021.turn.SUBAGENT_INPUT_TAG
import com.jarves.mh.ui.v021.turn.SUBAGENT_SCREEN_TAG
import com.jarves.mh.ui.v021.turn.SUBAGENT_SEND_TAG
import com.jarves.mh.ui.v021.turn.SUBAGENT_STOP_TAG
import com.jarves.mh.ui.v021.turn.SubAgentCards
import com.jarves.mh.ui.v021.turn.SubAgentHub
import com.jarves.mh.ui.v021.turn.SubAgentLine
import com.jarves.mh.ui.v021.turn.SubAgentParser
import com.jarves.mh.ui.v021.turn.SubAgentState
import com.jarves.mh.ui.v021.turn.SubAgentText
import com.jarves.mh.ui.v021.turn.SubAgentUi
import com.jarves.mh.ui.v021.turn.WroteToLine
import com.jarves.mh.ui.v021.turn.subAgentRunningItems

/** OUTLAW 0.2.1 n°6: agy's sub-agents as cards with their own thread and input (« @nom … »), Stop, « Tu as écrit à … ». */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021TSubAgentTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @org.junit.Before fun clean() = SubAgentHub.resetAll()

    private val init = """{"event":"init","conversation_id":"main-1","init":{"cwd":"/p"}}"""
    private val spawn = """{"event":"step_update","step_update":{"conversation_id":"main-1","step_index":5,"state":"DONE","step_type":"tool","tool_name":"invoke_subagent","subagent_info":{"subagents":[{"type_name":"research","role":"Trouve où la date est lue","conversation_id":"sub-9","log_uri":"file:///x.jsonl","workspace_uris":["file:///p"]}]}}}"""
    private val subStep = """{"event":"step_update","step_update":{"conversation_id":"sub-9","step_index":2,"state":"ACTIVE","step_type":"tool","tool_name":"grep_search","tool_info":{"name":"grep_search","parameters":{"Query":"LocalDate.now"}}}}"""
    private val result = """{"event":"result","result":{"conversation_id":"main-1","status":"SUCCESS","response":"ok"}}"""

    @Test fun subagentInfoBecomesASubAgent() {
        val l = SubAgentParser.parse(spawn) as SubAgentLine.Spawned
        assertEquals("main-1", l.parentConversation)
        assertEquals(listOf(SubAgentUi("sub-9", "research", "Trouve où la date est lue")), l.agents)
        assertNull(SubAgentParser.parse("pas une ligne"))
    }

    @Test fun theHubFollowsItsStepsAndEndsItWithTheTurn() {
        listOf(init, spawn, subStep).forEach { SubAgentHub.onAgyLine("p1", it) }
        val sub = SubAgentHub.current("p1").single()
        assertEquals(SubAgentState.RUNNING, sub.state)
        assertEquals("LocalDate.now", sub.steps.single().detail)
        assertFalse(sub.steps.single().done)
        SubAgentHub.setWaiting("p1", "sub-9", true)
        assertEquals(SubAgentState.WAITING, SubAgentHub.current("p1").single().state)
        SubAgentHub.onAgyLine("p1", result)
        assertEquals(SubAgentState.DONE, SubAgentHub.current("p1").single().state)
        assertTrue(SubAgentHub.current("other").isEmpty())
        assertEquals(SubAgentHub.current("p1"), SubAgentHub.flow("p1").value)
    }

    @Test fun theExactTextAddressesTheSubAgentAndTheThreadKnowsWhoItWasFor() {
        val sub = SubAgentUi("sub-9", "research", "")
        assertEquals("@research cherche aussi dans les tests", SubAgentText.message(sub, "  cherche aussi dans les tests "))
        assertEquals(sub, SubAgentText.addressee("@research cherche aussi", listOf(sub)))
        assertNull(SubAgentText.addressee("research cherche", listOf(sub)))
        assertEquals("cherche aussi", SubAgentText.body("@research cherche aussi"))
    }

    @Test fun runningSubAgentsGoToTheDrawerWithTheirStop() {
        val stopped = ArrayList<String>()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val items = subAgentRunningItems(ctx, listOf(SubAgentUi("a", "research", ""), SubAgentUi("b", "self", "", state = SubAgentState.DONE)), onStop = { stopped += it.id })
        assertEquals(1, items.size)
        assertEquals("Recherche", items.single().label)
        items.single().onStop!!.invoke()
        assertEquals(listOf("a"), stopped)
    }

    @Test fun theCardOpensItsOwnThreadWhoseInputSendsToThatSubAgent() {
        listOf(init, spawn, subStep).forEach { SubAgentHub.onAgyLine("p1", it) }
        val sent = ArrayList<String>(); val stops = ArrayList<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                val subs by SubAgentHub.flow("p1").collectAsState()
                SubAgentCards(subs, onSend = { s, text -> sent += SubAgentText.message(s, text); SubAgentHub.noteSent("p1", s.id, text) }, onStop = { stops += it.id })
            }
        }
        compose.onNodeWithText("Recherche").assertIsDisplayed()
        compose.onNodeWithText("En cours").assertIsDisplayed()
        compose.onNodeWithTag(SUBAGENT_STOP_TAG + "sub-9").performClick()
        assertEquals(listOf("sub-9"), stops)
        compose.onNodeWithTag(SUBAGENT_CARD_TAG + "sub-9").performClick()
        compose.onNodeWithTag(SUBAGENT_SCREEN_TAG).assertIsDisplayed()
        compose.onNodeWithText("LocalDate.now").assertIsDisplayed()
        compose.onNodeWithTag(SUBAGENT_SEND_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUBAGENT_INPUT_TAG).performTextInput("regarde aussi les tests")
        compose.onNodeWithTag(SUBAGENT_SEND_TAG).performClick()
        assertEquals(listOf("@research regarde aussi les tests"), sent)
        compose.onNodeWithText("regarde aussi les tests").assertIsDisplayed()
    }

    @Test fun theMainThreadSaysWhoYouWroteTo() {
        compose.setContent { ScreenshotFrame(false) { WroteToLine(SubAgentUi("s", "research", "")) } }
        compose.onNodeWithText("Tu as écrit à Recherche").assertIsDisplayed()
    }
}
