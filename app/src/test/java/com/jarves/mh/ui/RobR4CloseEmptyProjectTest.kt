package com.jarves.mh.ui

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Code critic r4 M1: closing a fresh project nobody typed in still deletes it. The r4 « transcript pending » guard was
 * always true at that moment (closeProject's own persistMessages had just queued the welcome-only snapshot), so the
 * empty project stayed in the list for good. Real MainViewModel; red on afde7d30.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class RobR4CloseEmptyProjectTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun closingAFreshEmptyProjectStillDeletesIt() {
        val vm = MainViewModel(app)
        idle()
        val before = vm.state.value.projects.map { it.id }.toSet()
        vm.createQuickProject()
        idle()
        val id = vm.state.value.projects.single { it.id !in before }.id
        assertEquals(id, vm.state.value.activeProject?.id)
        vm.closeProject()
        idle()
        assertTrue("the empty project is removed on close", vm.state.value.projects.none { it.id == id })
    }
}
