package com.jarves.mh.hooks

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Code critic B1 R5 S3: the one-time Libre warning on the real ViewModel — an engine « Auto » pick never sets Libre unseen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class LibreWarningVmB1R5Test {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun anAutoPickWaitsOnTheWarningOnceAndOnlyAYesSetsLibre() {
        val vm = MainViewModel(app)
        idle()
        vm.preferences.approvalLibreWarned = false
        val repo = ProjectSettingsRepository(vm.preferences)
        val id = "p-libre-r5"
        val before = repo.approvalChoice(id, null)

        vm.setProjectApprovals(id, ProjectApprovalMode.AUTO)
        idle()
        assertEquals("the warning is up for this project", id, vm.libreWarnFor.value)
        assertNotEquals("nothing set while the warning waits", ApprovalChoice.LIBRE, repo.approvalChoice(id, null))

        vm.answerLibreWarning(false)
        idle()
        assertNull(vm.libreWarnFor.value)
        assertEquals("« Annuler » changes nothing", before, repo.approvalChoice(id, null))
        assertFalse(vm.preferences.approvalLibreWarned)

        vm.setProjectApprovals(id, ProjectApprovalMode.AUTO)
        idle()
        vm.answerLibreWarning(true)
        idle()
        assertEquals("« J’ai compris » sets Libre", ApprovalChoice.LIBRE, repo.approvalChoice(id, null))
        assertTrue(vm.preferences.approvalLibreWarned)

        val other = "p-libre-r5-b"
        vm.setProjectApprovals(other, ProjectApprovalMode.AUTO)
        idle()
        assertNull("seen once, never again", vm.libreWarnFor.value)
        assertEquals(ApprovalChoice.LIBRE, repo.approvalChoice(other, null))
        vm.preferences.approvalLibreWarned = false
    }
}
