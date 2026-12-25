package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The run the app performs ([ModeMigration.planShared]) and Claude's reading of stored settings
 * ([ModeMigration.claudeMode]): agent kind is app-wide, so one settings JSON serves both engines.
 */
class DemanderSharedTest {
    private val tmp: File = Files.createTempDirectory("a-shared").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val now = 1_760_500_000_000L
    private val v042Auto = """{"mode":"auto","actMode":"auto"}"""
    private val v042Review = """{"mode":"review","actMode":"review"}"""
    private fun p(id: String, raw: String?) = ModeMigration.Project(id, id, ModeMigration.Engine.CLAUDE, raw)

    @Test fun claudeReadsUnchosenAutoAsDemander() {
        assertEquals(ProjectApprovalMode.DEMANDER, ModeMigration.claudeMode(null))
        assertEquals(ProjectApprovalMode.DEMANDER, ModeMigration.claudeMode(""))
        assertEquals(ProjectApprovalMode.DEMANDER, ModeMigration.claudeMode("{not json"))
        assertEquals(ProjectApprovalMode.DEMANDER, ModeMigration.claudeMode(v042Auto))
        assertEquals(ProjectApprovalMode.DEMANDER, ModeMigration.claudeMode(v042Review))
        assertEquals(ProjectApprovalMode.PLAN, ModeMigration.claudeMode("""{"mode":"plan"}"""))
        val chosenAuto = ModeMigration.withMode(v042Auto, ProjectApprovalMode.AUTO, now)
        assertEquals(ProjectApprovalMode.AUTO, ModeMigration.claudeMode(chosenAuto))
        // The blanket-allow hook follows: only an explicit Auto gets it.
        assertTrue(ClaudePermissionSettings.hookScript(ModeMigration.claudeMode(v042Auto)).contains("outlaw/approval-hook.sh"))
        assertFalse(ClaudePermissionSettings.hookScript(ModeMigration.claudeMode(chosenAuto)).contains("outlaw/approval-hook.sh"))
    }

    @Test fun agyNotProvenWritesNothingListsForClaudeAndRunsOnce() {
        val store = ModeMigrationStore(File(tmp, "m.json"))
        val projects = listOf(p("a", v042Auto), p("b", null), p("c", v042Review))
        val r = ModeMigration.planShared(projects, now, agyProven = false, alreadyCovered = store.covered())
        assertTrue("agy keeps its stored mode", r.writes.isEmpty())
        assertEquals(listOf("a", "b"), r.moved.map { it.id })
        assertTrue(r.agyKept)
        assertFalse(r.agyCovered)
        store.record(r, now)
        assertEquals(setOf(ModeMigration.Engine.CLAUDE), store.covered())
        assertTrue(store.notice()!!.agyKept)
        // Second start: nothing listed again.
        val again = ModeMigration.planShared(projects, now + 1, agyProven = false, alreadyCovered = store.covered())
        assertTrue(again.moved.isEmpty() && again.writes.isEmpty() && !again.agyKept)
    }

    @Test fun h0FlipMovesStillUnchosenProjectsAndSkipsRestoredOnes() {
        val store = ModeMigrationStore(File(tmp, "m.json"))
        val first = ModeMigration.planShared(listOf(p("a", v042Auto), p("b", v042Auto)), now, false, store.covered())
        store.record(first, now)
        // « Remettre Auto » on b: explicit choice.
        val bAuto = ModeMigration.withMode(v042Auto, ProjectApprovalMode.AUTO, now + 1)
        store.drop("b")
        val second = ModeMigration.planShared(listOf(p("a", v042Auto), p("b", bAuto)), now + 2, agyProven = true, alreadyCovered = store.covered())
        assertEquals(listOf("a"), second.moved.map { it.id })
        assertEquals(setOf("a"), second.writes.keys)
        val a = JSONObject(second.writes.getValue("a"))
        assertEquals(ProjectApprovalMode.DEMANDER.agyMode.key, a.getString("mode"))
        assertEquals(now + 2, a.getLong(ModeMigration.CHOSEN_AT))
        assertTrue(second.agyCovered)
        store.record(second, now + 2)
        assertEquals(setOf(ModeMigration.Engine.CLAUDE, ModeMigration.Engine.AGY), store.covered())
        val third = ModeMigration.planShared(listOf(p("a", second.writes["a"]), p("n", null)), now + 3, true, store.covered())
        assertTrue(third.moved.isEmpty() && third.writes.isEmpty())
    }

    @Test fun firstInstallWithNoProjectsShowsNoNotice() {
        val store = ModeMigrationStore(File(tmp, "m.json"))
        val r = ModeMigration.planShared(emptyList(), now, false, store.covered())
        store.record(r, now)
        assertEquals(null, store.notice())
        assertEquals(setOf(ModeMigration.Engine.CLAUDE), store.covered())
    }
}
