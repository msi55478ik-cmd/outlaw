package com.jarves.mh.ui.nav

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DSP-A (DSP-1, C70/P22): the top-level shell. UXV1 (D-UXV1-1): Discussions · Projets · Agents · Réglages; Hermes is a
 * page of Agents (and of a chat's … menu). OBSIDIAN (spec v2.0.0 « no_bottom_tab_bar »): the shell has NO tab bar on any
 * page; the same destinations are reached from the slide-over drawer, which calls the same [TopLevelNav.select].
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class TopLevelNavTest {
    @Suppress("DEPRECATION") // same rule as the other Robolectric tests (EnginesScreenTest)
    @get:Rule val rule = createComposeRule()

    private lateinit var nav: NavHostController
    private val drawer = com.jarves.mh.ui.obsidian.ObsidianDrawerState()

    private fun shell() = rule.setContent {
        nav = rememberNavController()
        PocketTheme {
            OutlawTopLevelShell(drawer, drawerContent = { Text("drawer-content") }) {
                OutlawNavHost(
                    navController = nav,
                    poste = { Text("poste-root") },
                    mission = { Text("mission-root") },
                    agent = { Text("agent-root") },
                    settings = { Text("settings-root") },
                    hermes = { Text("hermes-root") },
                    projects = { Text("projects-root") },
                    agents = { Text("agents-root") },
                )
            }
        }
    }

    /** UXV1: Agents opens the hub; Hermes is a page of it (still the Agents group); back goes home. OBSIDIAN: no tab bar. */
    @Test fun agentsTabOpensTheHubAndHermesIsOneOfItsPages() {
        shell()
        rule.onNodeWithTag(TOP_LEVEL_TAB_BAR_TAG).assertDoesNotExist()
        rule.runOnIdle { TopLevelNav.select(nav, TopTab.AGENTS) }
        rule.waitForIdle()
        rule.onNodeWithText("agents-root").assertExists()
        assertEquals(TopTab.AGENTS, TopLevelNav.tabOf(nav.currentDestination))
        rule.runOnIdle { nav.navigate(HermesTab) }
        rule.waitForIdle()
        rule.onNodeWithText("hermes-root").assertExists()
        assertEquals(TopTab.AGENTS, TopLevelNav.tabOf(nav.currentDestination))
        // Top-level destinations are siblings above the home: Réglages replaces the Agents pages, and back returns home.
        rule.runOnIdle { TopLevelNav.select(nav, TopTab.REGLAGES) }
        rule.waitForIdle()
        rule.onNodeWithTag(TOP_LEVEL_TAB_BAR_TAG).assertDoesNotExist()
        rule.onNodeWithText("settings-root").assertExists()
        rule.runOnIdle { nav.popBackStack() }
        rule.waitForIdle()
        rule.onNodeWithText("poste-root").assertExists()
        assertEquals(TopTab.DISCUSSIONS, TopLevelNav.tabOf(nav.currentDestination))
    }

    /** UXV1: Projets is a top-level page (the projects list), not a sheet only. */
    @Test fun projetsTabOpensTheProjectsList() {
        shell()
        rule.runOnIdle { TopLevelNav.select(nav, TopTab.PROJETS) }
        rule.waitForIdle()
        rule.onNodeWithText("projects-root").assertExists()
        assertEquals(TopTab.PROJETS, TopLevelNav.tabOf(nav.currentDestination))
    }

    /** DR-DSPOLISH MUST-2: with no project the Hermes page is a large-title page « Hermes ». OBSIDIAN: and no tab bar. */
    @Test fun hermesTabRootWithoutProjectHasLargeTitleAndNoTabBar() {
        rule.setContent {
            nav = rememberNavController()
            PocketTheme {
                OutlawTopLevelShell(drawer, drawerContent = { Text("drawer-content") }) {
                    OutlawNavHost(
                        navController = nav,
                        poste = { Text("poste-root") },
                        mission = { Text("mission-root") },
                        agent = { Text("agent-root") },
                        settings = { Text("settings-root") },
                        hermes = { com.jarves.mh.ui.hermes.HermesTabEmpty(onPickProject = {}) },
                    )
                }
            }
        }
        rule.runOnIdle { nav.navigate(HermesTab) }
        rule.waitForIdle()
        val heading = androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Heading)
        // 2.0.0-beta2 (Guest 2026-10-25 « enlève l'onglet Hermes »): the same page, under its neutral name.
        val title = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.jarves.mh.R.string.v2b2_memory_skills)
        rule.onAllNodes(androidx.compose.ui.test.hasText(title) and heading, useUnmergedTree = true).onFirst().assertExists()
        rule.onNodeWithTag(TOP_LEVEL_TAB_BAR_TAG).assertDoesNotExist()
    }

    /** OBSIDIAN: the drawer is closed by default, opens over the page (84 %), and the scrim closes it. */
    @Test fun drawerOpensOverThePageAndTheScrimClosesIt() {
        shell()
        rule.onNodeWithTag(com.jarves.mh.ui.obsidian.DRAWER_TAG).assertDoesNotExist()
        rule.runOnIdle { drawer.open() }
        rule.waitForIdle()
        rule.onNodeWithTag(com.jarves.mh.ui.obsidian.DRAWER_TAG).assertExists()
        rule.onNodeWithText("drawer-content").assertExists()
        rule.onNodeWithText("poste-root").assertExists()
        rule.onNodeWithTag(com.jarves.mh.ui.obsidian.DRAWER_SCRIM_TAG).performClick()
        rule.waitForIdle()
        assertTrue(!drawer.isOpen)
        rule.onNodeWithTag(com.jarves.mh.ui.obsidian.DRAWER_TAG).assertDoesNotExist()
    }

    @Test fun missionChatIsFullScreenWithoutTabBar() {
        shell()
        rule.runOnIdle { nav.navigate(Mission("p1", "m1")) }
        rule.waitForIdle()
        rule.onNodeWithText("mission-root").assertExists()
        rule.onNodeWithTag(TOP_LEVEL_TAB_BAR_TAG).assertDoesNotExist()
    }

    @Test fun appWiresHermesTabAndChatMenuToHermesRoute() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        fun src(p: String) = File(main, "java/com/jarves/mh/$p").readText()
        val app = src("ui/PocketDevApp.kt")
        assertTrue(app.contains("OutlawTopLevelShell(drawer, drawerContent ="))
        assertTrue(app.contains("ObsidianDrawerContent(drawerUi, drawerActions)"))
        assertTrue(app.contains("HermesTabRoute("))
        assertTrue(app.contains("onOpenHermes = { nav.navigate(HermesTab)"))
        // UXV1: the Agents tab (AgentsHubRoute) opens Hermes, the MCP page and the engines (beta-4: F1 owns that page).
        assertTrue(app.contains("AgentsHubRoute("))
        // 2.2 (DUPLICATES #12): the chat's « … » carries no memory entry (Réglages has it).
        assertTrue(src("ui/hermes/HermesTab.kt").contains("HermesRoute(kit, shown, workspace, onBack, onOpenGlobal = { showGlobal = true })"))
        assertFalse(src("ui/tools/WorkspaceToolsMenu.kt").contains("onOpenHermes"))
    }
}
