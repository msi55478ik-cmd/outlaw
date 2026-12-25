package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentPins
import com.jarves.mh.outlaw.agents.AgentSeen
import com.jarves.mh.outlaw.agents.AgentTask
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 N1 + N2: pins persist, lead the top row (max 3, never twice), long-press menu, unread dot. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgentPins020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun pinSurvivesAReload() {
        val dir = kotlin.io.path.createTempDirectory("pins").toFile()
        val store = PersonalAgentStore(dir)
        val a = store.create("Todd", "Tri", com.jarves.mh.outlaw.agents.AgentGlyph.BOT, AgentHue.EMERALD, null)
        store.update(a.id) { it.copy(pinned = true) }
        assertTrue(PersonalAgentStore(dir).all().single().pinned)
    }

    @Test fun atMostThreePins() {
        val three = (1..3).map { PersonalAgent(id = "a$it", name = "A$it", role = "", pinned = true) }
        assertFalse(AgentPins.canPin(three))
        assertTrue(AgentPins.canPin(three.dropLast(1)))
    }

    @Test fun unreadOnlyForWhatTheAgentDidOnItsOwn() {
        val mine = PersonalAgent(id = "a", name = "A", role = "", tasks = listOf(AgentTask("p", "c", "t", 2_000L)))
        assertFalse(AgentSeen.unread(mine, seenAt = 1_000L))
        val routine = mine.copy(tasks = listOf(AgentTask("p", "c", "t", 2_000L, origin = "routine")))
        assertTrue(AgentSeen.unread(routine, seenAt = 1_000L))
        assertFalse(AgentSeen.unread(routine, seenAt = 3_000L))
    }

    @Test fun pinnedLeadTheTopRowAndAreNotListedTwice() {
        val rows = listOf(
            AgentRowUi(PersonalAgent(id = "a1", name = "Todd", role = "", pinned = true), null, false, null),
            AgentRowUi(PersonalAgent(id = "a2", name = "Jules", role = "", mascot = "JULES"), null, false, null, unread = true, at = System.currentTimeMillis()),
        )
        var pinnedTo: Pair<String, Boolean>? = null
        compose.setContent {
            ScreenshotFrame(false) { AgentsListTab(MyAgentsUi(rows = rows), MyAgentsActions(onSetPinned = { id, p -> pinnedTo = id to p })) {} }
        }
        compose.onNodeWithTag(AGENTS_PINNED_TAG).assertExists()
        assertEquals(1, compose.onAllNodesWithTag(AGENTS_LIST_ROW_TAG).fetchSemanticsNodes().size)
        compose.onNodeWithTag(AGENTS_LIST_UNREAD_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(AGENTS_LIST_ROW_TAG).performTouchInput { longClick() }
        compose.onNodeWithText("Épingler").assertHeightIsAtLeast(48.dp)
    }
}
