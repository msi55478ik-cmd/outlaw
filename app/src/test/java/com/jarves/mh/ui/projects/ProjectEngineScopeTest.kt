package com.jarves.mh.ui.projects

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.ProjectAgentSettings
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.engines.EngineId
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F4 (audit C #35): « Nouveau projet » offers only engines that can run (the others say « à installer » and cannot be
 * picked), and the engine picked is the project's own: stored with it, used when it is open, the app's engine unchanged.
 * Red on 7e937c75: every chip was selectable and the pick called selectAgent (the whole app's engine).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ProjectEngineScopeTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val other = EngineId.entries.first { it.agent != null && it != EngineId.OUTLAW }

    @Test fun onlyRunnableEnginesCanBePicked() {
        val choices = ProjectEngines.choices(installed = emptySet()).toMap()
        assertTrue(choices.getValue(EngineId.OUTLAW))
        assertFalse(choices.getValue(other))
        assertTrue(ProjectEngines.choices(setOf(other.agent!!)).toMap().getValue(other))
    }

    @Test fun anOpenedProjectRunsOnItsOwnEngineElseTheApps() {
        assertEquals(AgentKind.OUTLAW, ProjectEngines.toUse(AgentKind.OUTLAW.stableId, other.agent!!.stableId))
        assertEquals(other.agent, ProjectEngines.toUse(null, other.agent.stableId))
        assertNull(ProjectEngines.toUse("not-an-engine", "nor-this"))
        // critic F4 S7: an engine uninstalled since the project was made falls back to the app's engine
        assertEquals(AgentKind.OUTLAW, ProjectEngines.toUse(other.agent.stableId, AgentKind.OUTLAW.stableId, installed = emptySet()))
        assertEquals(other.agent, ProjectEngines.toUse(other.agent.stableId, AgentKind.OUTLAW.stableId, installed = setOf(other.agent)))
    }

    @Test fun theEngineIsStoredWithTheProject() {
        val s = ProjectAgentSettings(engine = other.agent!!.stableId)
        assertEquals(other.agent.stableId, ProjectAgentSettings.decode(s.encode())!!.engine)
        assertNull("older saves have none", ProjectAgentSettings.decode("""{"model":"x"}""")!!.engine)
    }

    @Test fun theSheetMarksAnEngineThatIsNotInstalled() {
        compose.setContent {
            ScreenshotFrame(dark = false) {
                ProjectSheet(ProjectDraft(name = "Mon site"), emptySet(), false, null, {}, {}, {}, {}, {}, inFirstRun = false, installedAgents = emptySet())
            }
        }
        // v23-int: F3 put the engines behind one « Moteur » row (a dropdown); F4's mark is on the dropdown's items.
        compose.onNodeWithTag(PROJECT_ENGINE_ROW_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("${other.brand} · à installer").assertIsNotEnabled()
        val usable = compose.onAllNodes(hasText(EngineId.OUTLAW.brand) and hasClickAction() and isEnabled()).fetchSemanticsNodes()
        assertTrue("Outlaw (built in) can be picked", usable.isNotEmpty())
    }

    @Test fun creatingAProjectNoLongerChangesTheAppsEngine() {
        val vm = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
            .resolve("com/jarves/mh/ui/MainViewModel.kt").readText()
        val create = vm.substringAfter("fun createProjectFromDraft(").substringBefore("\n    fun ")
        assertFalse("the sheet's engine must not call selectAgent", "selectAgent(" in create)
        assertTrue("it is stored with the project", "setEngine(named.id" in create)
    }
}
