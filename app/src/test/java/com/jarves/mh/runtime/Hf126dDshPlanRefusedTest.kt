package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * HF126d (RV-126 MUST-1): DeepSeek Harness (danger-full-access, no approval channel) must be refused in a « Plan »
 * project even when the person had chosen Auto before picking Plan (stored mode=plan, actMode=auto, actModeChosenAt>0).
 * a7d139ad passed the session's turnMode (always AUTO for non-agy engines) as an override, so that project read AUTO.
 * These tests RUN the app's wiring against real saved project settings (Robolectric SharedPreferences). The wiring
 * class is reached by reflection so that on a7d139ad (where it does not exist) the tests fail red instead of not compiling.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Hf126dDshPlanRefusedTest {
    private val prefs = AppPreferences(ApplicationProvider.getApplicationContext())
    private val store = ProjectSettingsRepository(prefs)

    private fun project(raw: String?): String {
        val id = "hf126d-" + UUID.randomUUID()
        if (raw != null) prefs.saveProjectAgentSettings(id, raw)
        return id
    }

    private fun dshMode(projectId: String): ProjectApprovalMode {
        val cls = Class.forName("com.jarves.mh.runtime.DshApprovalWiring")
        val m = cls.getMethod("modeFor", ProjectSettingsRepository::class.java, String::class.java)
        return m.invoke(cls.getField("INSTANCE").get(null), store, projectId) as ProjectApprovalMode
    }

    @Test
    fun planWithAChosenAutoUnderneathIsRefused() {
        val mode = dshMode(project("""{"mode":"plan","actMode":"auto","actModeChosenAt":1}"""))
        assertNotEquals(ProjectApprovalMode.AUTO, mode)
        assertEquals(ProjectApprovalMode.PLAN, mode)
    }

    @Test
    fun reviewIsRefused() {
        assertNotEquals(ProjectApprovalMode.AUTO, dshMode(project("""{"mode":"review","actMode":"auto","actModeChosenAt":1}""")))
    }

    @Test
    fun garbageUnknownMissingAndUnchosenAreRefused() {
        listOf(
            "not json {",
            """{"mode":"yolo","actMode":"auto","actModeChosenAt":1}""",
            """{"actMode":"auto","actModeChosenAt":1}""",
            """{"mode":"auto","actMode":"auto"}""",
            null,
        ).forEach { raw -> assertNotEquals("raw=$raw", ProjectApprovalMode.AUTO, dshMode(project(raw))) }
    }

    @Test
    fun aChosenAutoProjectRunsInAuto() {
        assertEquals(ProjectApprovalMode.AUTO, dshMode(project("""{"mode":"auto","actMode":"auto","actModeChosenAt":1}""")))
    }

    @Test
    fun mainViewModelWiresDshThroughTheSavedModeOnly() {
        val vm = listOf(File("src/main/java/com/jarves/mh/ui/MainViewModel.kt"), File("app/src/main/java/com/jarves/mh/ui/MainViewModel.kt")).first { it.exists() }.readText()
        val start = vm.indexOf("DshRuntimeBridge(")
        val block = vm.substring(start, vm.indexOf("internal val installer", start))
        assertTrue("dsh must be wired through DshApprovalWiring", block.contains("DshApprovalWiring.modeFor(projectSettings, id)"))
        assertFalse("dsh must never read a turn override", block.contains("turnMode") || block.contains("turnOwner"))
    }

    @Test
    fun otherEnginesKeepTheirRule() {
        // Claude / ACP / Outlaw still read the shared rule with their own one-turn override (« Exécuter le plan »).
        val id = project("""{"mode":"plan","actMode":"auto","actModeChosenAt":1}""")
        assertEquals(ProjectApprovalMode.PLAN, store.approvalMode(id, ModeMigration.Engine.CLAUDE))
        assertEquals(ProjectApprovalMode.AUTO, store.approvalMode(id, ModeMigration.Engine.CLAUDE, AgyMode.AUTO))
        assertEquals(ProjectApprovalMode.PLAN, store.approvalMode(id, ModeMigration.Engine.CLAUDE, AgyMode.PLAN))
        val unchosen = project("""{"mode":"plan","actMode":"auto"}""")
        assertEquals(ProjectApprovalMode.DEMANDER, store.approvalMode(unchosen, ModeMigration.Engine.CLAUDE, AgyMode.AUTO))
    }
}
