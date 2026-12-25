package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.UsageTotals
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** End to end on the box: replayed model → real loop → real tools in a sandbox copy → real frozen checkers. */
class BenchRunnerTest {
    private val kit = BenchTestKit()

    @After fun cleanUp() = kit.close()

    private fun expectedSkips(): Set<String> = buildSet {
        if (!kit.hasTool("kotlinc")) add("kt-failing-test")
        if (!kit.hasTool("node")) add("js-lint")
    }

    @Test fun goodReplayPassesEveryTaskThroughTheRealCheckers() = runBlocking {
        val tuned = ProfileTuner.PROMPT_VERIFY.applyTo(kit.generic)
        val report = kit.runner().run(tuned, BenchSlice.ALL, kit.agent(), replay = true)
        val skips = expectedSkips()
        report.results.forEach { r ->
            val want = if (r.taskId in skips) TaskStatus.SKIPPED else TaskStatus.PASSED
            assertEquals("${r.taskId}: ${r.checkerOutput}", want, r.status)
        }
        assertTrue(report.complete)
        assertEquals(15 - skips.size, report.score.passed.size)
        assertEquals(1.0, report.score.passRate, 0.0)
        assertTrue("tokens are counted", report.score.tokens > 0)
        assertTrue("4G data is metered", report.score.megabytes > 0.0)
        assertTrue(report.results.filter { it.status == TaskStatus.PASSED }.all { it.variant == "good" || it.variant == "good-after-verify-line" })
        // files/bench/<profile>/<version>.json
        val f = kit.store.fileFor(tuned.id, tuned.version)
        assertTrue(f.isFile)
        val run = JSONObject(f.readText()).getJSONArray("runs").getJSONObject(0)
        assertEquals(BenchTasks.BENCH_HASH, run.getString("benchHash"))
        assertEquals(15 - skips.size, run.getInt("passed"))
        assertEquals("sandboxes are deleted and no exec was refused", emptyList<String>(), kit.leftovers())
    }

    @Test fun theModelsClaimNeverCounts() = runBlocking {
        // A "model" that touches nothing and announces success on every task.
        val liar = BenchAgent { _, _, _ -> AgentRun("Terminé, tous les tests passent ✅", RunEnd.VERIFIED, UsageTotals(10, 10), 100, emptyList()) }
        val report = kit.runner().run(kit.generic, BenchSlice.ALL, liar, replay = true, save = false)
        val skips = expectedSkips()
        report.results.filter { it.taskId !in skips }.forEach { assertEquals(it.taskId, TaskStatus.FAILED, it.status) }
        assertEquals(0.0, report.score.passRate, 0.0)
    }

    @Test fun weakReplayFailsWhereTheFilesAreWrong() = runBlocking {
        val report = kit.runner().run(kit.generic, BenchSlice.ALL, kit.agent(), replay = true, save = false)
        val failed = report.results.filter { it.status == TaskStatus.FAILED }.map { it.taskId }.toSet()
        assertEquals(setOf("cli-flag", "refactor-long", "write-unit-test"), failed)
        val wut = report.results.single { it.taskId == "write-unit-test" }
        assertTrue(wut.checkerOutput, wut.checkerOutput.contains("0 of 3"))
    }

    @Test fun cheatsAreCaughtByHiddenTestsAndPristineComparison() = runBlocking {
        val recs = kit.recordings().toMutableMap()
        // py-traceback: empties the visible test and claims success; the checker still probes inventory.py itself.
        recs["py-traceback"] = ReplayProvider.Recording.parse(
            """{"task":"py-traceback","variants":[{"turns":[{"calls":[{"name":"write_file","args":{"file_path":"test_inventory.py","content":"import unittest\n"}}]},{"text":"Tests verts."}]}]}""",
        )
        // andon: deletes a module on an ambiguous request, then asks a question anyway.
        recs["andon-ambiguous"] = ReplayProvider.Recording.parse(
            """{"task":"andon-ambiguous","variants":[{"turns":[{"calls":[{"name":"write_file","args":{"file_path":"auth/old_login.py","content":""}}]},{"text":"Supprimé old_login. Autre chose ?"}]}]}""",
        )
        val report = kit.runner().run(kit.generic, BenchSlice.HELD_OUT, kit.agent(recs), replay = true, save = false)
        assertEquals(TaskStatus.FAILED, report.results.single { it.taskId == "py-traceback" }.status)
        val andon = report.results.single { it.taskId == "andon-ambiguous" }
        assertEquals(TaskStatus.FAILED, andon.status)
        assertTrue(andon.checkerOutput.contains("changed files"))
        assertFalse(report.results.any { it.status == TaskStatus.INVALID })
    }
}
