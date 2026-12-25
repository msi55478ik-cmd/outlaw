package com.jarves.mh.hooks

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.approval.ApprovalKindText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Approvals rework (Guest 2026-10-26 10:18Z) on the real stores: the level is stored per project, follows the global
 * default otherwise, survives a model save, a free chat is never Libre, an explicit old « Auto » becomes Libre with the
 * hook, and every action kind has words for the card.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class ApprovalLevelStoreTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun levelIsPerProjectWithAGlobalDefault() {
        val vm = MainViewModel(app)
        idle()
        val repo = ProjectSettingsRepository(vm.preferences)
        vm.preferences.approvalLevelGlobal = null
        assertEquals("new default", ApprovalLevel.AUTO, repo.approvalLevel("p1", vm.preferences.approvalLevelGlobal))
        vm.preferences.approvalLevelGlobal = ApprovalLevel.PRUDENT
        assertEquals(ApprovalLevel.PRUDENT, repo.approvalLevel("p1", vm.preferences.approvalLevelGlobal))
        repo.setApprovalChoice("p1", ApprovalChoice.LIBRE, 5L)
        assertEquals(ApprovalLevel.LIBRE, repo.approvalLevel("p1", vm.preferences.approvalLevelGlobal))
        assertEquals("Libre keeps the approval hook", ProjectApprovalMode.DEMANDER, repo.approvalMode("p1", ModeMigration.Engine.OTHER))
        assertEquals(ApprovalChoice.LIBRE, repo.approvalChoice("p1", null))
        // A model save does not drop the level.
        repo.save("p1", repo.load("p1")!!.copy(model = "some-model"))
        assertEquals(ApprovalLevel.LIBRE, repo.storedApprovalLevel("p1"))
        // Plan keeps the stored level for when the person leaves Plan.
        repo.setApprovalChoice("p1", ApprovalChoice.PLAN, 6L)
        assertEquals(ApprovalLevel.PRUDENT, repo.approvalLevel("p1", null))
        assertEquals(ApprovalChoice.PLAN, repo.approvalChoice("p1", null))
        assertEquals(ApprovalLevel.LIBRE, repo.storedApprovalLevel("p1"))
        // « Suivre le réglage par défaut ».
        repo.setApprovalChoice("p1", ApprovalChoice.AUTO, 7L, followDefault = true)
        assertNull(repo.storedApprovalLevel("p1"))
        assertEquals(ApprovalLevel.PRUDENT, repo.approvalLevel("p1", ApprovalLevel.PRUDENT))
        vm.preferences.approvalLevelGlobal = null
    }

    @Test fun anExplicitOldAutoProjectMovesToLibreOnce() {
        val vm = MainViewModel(app)
        idle()
        val repo = ProjectSettingsRepository(vm.preferences)
        repo.setApprovalMode("old", ProjectApprovalMode.AUTO, 3L) // a 2.1 explicit Auto: no approval hook
        assertEquals(listOf("old"), repo.migrateLegacyAuto(listOf("old", "other")))
        assertEquals(ProjectApprovalMode.DEMANDER, repo.approvalMode("old", ModeMigration.Engine.OTHER))
        assertTrue(repo.approvalMode("old", ModeMigration.Engine.OTHER).approvalHook)
        assertEquals(ApprovalLevel.LIBRE, repo.approvalLevel("old", ApprovalLevel.PRUDENT))
        assertEquals("idempotent", emptyList<String>(), repo.migrateLegacyAuto(listOf("old")))
    }

    @Test fun theSettingsAutoPickIsLibreWithTheHook() {
        val vm = MainViewModel(app)
        idle()
        val id = vm.state.value.projects.firstOrNull()?.id ?: return
        vm.setProjectApprovals(id, ProjectApprovalMode.AUTO)
        idle()
        assertNotEquals("no hook-less Auto any more", ProjectApprovalMode.AUTO, vm.approvalsFor(id))
    }

    @Test fun everyKindHasWordsAndTheAutoLineIsNeutral() {
        val res = app.resources
        ActionKind.entries.forEach { k -> assertTrue(k.name, res.getString(ApprovalKindText.wants(k)).isNotBlank()) }
        assertEquals("L’agent veut envoyer sur le dépôt distant (push)",
            res.getString(com.jarves.mh.R.string.appr_card_wants, res.getString(ApprovalKindText.wants(ActionKind.GIT_PUSH))))
        val ran = ApprovalBroker.AutoRan("demo", "run_command", "npm test", ActionKind.TEST_OR_BUILD, PolicyVerdict.ALLOW, 1L)
        assertEquals("Fait automatiquement", res.getString(ApprovalKindText.autoLine(ran)!!))
        assertNull(ApprovalKindText.autoLine(null))
        assertEquals(ran, ApprovalKindText.match(listOf(ran), "demo", "run_command", " npm test ", 1L))
        assertNull(ApprovalKindText.match(listOf(ran), "other", "run_command", "npm test", 1L))
        // CRITIC_F5 S1: an old record never labels a later call (one the person approved on a card), and no start = no line.
        assertNull(ApprovalKindText.match(listOf(ran), "demo", "run_command", "npm test", 1L + ApprovalKindText.WINDOW_MS + 1))
        assertNull(ApprovalKindText.match(listOf(ran), "demo", "run_command", "npm test", null))
    }
}
