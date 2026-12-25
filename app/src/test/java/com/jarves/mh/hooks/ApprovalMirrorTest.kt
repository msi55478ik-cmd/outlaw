package com.jarves.mh.hooks

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.data.ProjectSettingsRepository
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A2: with the 0.5 store wired (as in the app), agy's record and Linux flag are only its mirror. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ApprovalMirrorTest {
    private val tmp: File = Files.createTempDirectory("a2mirror").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val project = File(tmp, "workspace/demo").apply { mkdirs() }
    private val appDir = File(tmp, "app-files/approval-mode")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = ProjectSettingsRepository(AppPreferences(ApplicationProvider.getApplicationContext()))

    @After fun tearDown() { scope.cancel(); tmp.deleteRecursively() }

    private fun repo(id: String, mode: () -> ProjectApprovalMode = { store.approvalMode(id, ModeMigration.Engine.AGY) }) =
        AgyHooksRepository("demo", project, { home }, ApprovalBroker(File(home, ApprovalProtocol.HOME_DIR)), scope, appModeDir = appDir,
            mode = mode, setMode = { m -> store.setApprovalMode(id, m, 1_000L) })

    @Test fun aStale04OffRecordIsOverruledByTheStore() = runBlocking {
        ApprovalGuard.setWanted(home, "demo", false, appDir)
        val r = repo("m-new")
        r.refresh()
        assertTrue(r.state.value.approvalMode)
        assertFalse(r.ensureGuard() is ApprovalGuard.Status.Off)
        assertEquals("on", ApprovalGuard.appModeFile(appDir, "demo").readText().trim())
        assertTrue(ApprovalGuard.modeFile(home, "demo").isFile)
    }

    @Test fun anExplicitAutoInTheStoreTurnsTheMirrorOffAndBackOn() = runBlocking {
        val r = repo("m-auto")
        assertFalse(r.ensureGuard() is ApprovalGuard.Status.Off)
        store.setApprovalMode("m-auto", ProjectApprovalMode.AUTO, 2_000L)
        assertEquals(ApprovalGuard.Status.Off, r.applyMode())
        assertFalse(r.state.value.approvalMode)
        assertEquals("off", ApprovalGuard.appModeFile(appDir, "demo").readText().trim())
        assertFalse(ApprovalGuard.modeFile(home, "demo").isFile)
        store.setApprovalMode("m-auto", ProjectApprovalMode.DEMANDER, 3_000L)
        assertFalse(r.applyMode() is ApprovalGuard.Status.Off)
        assertTrue(r.state.value.approvalMode)
        assertTrue(ApprovalGuard.modeFile(home, "demo").isFile)
    }

    @Test fun anUnreadableStoreAsks() = runBlocking {
        val r = repo("m-err") { error("store unreadable") }
        assertFalse(r.ensureGuard() is ApprovalGuard.Status.Off)
        r.refresh()
        assertTrue(r.state.value.approvalMode)
    }

    /** RV-S4 MUST-1: what the hooks screen's « Réessayer » runs after a failed first load (ToolsEntryPoints onRetry). */
    private suspend fun retry(r: AgyHooksRepository) { r.retry() }

    /** A project hooks file the app cannot read: the first reload fails, the screen shows « Réessayer ». */
    private fun unreadableHooksFile(): File =
        File(project, ".agents/hooks.json").apply { parentFile!!.mkdirs(); writeText("{}"); assertTrue(setReadable(false)); org.junit.Assume.assumeFalse("RV-S4 d: root reads any file", canRead()) }

    @Test fun aFailedFirstLoadsRetryNeverStoresAMode() = runBlocking {
        val f = unreadableHooksFile()
        val r = repo("m-retry")
        r.refresh()
        assertTrue(r.state.value.error != null)
        assertFalse(r.state.value.approvalMode)
        retry(r)
        assertEquals(ProjectApprovalMode.DEMANDER, store.approvalMode("m-retry", ModeMigration.Engine.AGY))
        assertFalse(EffectiveMode.isChosen(store.raw("m-retry")))
        // Defence in depth: the switch itself can no longer store Auto with the store wired.
        assertTrue(r.setApprovalMode(false) is com.jarves.mh.tools.ToolResult.Err)
        assertEquals(ProjectApprovalMode.DEMANDER, store.approvalMode("m-retry", ModeMigration.Engine.AGY))
        assertFalse(EffectiveMode.isChosen(store.raw("m-retry")))
        f.setReadable(true)
        Unit
    }

    @Test fun aPlanProjectsRetryKeepsPlan() = runBlocking {
        store.setApprovalMode("m-plan", ProjectApprovalMode.PLAN, 5_000L)
        val f = unreadableHooksFile()
        val r = repo("m-plan")
        r.refresh()
        assertTrue(r.state.value.error != null)
        retry(r)
        assertEquals(ProjectApprovalMode.PLAN, store.approvalMode("m-plan", ModeMigration.Engine.AGY))
        r.setApprovalMode(true)
        r.setApprovalMode(false)
        assertEquals(ProjectApprovalMode.PLAN, store.approvalMode("m-plan", ModeMigration.Engine.AGY))
        f.setReadable(true)
        Unit
    }

    /** RV-S4 MUST-1: the hooks switch never stores Auto (that needs the confirm card); "on" only narrows Auto to Demander. */
    @Test fun theHooksSwitchNeverStoresAutoAndOnlyNarrows() = runBlocking {
        val r = repo("m-pick")
        assertTrue(r.setApprovalMode(false) is com.jarves.mh.tools.ToolResult.Err)
        assertEquals(ProjectApprovalMode.DEMANDER, store.approvalMode("m-pick", ModeMigration.Engine.AGY))
        assertFalse(EffectiveMode.isChosen(store.raw("m-pick")))
        store.setApprovalMode("m-pick", ProjectApprovalMode.AUTO, 2_000L) // the confirm card's explicit Auto
        assertTrue(r.setApprovalMode(true) is com.jarves.mh.tools.ToolResult.Ok<*>)
        assertEquals(ProjectApprovalMode.DEMANDER, store.approvalMode("m-pick", ModeMigration.Engine.AGY))
    }

    @Test fun theSettingsRowCountsEveryProject() {
        store.setApprovalMode("c1", ProjectApprovalMode.AUTO, 1L)
        store.setApprovalMode("c2", ProjectApprovalMode.PLAN, 1L)
        assertEquals(
            mapOf(ProjectApprovalMode.DEMANDER to 3, ProjectApprovalMode.PLAN to 1, ProjectApprovalMode.AUTO to 1),
            store.approvalCounts(listOf("c0", "c1", "c2", "c3", "c4")),
        )
    }
}
