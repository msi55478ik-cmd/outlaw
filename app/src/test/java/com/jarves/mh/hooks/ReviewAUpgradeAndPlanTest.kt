package com.jarves.mh.hooks

import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.ui.approval.ModeDescriptions
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/**
 * REVIEW_A (lane A, 0.5 wave 1) required changes 1, 2 and 4:
 * 1. a phone upgraded from 0.4.3 gets exactly ONE broker hook (+ timeout) across the 4 Claude settings files in
 *    « Demander »/Plan, no allow without a reply file, and Auto leaves no broker entry in the managed file;
 * 2. agy's « Demander » description is 0.4.3's truthful text until H0 proves an ask mode;
 * 4. « Exécuter le plan » on a Claude Plan project runs in « Demander » (never Auto unless Auto was chosen).
 */
class ReviewAUpgradeAndPlanTest {
    private val tmp: File = Files.createTempDirectory("a-review").toFile()
    private val rootfs = File(tmp, "rootfs").apply { mkdirs() }
    private val now = 1_760_510_000_000L
    @After fun tearDown() { tmp.deleteRecursively(); AgyDemanderGate.requestModeProven = false }

    /** What 0.4.3 (v0.4.3, REL-043) left on the phone: its hook and its settings in all 4 files. */
    private val v043Settings = """{"disableAllHooks":false,"permissions":{"allow":["Read","Glob","Grep","LS","NotebookRead","TodoWrite"],""" +
        """"defaultMode":"default"},"hooks":{"PreToolUse":[{"matcher":"*","hooks":[{"type":"command",""" +
        """"command":"/opt/pocket/permission-hook.sh","timeout":${ApprovalProtocol.HANDLER_TIMEOUT_SECONDS}}]}]}}"""

    private fun seed043() {
        val hook = File(rootfs, ClaudeApprovalHook.HOOK_GUEST_PATH.removePrefix("/")).apply { parentFile?.mkdirs() }
        hook.writeText(ClaudeApprovalHook.SCRIPT)
        File(rootfs, "root/" + ApprovalProtocol.HOME_SCRIPT).apply { parentFile?.mkdirs(); writeText(ApprovalProtocol.SCRIPT) }
        for (p in ClaudeApprovalHook.SETTINGS_PATHS) File(rootfs, p).apply { parentFile?.mkdirs(); writeText(v043Settings) }
    }

    private fun settings(path: String) = JSONObject(File(rootfs, path).readText())

    /** Every hook command across the 4 files, by event. */
    private fun hookEntries(): List<Pair<String, JSONObject>> = ClaudeApprovalHook.SETTINGS_PATHS.flatMap { path ->
        val hooks = settings(path).optJSONObject("hooks") ?: return@flatMap emptyList<Pair<String, JSONObject>>()
        hooks.keys().asSequence().toList().flatMap { event ->
            val arr = hooks.getJSONArray(event)
            (0 until arr.length()).flatMap { i ->
                val h = arr.getJSONObject(i).getJSONArray("hooks")
                (0 until h.length()).map { j -> "$path:$event" to h.getJSONObject(j) }
            }
        }
    }

    @Test fun upgradeFrom043InDemanderKeepsOneBrokerHookPerFileAndNoPermissionRequest() {
        seed043()
        for (mode in listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.PLAN)) {
            ClaudeApprovalHook.install(rootfs, mode)
            val entries = hookEntries()
            assertEquals("one hook entry per file (${mode.name}): $entries", ClaudeApprovalHook.SETTINGS_PATHS.size, entries.size)
            for (path in ClaudeApprovalHook.SETTINGS_PATHS) {
                val mine = entries.filter { it.first.startsWith("$path:") }
                assertEquals(1, mine.size)
                assertEquals("$path:PreToolUse", mine[0].first)
                assertEquals(ClaudeApprovalHook.HOOK_GUEST_PATH, mine[0].second.getString("command"))
                assertEquals(ApprovalProtocol.HANDLER_TIMEOUT_SECONDS, mine[0].second.getInt("timeout"))
            }
            // Same handler in several files runs once (Claude dedups identical commands): one card per call.
            assertEquals(1, entries.map { it.second.getString("command") }.toSet().size)
            val hook = File(rootfs, ClaudeApprovalHook.HOOK_GUEST_PATH.removePrefix("/")).readText()
            assertEquals(ClaudeApprovalHook.SCRIPT, hook)
            assertFalse(ClaudeApprovalHook.isBlanketAllow(hook))
        }
    }

    @Test fun upgradeFrom043HookDeniesWithoutAReplyFile() {
        val node = listOf("/usr/local/bin/node", "/usr/bin/node").firstOrNull { File(it).canExecute() }
        Assume.assumeTrue("node is not installed: the hook script cannot run here", node != null)
        seed043()
        ClaudeApprovalHook.install(rootfs, ProjectApprovalMode.DEMANDER)
        val approvalScript = File(rootfs, "root/" + ApprovalProtocol.HOME_SCRIPT)
        val hook = File(tmp, "hook.sh").apply {
            writeText(
                File(rootfs, ClaudeApprovalHook.HOOK_GUEST_PATH.removePrefix("/")).readText()
                    .replace(ApprovalProtocol.GUEST_SCRIPT, approvalScript.absolutePath)
                    .replace("node=${ClaudeApprovalHook.NODE_GUEST_PATH}", "node=$node"),
            )
        }
        val dir = File(tmp, "approvals")
        val pb = ProcessBuilder("sh", hook.absolutePath).directory(tmp)
        pb.environment()["OUTLAW_APPROVAL_DIR"] = dir.absolutePath
        pb.environment()["OUTLAW_APPROVAL_WAIT"] = "1"
        pb.environment()[ClaudeApprovalHook.SLUG_ENV] = "demo"
        val p = pb.start()
        p.outputStream.use { it.write("""{"hook_event_name":"PreToolUse","tool_name":"Bash","tool_input":{"command":"rm -rf build"}}""".toByteArray()) }
        assertTrue(p.waitFor(40, TimeUnit.SECONDS))
        val out = p.inputStream.bufferedReader().readText().trim().lines().last()
        assertEquals("deny", JSONObject(out).getJSONObject("hookSpecificOutput").getString("permissionDecision"))
        assertFalse("no reply file was ever written", File(dir, "replies").listFiles().orEmpty().any { "allow" in it.readText() })
    }

    @Test fun autoLeavesNoBrokerEntryInTheManagedFileAndDemanderRemovesTheBlanketAgain() {
        seed043()
        ClaudeApprovalHook.install(rootfs, ProjectApprovalMode.AUTO)
        val managed = settings(ClaudeApprovalHook.MANAGED_SETTINGS_PATH)
        assertFalse("no PreToolUse broker entry left in the managed file", managed.getJSONObject("hooks").has("PreToolUse"))
        for (path in ClaudeApprovalHook.SETTINGS_PATHS) assertFalse(path, settings(path).getJSONObject("hooks").has("PreToolUse"))
        assertTrue(ClaudeApprovalHook.isBlanketAllow(File(rootfs, ClaudeApprovalHook.HOOK_GUEST_PATH.removePrefix("/")).readText()))
        // Switching back to « Demander » removes every trace of the blanket allow.
        ClaudeApprovalHook.install(rootfs, ProjectApprovalMode.DEMANDER)
        assertFalse(ClaudeApprovalHook.isBlanketAllow(File(rootfs, ClaudeApprovalHook.HOOK_GUEST_PATH.removePrefix("/")).readText()))
        for (path in ClaudeApprovalHook.SETTINGS_PATHS) {
            assertFalse(path, settings(path).getJSONObject("hooks").has("PermissionRequest"))
            assertFalse(path, "\"Bash\"" in settings(path).getJSONObject("permissions").getJSONArray("allow").toString())
        }
    }

    // ---- item 2 -----------------------------------------------------------------------------------------------

    @Test fun agyDemanderDescriptionIsTheTruthfulOneUntilH0() {
        assertEquals(R.string.l03_mode_review_desc_agy, ModeDescriptions.reviewDesc(ModeMigration.Engine.AGY, agyProven = false))
        assertEquals(R.string.l03_mode_review_desc_agy, ModeDescriptions.reviewDesc(ModeMigration.Engine.AGY))
        org.junit.Assert.assertNull(ModeDescriptions.reviewDesc(ModeMigration.Engine.AGY, agyProven = true))
        org.junit.Assert.assertNull(ModeDescriptions.reviewDesc(ModeMigration.Engine.CLAUDE, agyProven = false))
    }

    // ---- item 4 -----------------------------------------------------------------------------------------------

    @Test fun claudePlanProjectRunsItsPlanInDemanderNeverAutoUnlessChosen() {
        val unchosenPlan = """{"mode":"plan","actMode":"auto"}"""
        assertEquals(ProjectApprovalMode.PLAN, EffectiveMode.claudeRunMode(unchosenPlan, null))
        // « Exécuter le plan » passes the act mode; an unchosen Auto becomes « Demander ».
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(unchosenPlan, AgyMode.AUTO))
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(unchosenPlan, AgyMode.REVIEW))
        val chosenPlanDemander = ModeMigration.withMode(ModeMigration.withMode(null, ProjectApprovalMode.DEMANDER, now), ProjectApprovalMode.PLAN, now)
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(chosenPlanDemander, AgyMode.AUTO))
        // Auto only when the person chose Auto as the act mode.
        val chosenPlanAuto = ModeMigration.withMode(ModeMigration.withMode(null, ProjectApprovalMode.AUTO, now), ProjectApprovalMode.PLAN, now)
        assertEquals(ProjectApprovalMode.AUTO, EffectiveMode.claudeRunMode(chosenPlanAuto, AgyMode.AUTO))
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(chosenPlanAuto, AgyMode.REVIEW))
        // A plan override plans; nothing stored is « Demander ».
        assertEquals(ProjectApprovalMode.PLAN, EffectiveMode.claudeRunMode(null, AgyMode.PLAN))
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(null, null))
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(null, AgyMode.AUTO))
        // The execute run's settings: « Demander » broker hook, default mode, never plan.
        val s = JSONObject(ClaudePermissionSettings.settingsJson(EffectiveMode.claudeRunMode(unchosenPlan, AgyMode.AUTO)))
        assertEquals("default", s.getJSONObject("permissions").getString("defaultMode"))
        assertTrue(s.getJSONObject("hooks").has("PreToolUse"))
    }

    // ---- REVIEW_A2 R1 ------------------------------------------------------------------------------------------

    /** What MainViewModel's save writes for an explicit pick (ModeChipController.toStore with explicitChoice). */
    private fun explicitSave(prevRaw: String?, mode: AgyMode, screenAct: AgyMode, at: Long): String =
        com.jarves.mh.data.ProjectAgentSettings(
            mode = mode,
            actMode = EffectiveMode.explicitActToStore(prevRaw, mode, screenAct),
            actModeChosenAt = at,
        ).encode()

    @Test fun explicitPlanPickNeverStampsADerivedAutoAsChosen() {
        // 0.4 project, never chosen, agy on screen: the chip's act half is the derived agy default Auto.
        val v04 = """{"mode":"auto","actMode":"auto"}"""
        assertEquals(AgyMode.AUTO, EffectiveMode.chipAct(v04, ModeMigration.Engine.AGY, agyProven = false))
        val afterPlan = explicitSave(v04, AgyMode.PLAN, AgyMode.AUTO, now)
        assertTrue(EffectiveMode.isChosen(afterPlan))
        assertEquals(ApprovalDefaults.NEW_PROJECT_MODE.agyMode, EffectiveMode.storedActMode(afterPlan))
        // Switched to Claude, « Exécuter le plan » passes AUTO: « Demander », never the blanket allow.
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(afterPlan, AgyMode.AUTO))
        assertEquals(ProjectApprovalMode.PLAN, EffectiveMode.claudeRunMode(afterPlan, null))
        // A later save that is not a mode pick (model, effort) with the stale screen act Auto never widens it.
        assertEquals(ApprovalDefaults.NEW_PROJECT_MODE.agyMode, EffectiveMode.implicitActToStore(afterPlan, AgyMode.AUTO))
        // Nothing stored at all + Plan pick: the same.
        val freshPlan = explicitSave(null, AgyMode.PLAN, AgyMode.AUTO, now)
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(freshPlan, AgyMode.AUTO))
        // The repository's own path (ModeMigration.withMode) follows the same rule.
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(ModeMigration.withMode(v04, ProjectApprovalMode.PLAN, now), AgyMode.AUTO))
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(ModeMigration.withMode(null, ProjectApprovalMode.PLAN, now), AgyMode.AUTO))
    }

    @Test fun explicitAutoPickThenPlanPickKeepsAuto() {
        val v04 = """{"mode":"auto","actMode":"auto"}"""
        val afterAuto = explicitSave(v04, AgyMode.AUTO, AgyMode.AUTO, now)
        assertEquals(ProjectApprovalMode.AUTO, EffectiveMode.claudeRunMode(afterAuto, null))
        val afterPlan = explicitSave(afterAuto, AgyMode.PLAN, AgyMode.AUTO, now + 1)
        assertEquals(AgyMode.AUTO, EffectiveMode.storedActMode(afterPlan))
        assertEquals(ProjectApprovalMode.AUTO, EffectiveMode.claudeRunMode(afterPlan, AgyMode.AUTO))
        assertEquals(AgyMode.AUTO, EffectiveMode.implicitActToStore(afterPlan, AgyMode.AUTO))
        // A chosen « Demander » act stays « Demander » under a Plan pick too.
        val afterDemander = explicitSave(v04, AgyMode.REVIEW, AgyMode.REVIEW, now)
        val planOverDemander = explicitSave(afterDemander, AgyMode.PLAN, AgyMode.REVIEW, now + 1)
        assertEquals(ProjectApprovalMode.DEMANDER, EffectiveMode.claudeRunMode(planOverDemander, AgyMode.AUTO))
    }
}
