package com.jarves.mh.ui.approval

import androidx.compose.runtime.collectAsState
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.hooks.ApprovalLevel
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ModeMigrationStore
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.Project
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P1 #16: an explicit old « Auto » became Libre at start-up with no word (the notice had no caller and no line
 * for it). Guest's 2026-10-26 decision stands (old Auto → Libre); what changes is that it is said, on Poste, with a
 * one-tap « Repasser en Auto ». Red on beta 3: the store's notice did not list the project, and nothing showed it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5MigrationNoticeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    /** The notice really displays on Poste (it had no caller on beta 3), above everything else. */
    @Test fun theNoticeDisplaysOnPoste() {
        val port = FakeModeMigrationPort(ModeMigrationUiState(listOf(ModeMigrationUiState.MovedProject("shop", "boutique", nowLibre = true)), agyKept = false))
        compose.setContent {
            com.jarves.mh.ui.ScreenshotFrame(false) {
                com.jarves.mh.ui.poste.PosteScreen(
                    com.jarves.mh.ui.poste.PosteUiState(),
                    com.jarves.mh.ui.poste.PosteActions(),
                    noticeCard = { ModeMigrationNotice(port.notice.collectAsState().value, port.actions) },
                )
            }
        }
        compose.onNode(androidx.compose.ui.test.hasTestTag("mode_migration_notice"), useUnmergedTree = true).assertExists()
        compose.onNode(androidx.compose.ui.test.hasTestTag("mode_migration_state_shop"), useUnmergedTree = true).assertExists()
    }

    @Test fun anOldAutoBecomesLibreAndIsListedWithItsWayBack() {
        val prefs = AppPreferences(ApplicationProvider.getApplicationContext())
        val repo = ProjectSettingsRepository(prefs)
        repo.setApprovalMode("old", ProjectApprovalMode.AUTO, 3L)
        val store = ModeMigrationStore(tmp.newFile("mig.json").apply { delete() })
        val controller = ModeMigrationController(repo, store, clock = { 10L })
        controller.runOnce(listOf(Project(id = "old", name = "boutique", description = "", language = "ts")))
        assertEquals(ApprovalLevel.LIBRE, repo.approvalLevel("old", ApprovalLevel.PRUDENT))
        val listed = controller.notice.value!!.moved.filter { it.projectId == "old" }
        assertEquals(listOf(ModeMigrationUiState.MovedProject("old", "boutique", nowLibre = true)), listed)
        // « Repasser en Auto »: the new Auto level, and the project leaves the notice.
        controller.restoreAuto("old")
        assertEquals(ApprovalLevel.AUTO, repo.approvalLevel("old", ApprovalLevel.PRUDENT))
        assertEquals(emptyList<String>(), controller.notice.value?.moved.orEmpty().map { it.projectId }.filter { it == "old" })
        assertEquals(ModeMigration.Engine.CLAUDE in store.covered(), true)
    }
}
