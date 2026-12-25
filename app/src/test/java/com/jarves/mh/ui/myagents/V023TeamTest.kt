package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.2.3 — the team space after Clawboo: leader + specialists, « À toi de jouer » before « En cours », the shared discussion. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V023TeamTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun a(id: String, name: String, m: AgentMascot, created: Long) = PersonalAgent(id = id, name = name, role = "", mascot = m.name, createdAt = created)
    private val rows = listOf(
        AgentRowUi(a("1", "Jules", AgentMascot.JULES, 1), null, running = false, whenLabel = null),
        AgentRowUi(a("2", "Astra", AgentMascot.ASTRA, 2), null, running = true, whenLabel = null),
        AgentRowUi(a("3", "Opal", AgentMascot.OPAL, 3), null, running = true, whenLabel = null, preview = "Voici les trois logos, lequel ?", waiting = true),
        AgentRowUi(a("4", "Mariner", AgentMascot.MARINER, 4), null, running = false, whenLabel = null),
    )

    @Test fun theLeaderIsTheMainAgentAndTheWaitingComeFirst() {
        val b = TeamBoard.of(rows)
        assertEquals("Jules", b.leader?.agent?.name)
        assertEquals(listOf("Astra", "Mariner", "Opal"), b.specialists.map { it.agent.name })
        assertEquals(listOf("Opal"), b.needsYou.map { it.agent.name })
        assertEquals("waiting is never also « en cours »", listOf("Astra"), b.inProgress.map { it.agent.name })
    }

    @Test fun anEmptySpaceHasNoGraph() {
        val b = TeamBoard.of(emptyList())
        assertNull(b.leader)
        assertTrue(b.isEmpty)
    }

    @Test fun theScreenShowsTheBoardAndOpensTheDiscussion() {
        var room = 0
        val opened = mutableListOf<String>()
        compose.setContent { ScreenshotFrame(false) { TeamScreen(TeamBoard.of(rows), onBack = {}, onOpenAgent = { opened += it }, onOpenRoom = { room++ }) } }
        compose.onNodeWithText("À toi de jouer").assertExists()
        compose.onNodeWithText("En cours").assertExists()
        compose.onNodeWithTag(TEAM_NEEDS_YOU_TAG).performClick()
        assertEquals(listOf("3"), opened)
        compose.onNodeWithTag(TEAM_ROOM_TAG).performClick()
        assertEquals(1, room)
    }
}
