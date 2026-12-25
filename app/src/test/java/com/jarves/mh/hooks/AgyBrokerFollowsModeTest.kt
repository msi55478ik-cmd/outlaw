package com.jarves.mh.hooks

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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A2 « une seule source d'approbations »: agy's broker (the PreToolUse hook + the app-side record it mirrors) follows
 * the project's 0.5 mode. Written against the base API, so it runs (and fails) on the base sha 6daccba too: there a new
 * project's record was written "off" and agy ran without asking.
 */
class AgyBrokerFollowsModeTest {
    private val tmp: File = Files.createTempDirectory("a2agy").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val project = File(tmp, "workspace/demo").apply { mkdirs() }
    private val appDir = File(tmp, "app-files/approval-mode")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() { scope.cancel(); tmp.deleteRecursively() }

    private fun repo() = AgyHooksRepository("demo", project, { home }, ApprovalBroker(File(home, ApprovalProtocol.HOME_DIR)), scope, appModeDir = appDir)

    @Test fun aNewProjectAsksAndIsNeverRecordedOff() {
        assertTrue("a new project asks (« Demander »)", ApprovalGuard.isWanted(home, project, "demo", appDir))
        assertEquals("on", ApprovalGuard.appModeFile(appDir, "demo").readText().trim())
        assertEquals(ApprovalDefaults.NEW_PROJECT_MODE, ProjectApprovalMode.DEMANDER)
    }

    @Test fun theGuardOfANewAgyProjectIsInstalledBeforeItsFirstTurn() = runBlocking {
        val r = repo()
        r.refresh()
        assertTrue("the hooks screen says it asks", r.state.value.approvalMode)
        val st = r.ensureGuard()
        assertNotEquals("a new project never runs agy without its approval hook", ApprovalGuard.Status.Off, st)
        assertTrue(st.toString(), st is ApprovalGuard.Status.Repaired || st is ApprovalGuard.Status.Intact)
        assertTrue("hook installed", ApprovalGuard.problems(home, project, "demo").isEmpty())
        assertTrue("Linux mirror set", ApprovalGuard.modeFile(home, "demo").isFile)
        assertEquals(ApprovalGuard.Status.Intact, r.ensureGuard())
    }

    @Test fun nothingInLinuxCanTurnANewProjectToAuto() = runBlocking {
        // An approved `rm -rf ~/.outlaw` (or a rootfs repair) before the first turn: still asks.
        File(home, ".outlaw").deleteRecursively()
        assertTrue(ApprovalGuard.isWanted(home, project, "demo", appDir))
        assertFalse(repo().ensureGuard() is ApprovalGuard.Status.Off)
    }
}
