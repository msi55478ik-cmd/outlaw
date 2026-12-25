package com.jarves.mh.ui.projects

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.model.ProjectType
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.ProjectsScreen
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream

/** S2b: the project sheet from the Projets screen, its Android templates, the applied names and the folder depth guard. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class S2bSheetTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun modeOf(vm: MainViewModel, id: String) = ProjectSettingsRepository(vm.preferences).approvalMode(id, ModeMigration.Engine.OTHER)

    /** M2, view model side: a project made from the Projets sheet keeps the sheet's mode and leaves the first run alone. */
    @Test fun projetsSheetProjectStoresItsModeWithoutTouchingTheFirstRun() {
        val vm = MainViewModel(app)
        idle()
        val before = vm.state.value.firstRunProjectDone
        vm.createProjectFromDraft(ProjectDraft(name = "deux", mode = ProjectApprovalMode.PLAN), fromFirstRun = false)
        idle()
        val p = vm.state.value.projects.first { it.name == "deux" }
        assertEquals(ProjectApprovalMode.PLAN, modeOf(vm, p.id))
        assertEquals(before, vm.state.value.firstRunProjectDone)
    }

    /** The old dialog's Android templates live on in the sheet: a Compose project is generated, with the sheet's mode. */
    @Test fun androidTemplateFromTheSheetCreatesAnAndroidProject() {
        val vm = MainViewModel(app)
        idle()
        vm.createProjectFromDraft(ProjectDraft(name = "Appli", androidTemplate = AndroidTemplate.COMPOSE, mode = ProjectApprovalMode.PLAN), fromFirstRun = false)
        idle()
        val p = vm.state.value.projects.first { it.name == "Appli" }
        assertEquals(ProjectType.ANDROID, p.type)
        assertEquals(ProjectApprovalMode.PLAN, modeOf(vm, p.id))
    }

    /** A refused « Auto » create, then a retry in « Demander »: only the retry creates a project, with the retry's mode. */
    @Test fun retryAfterRefusalAppliesOnlyTheRetrysMode() {
        val vm = MainViewModel(app)
        idle()
        vm._state.value = vm._state.value.copy(projectTerminalRunning = true)
        vm.createProjectFromDraft(ProjectDraft(name = "r", mode = ProjectApprovalMode.AUTO))
        vm._state.value = vm._state.value.copy(projectTerminalRunning = false)
        vm.createProjectFromDraft(ProjectDraft(name = "r", mode = ProjectApprovalMode.DEMANDER))
        idle()
        val created = vm.state.value.projects.filter { it.name == "r" }
        assertEquals(1, created.size)
        assertEquals(ProjectApprovalMode.DEMANDER, modeOf(vm, created.single().id))
    }

    /** The Projets sheet: name typed, « Demander » kept, « Créer le projet » hands the draft over; « Annuler » closes it. */
    @Test fun projetsSheetCreatesThroughTheDraftAndCancels() {
        val drafts = mutableListOf<ProjectDraft>()
        compose.setContent { ScreenshotFrame(false) { ProjectsScreen(state = AppUiState(), onCreateFromDraft = { drafts += it }) } }
        compose.onNodeWithText(app.getString(R.string.projects_new_project)).performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Mon site")
        compose.onNodeWithText(app.getString(R.string.projsheet_create)).performClick()
        compose.waitForIdle()
        assertEquals(1, drafts.size)
        assertEquals("Mon site", drafts.single().name)
        assertEquals(ProjectSource.NEW, drafts.single().source)
        assertEquals(ProjectApprovalMode.DEMANDER, drafts.single().mode)
        assertNull(drafts.single().androidTemplate)
        compose.onNodeWithText(app.getString(R.string.action_cancel)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(app.getString(R.string.projsheet_create)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.projects_new_project)).assertExists()
    }

    /** The first-run chrome stays out of the Projets sheet, the Android template chips stay out of the first run. */
    @Test fun chromeDiffersBetweenFirstRunAndProjets() {
        var inFirstRun by androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { ScreenshotFrame(false) { ProjectSheet(ProjectDraft(name = "a"), emptySet(), false, null, {}, {}, {}, {}, {}, inFirstRun = inFirstRun) } }
        compose.onNodeWithText(app.getString(R.string.project_type_compose)).assertExists()
        compose.onNodeWithText(app.getString(R.string.firstrun_later)).assertDoesNotExist()
        inFirstRun = true
        compose.waitForIdle()
        compose.onNodeWithText(app.getString(R.string.project_type_compose)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.firstrun_later)).assertExists()
    }

    /** SHOULD 5: the name the sheet shows is the one applied (typed name first, then repo / archive name). */
    @Test fun displayNameFollowsWhatTheSheetShows() {
        assertEquals("demo", ProjectDrafts.displayName(ProjectDraft(source = ProjectSource.GIT, gitUrl = "https://github.com/x/demo.git")))
        assertEquals("Mon outil", ProjectDrafts.displayName(ProjectDraft(name = " Mon outil ", source = ProjectSource.GIT, gitUrl = "https://github.com/x/demo.git")))
        assertEquals("site", ProjectDrafts.displayName(ProjectDraft(source = ProjectSource.ZIP, pickedLabel = "site.zip")))
        assertNull(ProjectDrafts.displayName(ProjectDraft(source = ProjectSource.ZIP)))
        assertEquals("site-2", ProjectDrafts.uniqueSlug("Site", setOf("site")))
        val d = ProjectDraft(name = "a", androidTemplate = AndroidTemplate.XML)
        assertEquals(d, ProjectDrafts.fromJson(ProjectDrafts.toJson(d)))
    }

    private class FileNode(private val file: File) : ImportNode {
        override val name: String get() = file.name
        override val isDirectory: Boolean get() = file.isDirectory
        override fun children(): List<ImportNode> = file.listFiles().orEmpty().sortedBy { it.name }.map { FileNode(it) }
        override fun open(): InputStream = file.inputStream()
    }

    /** SHOULD 4: content deeper than the copy limit is refused with a reason, never dropped silently. */
    @Test fun tooDeepFolderIsRefusedNotTruncated() {
        val root = tmp.newFolder("deep")
        var dir = root
        repeat(FolderImport.MAX_DEPTH + 2) { dir = File(dir, "d$it").apply { mkdirs() } }
        File(dir, "bottom.txt").writeText("x")
        File(root, "top.txt").writeText("y")
        val dest = File(tmp.root, "out")
        try {
            FolderImport.copyTree(FileNode(root), dest)
            fail("a folder deeper than the limit must be refused")
        } catch (e: FolderImportException) {
            assertEquals(FolderImportException.Reason.TOO_DEEP, e.reason)
        }
    }
}
