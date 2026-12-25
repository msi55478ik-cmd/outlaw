package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.hooks.ApprovalLevel
import com.jarves.mh.hooks.ProjectApprovalMode
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Root steer (beta 4): the DeepSeek Harness chat engine ran only when the project's old engine mode was « Auto », which no
 * screen saves any more — a project the person set to Libre was refused. Red on beta 3: [DshApprovalWiring.modeFor] read the
 * saved engine mode only, so Libre came back « Demander ». It now launches on the Libre level and nowhere else.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F5DshEngineGateTest {
    private val prefs = AppPreferences(ApplicationProvider.getApplicationContext())
    private var freeChatId: String? = null
    private val store = ProjectSettingsRepository(prefs, isFreeChat = { it == freeChatId })

    private fun project(choice: ApprovalChoice): String =
        ("f5dsh-" + UUID.randomUUID()).also { store.setApprovalChoice(it, choice, now = 1L) }

    @Test fun aLibreProjectLaunches() {
        assertEquals(ProjectApprovalMode.AUTO, DshApprovalWiring.modeFor(store, project(ApprovalChoice.LIBRE)))
    }

    @Test fun prudentTheNewAutoAndPlanAreRefused() {
        listOf(ApprovalChoice.PRUDENT, ApprovalChoice.AUTO, ApprovalChoice.PLAN).forEach { c ->
            assertNotEquals("$c", ProjectApprovalMode.AUTO, DshApprovalWiring.modeFor(store, project(c)))
        }
    }

    @Test fun aFreeChatIsRefusedEvenWithLibreAsTheGlobalDefault() {
        val saved = prefs.approvalLevelGlobal
        try {
            prefs.approvalLevelGlobal = ApprovalLevel.LIBRE
            val id = "f5dsh-free-" + UUID.randomUUID()
            freeChatId = id
            assertEquals(ProjectApprovalMode.DEMANDER, DshApprovalWiring.modeFor(store, id))
        } finally {
            prefs.approvalLevelGlobal = saved
        }
    }
}
