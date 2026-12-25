package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentGoal
import com.jarves.mh.outlaw.agents.AgentGoalStore
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot T: « Objectifs » (Suivi / Objectifs, dated concrete states, « Voir 8 de plus »), « Avancer » = a small plan. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Goals020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun g(t: String, at: Long, follow: Boolean = false, done: Boolean = false) = AgentGoal(t, "Brouillon prêt à valider", follow, done, at)

    @Test fun openGoalsFirstNewestFirstThenDone() {
        val s = AgentGoalStore(File.createTempFile("goals", "").apply { delete(); mkdirs() })
        s.upsert("a", g("Ancien", 1))
        s.upsert("a", g("Fini", 5, done = true))
        s.upsert("a", g("Récent", 9))
        assertEquals(listOf("Récent", "Ancien", "Fini"), s.all("a").map { it.title })
        // The same title updates the line (no duplicate).
        s.upsert("a", AgentGoal("ancien", "Envoyé", false, false, 20))
        assertEquals(3, s.all("a").size)
        assertEquals("Envoyé", s.all("a").first().state)
        s.setDone("a", s.all("a").first().key, true, now = 30)
        assertTrue(s.all("a").last().done)
    }

    @Test fun theAgentWritesAGoalInABlock() {
        val goal = AgentCards.parse("outlaw-goal", "{\"title\":\"Réserver le resto\",\"state\":\"Table trouvée, à valider\",\"kind\":\"follow\"}") as AgentGoal
        assertEquals("Réserver le resto", goal.title)
        assertTrue(goal.follow)
        assertTrue(AgentCards.briefHints(emptyList()).contains("outlaw-goal"))
    }

    @Test fun fiveRowsThenSeeMoreAndTheTickReportsDone() {
        val now = System.currentTimeMillis()
        val list = (1..13).map { g("Objectif $it", now - it * 60_000L) }
        val ticks = mutableListOf<Pair<String, Boolean>>()
        compose.setContent { ScreenshotFrame(false) { AgentGoalsSection(list, onDone = { x, d -> ticks += x.title to d }, onAdvance = null) } }
        compose.onNodeWithText("Voir 8 de plus").assertExists()
        compose.onNodeWithText("Objectif 6").assertDoesNotExist()
        compose.onNodeWithTag(AGENT_GOAL_MORE_TAG).performClick()
        compose.onNodeWithText("Objectif 13").assertExists()
        compose.onNodeWithText("Objectif 1").assertExists()
        compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Objectif 1"))[0].performClick()
        assertEquals(listOf("Objectif 1" to true), ticks)
    }

    @Test fun theGoalsTabShowsOnlyWithGoalsAndEveryTabKeepsItsName() {
        compose.setContent { ScreenshotFrame(false) { Column { AgentPageTabs(AgentPageTab.GOALS, goals = true) {}; } } }
        compose.onNodeWithTag(AGENT_PAGE_TAB_TAG + "goals").assertExists()
        compose.onNodeWithText("Objectifs").assertExists()
        compose.onNodeWithContentDescription("Permissions").assertExists()
    }

    @Test fun noGoalsNoTab() {
        compose.setContent { ScreenshotFrame(false) { AgentPageTabs(AgentPageTab.ACTIVITY, goals = false) {} } }
        compose.onNodeWithTag(AGENT_PAGE_TAB_TAG + "goals").assertDoesNotExist()
        compose.onNodeWithText("Permissions").assertExists()
    }

    @Test fun advanceAsksForASmallPlanWithVisibleHelpersAndTheUsualCards() {
        val p = AgentGoalStore.planPrompt(g("Préparer le voyage", 1))
        assertTrue(p.contains("petit plan")); assertTrue(p.contains("aide")); assertTrue(p.contains("carte d’approbation"))
        var asked = ""
        compose.setContent { ScreenshotFrame(false) { AgentGoalsSection(listOf(g("Préparer le voyage", System.currentTimeMillis())), onDone = { _, _ -> }, onAdvance = { asked = it.title }) } }
        compose.onNodeWithText("Avancer").performClick()
        assertEquals("Préparer le voyage", asked)
    }
}
