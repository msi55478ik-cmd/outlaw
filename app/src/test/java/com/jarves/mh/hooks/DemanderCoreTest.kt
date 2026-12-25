package com.jarves.mh.hooks

import com.jarves.mh.harness.AgyMode
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane A scope addition — the « Demander » safety core (ADR 0020 §9, WORK_BREAKDOWN §6.0 fixtures a–e):
 * no blanket allow outside Auto (Claude), the migration runs once, « Remettre Auto » restores and sets actModeChosenAt.
 */
class DemanderCoreTest {
    private val tmp: File = Files.createTempDirectory("a-demander").toFile()
    @After fun tearDown() { tmp.deleteRecursively(); AgyDemanderGate.requestModeProven = false }

    // ---- Claude per-mode settings -------------------------------------------------------------------------

    @Test fun blanketAllowOnlyInAuto() {
        val auto = JSONObject(ClaudePermissionSettings.settingsJson(ProjectApprovalMode.AUTO))
        assertTrue("Bash" in auto.getJSONObject("permissions").getJSONArray("allow").toString())
        assertTrue("\"behavior\":\"allow\"" in ClaudePermissionSettings.hookScript(ProjectApprovalMode.AUTO))
        assertFalse("Auto carries no broker entry", auto.getJSONObject("hooks").has("PreToolUse"))
        for (m in listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.PLAN)) {
            val s = JSONObject(ClaudePermissionSettings.settingsJson(m))
            val allow = s.getJSONObject("permissions").getJSONArray("allow")
            assertEquals(m.name, ClaudePermissionSettings.READ_ONLY_RULES, (0 until allow.length()).map { allow.getString(it) })
            val hooks = s.getJSONObject("hooks")
            assertFalse("one hook event only: no PermissionRequest double card in ${m.name}", hooks.has("PermissionRequest"))
            val entries = hooks.getJSONArray("PreToolUse")
            assertEquals(1, entries.length())
            val h = entries.getJSONObject(0).getJSONArray("hooks")
            assertEquals(1, h.length())
            assertEquals(ApprovalProtocol.HANDLER_TIMEOUT_SECONDS, h.getJSONObject(0).getInt("timeout"))
            // REVIEW_A item 1: the 0.4.3 broker hook itself (read-only pass, « Toujours autoriser », deny on no answer),
            // exercised end to end by ClaudeApprovalHookTest.
            val script = ClaudePermissionSettings.hookScript(m)
            assertEquals(ClaudeApprovalHook.SCRIPT, script)
            assertFalse("no unconditional allow in ${m.name}", ClaudeApprovalHook.isBlanketAllow(script))
        }
        assertEquals("plan", JSONObject(ClaudePermissionSettings.settingsJson(ProjectApprovalMode.PLAN)).getJSONObject("permissions").getString("defaultMode"))
        assertEquals("default", JSONObject(ClaudePermissionSettings.settingsJson(ProjectApprovalMode.DEMANDER)).getJSONObject("permissions").getString("defaultMode"))
    }

    // ---- Default + fallback -------------------------------------------------------------------------------

    @Test fun defaultIsDemanderAndAgyIsGated() {
        assertEquals(ProjectApprovalMode.DEMANDER, ApprovalDefaults.NEW_PROJECT_MODE)
        AgyDemanderGate.requestModeProven = false
        assertEquals(AgyMode.AUTO, AgyDemanderGate.agyDefault())
        AgyDemanderGate.requestModeProven = true
        assertEquals(AgyMode.REVIEW, AgyDemanderGate.agyDefault())
    }

    // ---- Migration fixtures a–e ---------------------------------------------------------------------------

    private val now = 1_760_600_000_000L
    private val v042Auto = """{"model":"gemini-3-flash","effort":"","mode":"auto","actMode":"auto","verify":true,"verifyCmd":"","autoReview":false}"""

    private fun p(id: String, engine: ModeMigration.Engine, raw: String?) = ModeMigration.Project(id, id, engine, raw)

    @Test fun fixturesAtoE() {
        AgyDemanderGate.requestModeProven = true
        val projects = listOf(
            p("a", ModeMigration.Engine.AGY, v042Auto), // (a) exact 0.4.2 encode() with actMode auto
            p("b", ModeMigration.Engine.CLAUDE, null), // (b) no settings file
            p("b2", ModeMigration.Engine.AGY, """{"mode":"auto","actMode":"auto"}"""), // (b2) 0.5.0 Auto, no chosenAt
            p("c", ModeMigration.Engine.AGY, """{"mode":"auto","actMode":"auto","actModeChosenAt":5}"""), // (c) explicit Auto
            p("r", ModeMigration.Engine.AGY, """{"mode":"review"}"""), // already asking
            p("o", ModeMigration.Engine.OTHER, null), // OpenCode/dsh: no approval routing, untouched
        )
        val r = ModeMigration.plan(projects, now, agyProven = true, alreadyCovered = emptySet())
        assertEquals(listOf("a", "b", "b2"), r.moved.map { it.id })
        for (id in listOf("a", "b", "b2")) {
            val j = JSONObject(r.writes.getValue(id))
            assertEquals("review", j.getString("mode"))
            assertEquals(now, j.getLong("actModeChosenAt"))
        }
        assertEquals("gemini-3-flash", JSONObject(r.writes.getValue("a")).getString("model"))
        assertFalse(r.agyKept)
    }

    @Test fun fixtureE_agyNotProvenKeepsAgyAndSaysSo() {
        val projects = listOf(p("a", ModeMigration.Engine.AGY, v042Auto), p("b", ModeMigration.Engine.CLAUDE, null))
        val r = ModeMigration.plan(projects, now, agyProven = false, alreadyCovered = emptySet())
        assertEquals(listOf("b"), r.moved.map { it.id })
        assertTrue(r.agyKept)
        assertFalse("a" in r.writes)
    }

    @Test fun fixtureD_noticeOnceSurvivesProcessDeathAndRestoreAuto() {
        val store = ModeMigrationStore(File(tmp, "approval-mode/migration.json"))
        val r = ModeMigration.plan(listOf(p("a", ModeMigration.Engine.CLAUDE, null), p("b", ModeMigration.Engine.CLAUDE, v042Auto)), now, agyProven = false, alreadyCovered = store.covered())
        store.record(r, now)
        // Process death: a fresh store on the same file sees the same notice.
        val again = ModeMigrationStore(File(tmp, "approval-mode/migration.json"))
        assertEquals(listOf("a", "b"), again.notice()!!.moved.map { it.id })
        // Runs once: covered engines are skipped and the moved projects carry actModeChosenAt anyway.
        val second = ModeMigration.plan(listOf(p("a", ModeMigration.Engine.CLAUDE, r.writes["a"]), p("n", ModeMigration.Engine.CLAUDE, null)), now + 1, false, again.covered())
        assertTrue(second.moved.isEmpty())
        assertTrue(r.writes.values.none { ModeMigration.needsMove(it) })
        // « Remettre Auto » restores Auto as an explicit choice and drops the project from the notice.
        val restored = ModeMigration.withMode(r.writes["a"], ProjectApprovalMode.AUTO, now + 2)
        assertEquals("auto", JSONObject(restored).getString("mode"))
        assertEquals(now + 2, JSONObject(restored).getLong("actModeChosenAt"))
        assertFalse(ModeMigration.needsMove(restored))
        again.drop("a")
        assertEquals(listOf("b"), again.notice()!!.moved.map { it.id })
        again.dismiss()
        assertNull(again.notice())
        assertNull(ModeMigrationStore(File(tmp, "approval-mode/migration.json")).notice())
    }

    @Test fun agyIsMigratedLaterWhenH0Flips() {
        val store = ModeMigrationStore(File(tmp, "m.json"))
        val first = ModeMigration.plan(listOf(p("a", ModeMigration.Engine.AGY, v042Auto)), now, agyProven = false, alreadyCovered = store.covered())
        store.record(first, now)
        assertEquals(setOf(ModeMigration.Engine.CLAUDE), store.covered())
        val later = ModeMigration.plan(listOf(p("a", ModeMigration.Engine.AGY, v042Auto)), now + 1, agyProven = true, alreadyCovered = store.covered())
        assertEquals(listOf("a"), later.moved.map { it.id })
        store.record(later, now + 1)
        assertEquals(setOf(ModeMigration.Engine.CLAUDE, ModeMigration.Engine.AGY), store.covered())
    }
}
