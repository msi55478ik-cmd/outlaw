package com.jarves.mh.hooks

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.projectsTabList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * UX-B S2 (UX_CHAT.md §2 « Approbations »): a free chat (the QUICK_PROJECT container S1 creates) is always « Demander »
 * and its mode cannot be changed — neither Auto nor Plan sticks, and a turn starts in « Demander ». It is a
 * conversation, not a project: absent from the Projects tab and from Réglages › Projets et approbations.
 * NeverAutoApproveInvariantTest stays unchanged beside this test. Real MainViewModel and the ONE mode store.
 * RED on a2d5b7bd (with a stub helper): Auto stuck on the free chat and it was listed as a project.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class UxBFreeChatDemanderTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun freeChat(vm: MainViewModel): String {
        val before = vm.state.value.projects.map { it.id }.toSet()
        assertTrue(vm.startFreeChat("Une question rapide sur les coroutines"))
        idle()
        val p = vm.state.value.projects.single { it.id !in before }
        assertEquals(ProjectKind.QUICK_PROJECT, p.kind)
        return p.id
    }

    @Test fun aFreeChatStaysDemanderWhateverIsPicked() {
        val vm = MainViewModel(app)
        idle()
        val id = freeChat(vm)
        assertEquals(ProjectApprovalMode.DEMANDER, vm.approvalsFor(id))
        for (m in listOf(ProjectApprovalMode.AUTO, ProjectApprovalMode.PLAN)) {
            vm.setProjectApprovals(id, m)
            idle()
            assertEquals("picked $m", ProjectApprovalMode.DEMANDER, vm.approvalsFor(id))
            assertEquals("a turn starts in « Demander » after $m", ProjectApprovalMode.DEMANDER, vm.runStartMode(id))
        }
    }

    // RV_UXB1 SHOULD: the real view model’s check (not a stand-in predicate) ignores an Auto stored by a 1.3.0 writer.
    @Test fun aStoredAutoIsIgnoredForAFreeChatButKeptForAProject() {
        val vm = MainViewModel(app)
        idle()
        val id = freeChat(vm)
        val plain = ProjectSettingsRepository(vm.preferences) // a writer with no free-chat guard, as in 1.3.0
        plain.setApprovalMode("p-real", ProjectApprovalMode.AUTO, 1L)
        assertEquals("sanity: a real project keeps an explicit Auto", ProjectApprovalMode.AUTO, plain.approvalMode("p-real", ModeMigration.Engine.OTHER))
        plain.setApprovalMode(id, ProjectApprovalMode.AUTO, 1L) // e.g. an old quick project chosen Auto before 1.3.1
        assertEquals(ProjectApprovalMode.AUTO, plain.approvalMode(id, ModeMigration.Engine.OTHER))
        for (e in ModeMigration.Engine.entries) {
            assertEquals("engine $e", ProjectApprovalMode.DEMANDER, vm.projectSettings.approvalMode(id, e))
        }
        assertEquals(ProjectApprovalMode.DEMANDER, vm.approvalsFor(id))
        assertEquals(ProjectApprovalMode.DEMANDER, vm.runStartMode(id))
        assertEquals("DSH reads the same store: never AUTO in a free chat", ProjectApprovalMode.DEMANDER, com.jarves.mh.runtime.DshApprovalWiring.modeFor(vm.projectSettings, id))
    }

    @Test fun aFreeChatIsNotListedAsAProject() {
        val vm = MainViewModel(app)
        idle()
        val id = freeChat(vm)
        val listed = projectsTabList(vm.state.value.projects)
        assertTrue("free chat hidden from the Projects tab", listed.none { it.id == id })
        assertTrue("only real projects listed", listed.all { it.kind == ProjectKind.PROJECT })
        assertEquals("approval counts cover listed projects only", listed.size, vm.approvalCounts().values.sum())
    }
}
