package com.jarves.mh.ui

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.AGENT_TASK_FIELD_TAG
import com.jarves.mh.ui.myagents.AgentDetailActions
import com.jarves.mh.ui.myagents.AgentDetailScreen
import com.jarves.mh.ui.myagents.AgentDetailUi
import com.jarves.mh.ui.myagents.HATCH_CREATE_TAG
import com.jarves.mh.ui.myagents.HatchScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.0 CO « zone du pouce » : on the new agent-side screens the main action sits in the lower part of the screen
 * (its top at 60 % of the height or lower) — the agent page's task field, Éclore's « Créer ». The top-right « Modifier »
 * keeps its place (contact-card convention).
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ThumbZone020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun assertInThumbZone(tag: String) {
        val h = compose.onRoot().fetchSemanticsNode().boundsInRoot.height
        val top = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue("$tag top $top of $h", top >= 0.6f * h)
    }

    @Test fun theAgentPageTaskFieldIsAtTheBottom() {
        val jules = PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = AgentMascot.JULES.name)
        compose.setContent { ScreenshotFrame(false) { AgentDetailScreen(AgentDetailUi(jules, "", emptyList(), false), AgentDetailActions(onSettings = {})) } }
        assertInThumbZone(AGENT_TASK_FIELD_TAG)
    }

    @Test fun hatchCreerIsAtTheBottom() {
        compose.setContent { ScreenshotFrame(false) { HatchScreen(emptySet(), emptyList(), onCancel = {}, onManual = {}, onCreate = {}) } }
        assertInThumbZone(AGENT_TASK_FIELD_TAG)
        listOf("Trier mes mails", "payer", "ma boîte mail").forEach {
            compose.onNodeWithTag(AGENT_TASK_FIELD_TAG).performTextInput(it)
            compose.onNodeWithContentDescription("Donner la tâche").performClick()
            compose.waitForIdle()
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(HATCH_CREATE_TAG))
        compose.waitForIdle()
        assertInThumbZone(HATCH_CREATE_TAG)
    }
}
