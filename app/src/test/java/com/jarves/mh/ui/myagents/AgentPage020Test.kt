package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * OUTLAW 0.2.0 D1-D4: the agent's page — its mascot big (110 dp) and centred with a 48 dp pencil, four tabs, Activité with
 * the running task's « Arrêter », Permissions that never offer « Toujours » for Internet or keys.
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgentPage020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val dp get() = compose.density.density
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = AgentMascot.JULES.name)
    private fun task(title: String, running: Boolean) = AgentTaskRowUi(jules, "p", "c-" + title.length, title, running, "hier")

    private fun page(rtl: Boolean = false, tasks: List<AgentTaskRowUi> = emptyList(), running: Boolean = false, actions: AgentDetailActions = AgentDetailActions(onSettings = {}), tab: AgentPageTab = AgentPageTab.ACTIVITY, connectors: List<AgentConnectorUi> = emptyList()) {
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr,
                ) { AgentDetailScreen(AgentDetailUi(jules, "", tasks, running, connectors = connectors), actions, initialTab = tab) }
            }
        }
    }

    @Test fun theMascotIsBigAndCentredLtr() = mascotBigAndCentred(false)

    @Test fun theMascotIsBigAndCentredRtl() = mascotBigAndCentred(true)

    private fun mascotBigAndCentred(rtl: Boolean) {
        run {
            page(rtl = rtl)
            val m = compose.onNodeWithTag(AGENT_PAGE_MASCOT_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            // 0.2.5 (Bluey): the round avatar in its 104 dp frame.
            assertTrue("mascot ≥ 96 dp", m.width >= 96 * dp)
            assertTrue("centred ±1 dp", abs((m.left + m.right) / 2 - (root.left + root.right) / 2) <= dp)
        }
    }

    @Test fun thePencilIsA48dpTargetThatOpensTheSettings() {
        var opened = 0
        page(actions = AgentDetailActions(onSettings = { opened++ }))
        val p = compose.onNodeWithTag(P25_EDIT_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(p.width >= 48 * dp - 0.5f && p.height >= 48 * dp - 0.5f)
        compose.onNodeWithTag(P25_EDIT_TAG, useUnmergedTree = true).performClick()
        assertEquals(1, opened)
    }

    @Test fun fourTabsAndActivityFirst() {
        page()
        // 0.2.5 (Bluey): five tabs — Activité · Approbations · Ordinateur · Tâches planifiées · Identité.
        listOf("activity", "approvals", "computer", "scheduled", "identity").forEach { compose.onNodeWithTag(P25_TAB_TAG + it, useUnmergedTree = true).assertExists() }
        // Activity first: the Mémoire is only behind its tab.
        compose.onNodeWithTag(AGENT_MEMORY_PREVIEW_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(P25_TAB_TAG + "identity", useUnmergedTree = true).performClick()
        compose.onNodeWithTag(AGENT_MEMORY_PREVIEW_TAG, useUnmergedTree = true).assertExists()
    }

    @Test fun stopCallsTheStopOnceAndSaysStoppedByYou() {
        var stops = 0
        page(tasks = listOf(task("Refais le logo", true), task("Relis la PR", false)), running = true, actions = AgentDetailActions(onSettings = {}, onStop = { stops++ }))
        // The task that runs is the compact card on top (its words alone); the rest is the journal.
        compose.onNodeWithTag(RUNNING_CARD_TAG, useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Refais le logo"), useUnmergedTree = true).assertExists()
        // 0.2.5: the rest is « Aujourd’hui », one row per run.
        compose.onNode(hasText("Relis la PR"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(AGENT_ACTIVITY_STOP_TAG, useUnmergedTree = true).performClick()
        assertEquals(1, stops)
    }

    @Test fun permissionsNeverOfferAlwaysAndAskEachTimeForInternet() {
        page(tab = AgentPageTab.PERMISSIONS, connectors = listOf(AgentConnectorUi("github", "GitHub") {}))
        assertEquals("Internet and keys", 2, compose.onAllNodes(hasText("Demander à chaque fois"), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNode(hasText("Retirer l’accès"), useUnmergedTree = true).assertExists()
        val forbidden = Regex("Toujours|7\u00A0jours|7 jours|Always|7 days")
        val texts = compose.onAllNodes(hasTestTag(AGENT_PERMISSIONS_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(texts.isNotEmpty())
        val all = compose.onAllNodes(androidx.compose.ui.test.hasAnyAncestor(hasTestTag(AGENT_PERMISSIONS_TAG)), useUnmergedTree = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() } }.joinToString(" ") { it.text }
        assertFalse(all, forbidden.containsMatchIn(all))
    }
}
