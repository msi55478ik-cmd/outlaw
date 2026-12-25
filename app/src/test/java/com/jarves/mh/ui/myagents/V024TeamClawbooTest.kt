package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.4 backlog 4: the team space aligned to Clawboo's real screens (x-refs/clawboo/team-space.png, board-kanban.png,
 * MIT): a board row reads task first, then « status · agent » with the agent's small face at the end (« Working · Rin »),
 * and each working node of the team graph carries Clawboo's « Working » chip (« Au travail »).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V024TeamClawbooTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun a(id: String, name: String, m: AgentMascot, created: Long) = PersonalAgent(id = id, name = name, role = "", mascot = m.name, createdAt = created)
    private val rows = listOf(
        AgentRowUi(a("1", "Jules", AgentMascot.JULES, 1), null, running = false, whenLabel = null),
        AgentRowUi(a("2", "Astra", AgentMascot.ASTRA, 2), null, running = true, whenLabel = null),
        AgentRowUi(a("3", "Opal", AgentMascot.OPAL, 3), null, running = true, whenLabel = null, preview = "Voici les trois logos, lequel ?", waiting = true),
        AgentRowUi(a("4", "Mariner", AgentMascot.MARINER, 4), null, running = false, whenLabel = null),
    )

    @Test fun rowsReadTaskFirstThenStatusAndAgent_workingNodesCarryAChip() {
        compose.setContent { ScreenshotFrame(false) { TeamScreen(TeamBoard.of(rows), onBack = {}, onOpenAgent = {}, onOpenRoom = {}) } }
        compose.onNodeWithText("Voici les trois logos, lequel ?").assertExists()
        compose.onNodeWithText("Attend ta réponse · Opal").assertExists()
        assertEquals(2, compose.onAllNodes(hasTestTag(TEAM_NODE_WORKING_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** The first golden showed « Au » alone in the chip (wrapped), then « Au travai » (clipped): the chip is as wide as its word. */
    @Test fun theWorkingChipShowsItsWholeWord() {
        var natural = 0
        compose.setContent {
            val tm = androidx.compose.ui.text.rememberTextMeasurer()
            natural = tm.measure("Au travail", com.jarves.mh.ui.design.ios.IosType.caption2.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W500), softWrap = false).size.width
            ScreenshotFrame(false) { TeamScreen(TeamBoard.of(rows), onBack = {}, onOpenAgent = {}, onOpenRoom = {}) }
        }
        compose.onAllNodes(hasTestTag(TEAM_NODE_WORKING_TAG), useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
            assertTrue("chip ${node.size.width} px < « Au travail » $natural px", node.size.width >= natural - 2)
        }
    }
}
