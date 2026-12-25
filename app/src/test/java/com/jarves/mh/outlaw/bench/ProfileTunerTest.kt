package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.TaskKind
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileTunerTest {
    private val kit = BenchTestKit()
    private val log = LearnedLog(File(kit.store.dir, "learned.json"))
    private val tuner = ProfileTuner(kit.runner(), kit.profiles, log)

    @After fun cleanUp() = kit.close()

    @Test fun keptChangeBecomesVersionNPlusOneAndRollsBackInOneTap() = runBlocking {
        val base = kit.generic
        assertEquals(1, base.version)
        var shown: TuningDecision? = null
        val (outcome, entry) = tuner.round(base, kit.agent(), replay = true, validate = { shown = it; true })
        assertEquals(TuningOutcome.KEPT, outcome)
        val decision = requireNotNull(shown)
        assertEquals(ProfileTuner.PROMPT_VERIFY, decision.proposal.change)
        assertEquals(setOf("cli-flag", "refactor-long"), decision.proposal.evidence.toSet())
        assertEquals(2, entry!!.toVersion)
        assertTrue("held-out rose", entry.candHeldOut > entry.baseHeldOut)
        assertTrue(entry.candPassed > entry.basePassed)

        val now = kit.generic
        assertEquals(2, now.version)
        assertTrue(now.systemPrompt.contains(ProfileTuner.PROMPT_VERIFY.line))
        assertEquals(listOf(1, 2), kit.profiles.history("generic").map { it.version })
        assertTrue("score saved for both versions", kit.store.fileFor("generic", 1).isFile && kit.store.fileFor("generic", 2).isFile)
        val curve = kit.store.curve("generic")
        assertEquals(listOf(1, 2), curve.map { it.version })
        assertTrue(curve[1].rate > curve[0].rate)

        assertTrue(tuner.rollback("generic", 1))
        assertEquals(1, kit.generic.version)
        assertEquals(listOf(TuningOutcome.KEPT, TuningOutcome.ROLLBACK), log.forProfile("generic").map { it.outcome })
        assertFalse(tuner.rollback("generic", 9))
    }

    @Test fun nothingIsKeptWithoutThePersonsValidation() = runBlocking {
        val (outcome, _) = tuner.round(kit.generic, kit.agent(), replay = true, validate = { false })
        assertEquals(TuningOutcome.REJECTED_BY_USER, outcome)
        assertEquals(1, kit.generic.version)
        assertEquals(listOf(1), kit.profiles.history("generic").map { it.version })
    }

    @Test fun aChangeThatLosesAHeldOutTaskIsRejectedEvenIfTrainingRises() = runBlocking {
        val recs = kit.recordings().toMutableMap()
        val mc = recs.getValue("merge-conflict")
        // With the tuned line, the recorded model now "resolves" the conflict by taking the retries side only.
        val broken = ReplayProvider.Variant(
            "regress", listOf(ProfileTuner.PROMPT_VERIFY.line),
            listOf(ReplayProvider.Turn("", listOf(ReplayProvider.Call("write_file",
                org.json.JSONObject().put("file_path", "settings.py").put("content", "BASE_URL = 1\nTIMEOUT_SECONDS = 10\nRETRIES = 3\n").toString())), null, null),
                ReplayProvider.Turn("Résolu.", emptyList(), null, null)),
        )
        recs["merge-conflict"] = mc.copy(variants = listOf(broken) + mc.variants)
        var asked = false
        val (outcome, entry) = tuner.round(kit.generic, kit.agent(recs), replay = true, validate = { asked = true; true })
        assertEquals(TuningOutcome.REJECTED_SCORE, outcome)
        assertFalse("the person is never asked about a change the bench rejected", asked)
        assertTrue("training and the overall count rose", entry!!.candPassed > entry.basePassed)
        assertTrue(entry.candHeldOut <= entry.baseHeldOut)
        assertEquals(1, kit.generic.version)
        // The same change is not proposed again for this version.
        val again = tuner.round(kit.generic, kit.agent(recs), replay = true, validate = { true })
        assertTrue(again.first != TuningOutcome.KEPT)
        assertTrue(log.forProfile("generic").count { it.label == ProfileTuner.PROMPT_VERIFY.label } == 1)
    }

    @Test fun incompleteRunsNeverDecide() = runBlocking {
        val capped = ProfileTuner(kit.runner(capMb = 1e-9), kit.profiles, log)
        val ok = BenchConditions(optedIn = true, onWifi = true, charging = true)
        val (outcome, _) = capped.round(kit.generic, kit.agent(), replay = false, validate = { true }, conditions = ok)
        assertTrue(outcome == TuningOutcome.INCOMPLETE || outcome == TuningOutcome.NOTHING_TO_TRY)
        assertEquals(1, kit.generic.version)
    }

    private fun result(id: String, end: RunEnd = RunEnd.DONE, calls: List<ToolCall> = emptyList(), errors: List<String> = emptyList(), out: String = "FAIL") =
        TaskResult(id, BenchTasks.byId(id)!!.slice, TaskStatus.FAILED, 1, out, 1, 1, 0.01, end, "", calls, errors)

    private fun report(vararg r: TaskResult) = BenchReport("generic", 1, BenchSlice.ALL, BenchTasks.BENCH_HASH, 0, 0, r.toList(), true)

    @Test fun proposalsFollowTheFailures() {
        val g = kit.generic
        val edits = result("rename-symbol", errors = listOf("edit_file: not found", "edit_file: appears 2 times"), calls = listOf(ToolCall("1", "shell", "{}")))
        assertEquals(TuningChange.Edit(EditStyle.STR_REPLACE), tuner.propose(g, report(edits))!!.change)
        val steps = result("kt-failing-test", end = RunEnd.STEP_LIMIT, calls = listOf(ToolCall("1", "shell", "{}")))
        val th = tuner.propose(g, report(steps))!!.change as TuningChange.Thinking
        assertEquals(TaskKind.DEBUG, th.kind)
        assertEquals("low", th.setting.effort)
        val testEdit = result("kt-failing-test", calls = listOf(ToolCall("1", "edit_file", """{"file_path":"test/TemperatureTest.kt"}""")))
        assertTrue(tuner.candidates(g, report(testEdit)).any { it.change == ProfileTuner.PROMPT_NO_TEST_EDIT })
        val cite = result("grep-explain", out = "FAIL: the answer does not point at line 13")
        assertEquals(ProfileTuner.PROMPT_CITE, tuner.propose(g, report(cite))!!.change)
        // Held-out failures never feed proposals (they only judge).
        assertNull(tuner.propose(g.copy(cache = CacheStrategy.IMPLICIT), report(result("merge-conflict"))))
        // Untried filter.
        assertNull(tuner.propose(g.copy(cache = CacheStrategy.IMPLICIT), report(cite), tried = setOf(ProfileTuner.PROMPT_CITE.label)))
        // Cache comes last (data saving only).
        assertEquals(TuningChange.Cache(CacheStrategy.IMPLICIT), tuner.candidates(g, report(cite)).last().change)
    }

    @Test fun keepRuleIsStrict() {
        fun rep(vararg pass: Pair<String, Boolean>, mb: Double = 1.0) = BenchReport("generic", 1, BenchSlice.ALL, BenchTasks.BENCH_HASH, 0, 0,
            pass.map { (id, ok) -> TaskResult(id, BenchTasks.byId(id)!!.slice, if (ok) TaskStatus.PASSED else TaskStatus.FAILED, 0, "", 0, 0, mb / pass.size, RunEnd.DONE, "") }, true)
        val base = rep("cli-flag" to false, "merge-conflict" to true, "edit-config" to true)
        assertTrue(ProfileTuner.keeps(base, rep("cli-flag" to true, "merge-conflict" to true, "edit-config" to true)))
        assertFalse("tie", ProfileTuner.keeps(base, rep("cli-flag" to false, "merge-conflict" to true, "edit-config" to true)))
        assertFalse("held-out lost", ProfileTuner.keeps(base, rep("cli-flag" to true, "merge-conflict" to false, "edit-config" to true)))
        assertTrue("same passes, 20 % less data", ProfileTuner.keeps(base, rep("cli-flag" to false, "merge-conflict" to true, "edit-config" to true, mb = 0.8)))
    }
}
