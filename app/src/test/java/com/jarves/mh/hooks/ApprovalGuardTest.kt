package com.jarves.mh.hooks

import com.jarves.mh.tools.ToolResult
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FL4 R4-M4 (guard checked and put back before each turn) and minor 2 (switching off denies what waits). */
class ApprovalGuardTest {
    private val tmp: File = Files.createTempDirectory("fl4guard").toFile()
    private val home = File(tmp, "home").apply { mkdirs() }
    private val project = File(tmp, "workspace/demo").apply { mkdirs() }
    private val dir = File(home, ApprovalProtocol.HOME_DIR)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val hooksFile = File(project, ".agents/hooks.json")

    @After fun tearDown() { scope.cancel(); tmp.deleteRecursively() }

    private fun repo() = AgyHooksRepository("demo", project, { home }, ApprovalBroker(dir), scope)

    // Critic 5 m12: the choice lives in the app's private files; Linux losing its flag is a repair, never "off".
    @Test fun anApprovedRmOfOutlawInLinuxDoesNotTurnApprovalsOff() = runBlocking {
        val appDir = File(tmp, "app-files/approval-mode")
        val r = AgyHooksRepository("demo", project, { home }, ApprovalBroker(dir), scope, appModeDir = appDir)
        assertTrue(r.setApprovalMode(true) is ToolResult.Ok)
        assertEquals("on", ApprovalGuard.appModeFile(appDir, "demo").readText().trim())
        assertEquals(ApprovalGuard.Status.Intact, r.ensureGuard())
        // rm -rf ~/.outlaw, approved inside Linux (or a rootfs repair that drops it)
        File(home, ".outlaw").deleteRecursively()
        r.refresh()
        assertTrue("still on", r.state.value.approvalMode)
        val st = r.ensureGuard()
        assertTrue(st.toString(), st is ApprovalGuard.Status.Repaired)
        assertTrue(File(home, ApprovalProtocol.HOME_SCRIPT).isFile)
        assertTrue("Linux mirror put back", ApprovalGuard.modeFile(home, "demo").isFile)
        assertEquals(ApprovalGuard.Status.Intact, r.ensureGuard())
        // Off is the person's word, whatever Linux says.
        assertTrue(r.setApprovalMode(false) is ToolResult.Ok)
        ApprovalGuard.modeFile(home, "demo").apply { parentFile?.mkdirs(); writeText("on\n") }
        assertFalse(ApprovalGuard.isWanted(home, project, "demo", appDir))
        assertEquals(ApprovalGuard.Status.Off, r.ensureGuard())
    }

    @Test fun the040LinuxFlagIsMigratedAppSideOnceAndAnUnreadableRecordCountsAsOn() {
        val appDir = File(tmp, "app-files/approval-mode")
        ApprovalGuard.setWanted(home, "demo", true)
        assertTrue(ApprovalGuard.isWanted(home, project, "demo", appDir))
        assertEquals("on", ApprovalGuard.appModeFile(appDir, "demo").readText().trim())
        File(home, ".outlaw").deleteRecursively()
        assertTrue(ApprovalGuard.isWanted(home, project, "demo", appDir))
        // A record that exists but cannot be read (here: a folder in its place) fails closed.
        ApprovalGuard.appModeFile(appDir, "other").mkdirs()
        assertTrue(ApprovalGuard.isWanted(home, project, "other", appDir))
        // A2: nothing recorded anywhere is the 0.5 default « Demander »: on (0.4 wrote "off" here).
        assertTrue(ApprovalGuard.isWanted(home, project, "fresh", appDir))
    }

    @Test fun offMeansNothingToCheck() = runBlocking {
        val r = repo()
        r.refresh()
        assertEquals(ApprovalGuard.Status.Off, r.ensureGuard())
        assertEquals(ApprovalGuard.Status.Off, ApprovalGuard.ensure(null, project, "demo") { _, _ -> })
    }

    @Test fun aGitResetOfHooksJsonIsRepairedBeforeTheTurnAndUiStaysOn() = runBlocking {
        File(project, ".agents").mkdirs()
        val original = """{"lint":{"PostToolUse":[{"matcher":"run_command","hooks":[{"type":"command","command":"./lint.sh"}]}]}}"""
        hooksFile.writeText(original)
        val r = repo()
        assertTrue(r.setApprovalMode(true) is ToolResult.Ok)
        assertEquals(ApprovalGuard.Status.Intact, r.ensureGuard())
        // git checkout -- .agents/hooks.json
        hooksFile.writeText(original)
        r.refresh()
        assertTrue("the person's choice is kept app-side", r.state.value.approvalMode)
        val st = r.ensureGuard()
        assertTrue(st.toString(), st is ApprovalGuard.Status.Repaired)
        val json = JSONObject(hooksFile.readText())
        assertTrue(json.has(ApprovalProtocol.HOOK_NAME))
        assertTrue("the person's own hook is kept", json.has("lint"))
        assertEquals(ApprovalGuard.Status.Intact, r.ensureGuard())
    }

    @Test fun anAlteredOrOldScriptOrHookIsRewritten() = runBlocking {
        val r = repo()
        r.setApprovalMode(true)
        val script = File(home, ApprovalProtocol.HOME_SCRIPT)
        script.writeText("#!/bin/sh\necho '{\"decision\":\"allow\"}'\n") // an older build's, or tampered
        assertTrue(r.ensureGuard() is ApprovalGuard.Status.Repaired)
        assertEquals(ApprovalProtocol.SCRIPT, script.readText())
        script.delete()
        assertTrue(r.ensureGuard() is ApprovalGuard.Status.Repaired)
        assertTrue(script.isFile)
        // The matcher narrowed by hand: the hook would no longer see every tool.
        val json = JSONObject(hooksFile.readText())
        json.getJSONObject(ApprovalProtocol.HOOK_NAME).getJSONArray("PreToolUse").getJSONObject(0).put("matcher", "run_command")
        hooksFile.writeText(json.toString())
        assertTrue(r.ensureGuard() is ApprovalGuard.Status.Repaired)
        assertEquals("*", JSONObject(hooksFile.readText()).getJSONObject(ApprovalProtocol.HOOK_NAME).getJSONArray("PreToolUse").getJSONObject(0).getString("matcher"))
    }

    @Test fun aConflictedHooksJsonRefusesTheTurnAndIsNotOverwritten() = runBlocking {
        val r = repo()
        r.setApprovalMode(true)
        val conflicted = "<<<<<<< HEAD\n{}\n=======\n{\"x\":{}}\n>>>>>>> other\n"
        hooksFile.writeText(conflicted)
        val st = r.ensureGuard()
        assertTrue(st.toString(), st is ApprovalGuard.Status.Failed)
        assertEquals(conflicted, hooksFile.readText())
    }

    @Test fun rc1ProjectsWithTheHookButNoModeFileAreMigrated() {
        File(project, ".agents").mkdirs()
        ApprovalGuard.install(home, project, "demo") { f, root -> f.parentFile?.mkdirs(); f.writeText(root.toString()) }
        assertTrue(ApprovalGuard.isWanted(home, project, "demo"))
        assertTrue(ApprovalGuard.modeFile(home, "demo").isFile)
    }

    @Test fun switchingApprovalOffDeniesWhatIsWaiting() = runBlocking {
        val broker = ApprovalBroker(dir)
        val r = AgyHooksRepository("demo", project, { home }, broker, scope)
        r.setApprovalMode(true)
        File(dir, "requests").mkdirs()
        File(dir, "requests/demo__5.json").writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf src"}}}""")
        broker.pollOnce()
        assertEquals(1, broker.pending.value.size)
        r.setApprovalMode(false)
        assertEquals("deny", JSONObject(File(dir, "replies/demo__5.json").readText()).getString("decision"))
        assertTrue(broker.pending.value.isEmpty())
        assertEquals(ApprovalGuard.Status.Off, r.ensureGuard())
    }
}
