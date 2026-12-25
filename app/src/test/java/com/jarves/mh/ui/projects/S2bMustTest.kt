package com.jarves.mh.ui.projects

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.ProjectsScreen
import com.jarves.mh.ui.ScreenshotFrame
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * S2b — RV-S2's two MUSTs, written against the API 6cdc4df already had so they run (and fail) on it:
 * M1 the sheet's approval mode never lands on another project; M2 the Projets screen opens the Outlaw project sheet.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class S2bMustTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun modeOf(vm: MainViewModel, id: String) = ProjectSettingsRepository(vm.preferences).approvalMode(id, ModeMigration.Engine.OTHER)

    /** M1: « Auto » picked, the create refused (a terminal command is running), « Plus tard », then a project from Projets → still « Demander ». */
    @Test fun refusedSheetCreateNeverLeaksItsModeToTheNextProject() {
        val vm = MainViewModel(app)
        idle()
        vm._state.update { it.copy(projectTerminalRunning = true) }
        vm.createProjectFromDraft(ProjectDraft(name = "a", mode = ProjectApprovalMode.AUTO))
        idle()
        assertTrue(vm.state.value.projects.none { it.name == "a" })
        vm.skipFirstProject()
        vm._state.update { it.copy(projectTerminalRunning = false) }
        idle()
        vm.createProject("b")
        idle()
        val b = vm.state.value.projects.first { it.name == "b" }
        assertEquals(ProjectApprovalMode.DEMANDER, modeOf(vm, b.id))
    }

    /** M1 positive: the mode chosen in the sheet lands on the project the sheet created, and the first-run step closes. */
    @Test fun sheetModeLandsOnTheProjectItCreated() {
        val vm = MainViewModel(app)
        idle()
        vm.createProjectFromDraft(ProjectDraft(name = "x", mode = ProjectApprovalMode.PLAN))
        idle()
        val x = vm.state.value.projects.first { it.name == "x" }
        assertEquals(ProjectApprovalMode.PLAN, modeOf(vm, x.id))
        assertTrue(vm.state.value.firstRunProjectDone)
    }

    /** M2: « Nouveau projet » on the Projets screen opens the project sheet (folder source, « Demander » mode). */
    @Test fun projetsNewProjectOpensTheProjectSheet() {
        compose.setContent { ScreenshotFrame(false) { ProjectsScreen(state = AppUiState()) } }
        compose.onNodeWithText(app.getString(R.string.projects_new_project)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(app.getString(R.string.projsheet_source_folder)).assertExists()
        compose.onNodeWithText(app.getString(R.string.projsheet_mode_demander)).assertExists()
    }
}
