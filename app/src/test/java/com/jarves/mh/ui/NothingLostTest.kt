package com.jarves.mh.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.poste.PosteActions
import com.jarves.mh.ui.poste.PosteScreen
import com.jarves.mh.ui.poste.PosteUiState
import com.jarves.mh.ui.poste.ProjectChip
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lane N acceptance (DESIGN_DOC §6 "nothing lost"): with the bottom tabs and the drawer gone, every 0.4 entry point
 * still has a home — Poste (projects, search, Réglages) and the mission tools sheet (Fichiers, Terminal, Aperçu,
 * Mémoire, Export; Revue / Automatisations / Build Android when their backends exist).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class NothingLostTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun missionReachesEveryWorkspaceTool() {
        var back = 0
        compose.setContent { ScreenshotFrame(false) { WorkspaceScreen(state = workspaceState(), onBack = { back++ }) } }
        // No drawer button, no bottom tabs: the navigation icon goes back to Poste.
        assertEquals(0, compose.onAllNodesWithContentDescription("Ouvrir les conversations et projets").fetchSemanticsNodes().size)
        // DSP-A2 (LAYOUT_PLAN §3, approved redesign): the mission tools live in the ONE « … » menu of the chat header.
        compose.onNodeWithContentDescription("Plus d’options").performClick()
        compose.onNodeWithText("Outils de la mission").performClick()
        listOf("Fichiers", "Terminal", "Aperçu", "Exporter le projet").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
        // 2.2 (DUPLICATES #12): the project memory has one entry, Réglages › Mémoire et skills — not in the mission tools.
        compose.onNodeWithText("Mémoire du projet").assertDoesNotExist()
        compose.onNodeWithText("Fichiers").performClick()
        // A panel is open: the arrow closes it first, then a second tap leaves for Poste.
        compose.onNodeWithContentDescription("Fermer").performClick()
        compose.onNodeWithContentDescription("Retour au Poste", substring = true).performClick()
        assertEquals(1, back)
    }

    @Test fun posteReachesProjectsAndSearchSettingsLiveInTheTabBar() {
        val calls = mutableListOf<String>()
        val state = PosteUiState(projects = listOf(ProjectChip("p1", "boutique-abidjan")), project = ProjectChip("p1", "boutique-abidjan"))
        compose.setContent {
            ScreenshotFrame(false) {
                PosteScreen(
                    state = state,
                    actions = PosteActions(
                        openProjects = { calls += "projects" },
                        openSettings = { calls += "settings" },
                        search = { calls += "search" },
                    ),
                )
            }
        }
        compose.onNodeWithText("boutique-abidjan").performClick()
        compose.onNodeWithContentDescription("Rechercher une mission").performClick()
        // UXA A4 #10 (63e2e493): the gear left Poste; settings are the « Réglages » tab of the tab bar (UxATopTabsTest).
        compose.onAllNodesWithContentDescription("Réglages").assertCountEquals(0)
        assertEquals(listOf("projects", "search"), calls)
    }
}
