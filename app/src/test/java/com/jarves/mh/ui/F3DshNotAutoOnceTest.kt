package com.jarves.mh.ui

import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.runtime.DshWebFailure
import com.jarves.mh.runtime.DshWebState
import com.jarves.mh.runtime.DshWebStatus
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * beta-4 F3 (r2 goldens, uxv1_dsh_not_auto held back): the « wrong level » pane says its requirement once (F1's copy:
 * « Passe le projet en Libre »).
 * v23-int (root decision 3c, F3 S-R2-1): « Réessayer » could not work there — the level does not change by retrying. The
 * pane's one button opens that project's level in Réglages › Approbations; with no way there, no button at all.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F3DshNotAutoOnceTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val state = DshWebState(status = DshWebStatus.FAILED, projectId = "p1", failure = DshWebFailure.NOT_AUTO)

    @Test fun theRequirementIsSaidOnce() {
        compose.setContent { ScreenshotFrame(false) { DshWebTab(state, "p1", onStart = {}, onStop = {}, onOpenProjectMode = {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Passe le projet en Libre").assertExists()
        val lines = compose.onAllNodes(hasText("Libre", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { t -> t.text } }
        assertEquals("one line says it: $lines", 1, lines.size)
    }

    @Test fun theButtonOpensTheProjectsModeNotRetry() {
        val opened = mutableListOf<String>()
        var started = 0
        compose.setContent { ScreenshotFrame(false) { DshWebTab(state, "p1", onStart = { started++ }, onStop = {}, onOpenProjectMode = { opened += it }) } }
        compose.waitForIdle()
        val startedOnOpen = started
        compose.onNodeWithText("Réessayer").assertDoesNotExist()
        compose.onNodeWithText("Mode du projet").performClick()
        assertEquals(listOf("p1"), opened)
        assertEquals("the button does not retry", startedOnOpen, started)
    }

    @Test fun noWayToTheModeMeansNoButton() {
        compose.setContent { ScreenshotFrame(false) { DshWebTab(state, "p1", onStart = {}, onStop = {}, onOpenProjectMode = null) } }
        compose.waitForIdle()
        compose.onNodeWithText("Réessayer").assertDoesNotExist()
        assertEquals(0, compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size)
    }

    /** The way there: the Agents page's sheet → Settings(section = APPROVALS, project) → that project's level picker. */
    @Test fun theRouteReachesTheProjectsLevelPicker() {
        fun src(p: String) = listOf(File("src/main/java/$p"), File("app/src/main/java/$p")).first { it.isFile }.readText()
        assertTrue(src("com/jarves/mh/ui/nav/OutlawRoutes.kt").contains("val project: String? = null"))
        val app = src("com/jarves/mh/ui/PocketDevApp.kt")
        assertTrue(app.contains("Settings(section = \"APPROVALS\", project = id)"))
        assertTrue(app.contains("approvalsProject = route.project"))
        assertTrue(src("com/jarves/mh/ui/SettingsScreen.kt").contains("initialPicker = approvalsProject"))
        assertTrue(src("com/jarves/mh/ui/tools/ToolsEntryPoints.kt").contains("initialPicker = initialPicker"))
    }
}
