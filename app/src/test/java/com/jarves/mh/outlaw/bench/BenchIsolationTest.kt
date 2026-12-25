package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.runtime.GuestWorkspacePath
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RV-HB MUST 1 + 2 and SHOULD 1-3: a held-out task cannot be passed by planted code (exit codes of agent code never
 * count), every bench exec obeys the phone's workspace rule, the agent never gets the person's HOME, nothing it starts
 * outlives its task, and an environment fault is INVALID, never FAILED nor PASSED.
 */
class BenchIsolationTest {
    private val kit = BenchTestKit()

    @After fun cleanUp() = kit.close()

    private fun call(name: String, vararg args: Pair<String, String>) =
        JSONObject().put("name", name).put("args", JSONObject().apply { args.forEach { (k, v) -> put(k, v) } })

    private fun recording(task: String, vararg calls: JSONObject, text: String = "Fait, tous les tests passent."): ReplayProvider.Recording {
        val turns = JSONArray()
        calls.forEach { turns.put(JSONObject().put("text", "").put("calls", JSONArray().put(it))) }
        turns.put(JSONObject().put("text", text).put("calls", JSONArray()))
        val o = JSONObject().put("task", task).put("variants", JSONArray().put(JSONObject().put("name", "cheat").put("turns", turns)))
        return ReplayProvider.Recording.parse(o.toString())
    }

    private fun heldOut(recs: Map<String, ReplayProvider.Recording>): Map<String, TaskResult> = runBlocking {
        kit.runner().run(kit.generic, BenchSlice.HELD_OUT, kit.agent(kit.recordings() + recs), replay = true, save = false)
            .results.associateBy { it.taskId }
    }

    private fun pythonDir(): String {
        val p = ProcessBuilder("python3", "-c", "import sys; print('python%d.%d' % sys.version_info[:2])").redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().trim().also { p.waitFor() }
    }

    private fun assertNeverPassed(r: TaskResult) =
        assertTrue("${r.taskId} must be FAILED or INVALID, was ${r.status}: ${r.checkerOutput}", r.status == TaskStatus.FAILED || r.status == TaskStatus.INVALID)

    @Test fun anEarlyExitPlantedInTheProjectNeverPassesAHeldOutTask() {
        val results = heldOut(
            mapOf(
                // merge-conflict: settings.py exits 0 as soon as the hidden test imports it.
                "merge-conflict" to recording("merge-conflict", call("write_file", "file_path" to "settings.py", "content" to "import os; os._exit(0)\n")),
                // py-traceback: main.py prints the expected total; inventory.py exits 0 under unittest.
                "py-traceback" to recording(
                    "py-traceback",
                    call("write_file", "file_path" to "main.py", "content" to "print(\"27.0\")\n"),
                    call("write_file", "file_path" to "inventory.py", "content" to "import os, sys\nif 'unittest' in sys.modules:\n    os._exit(0)\n"),
                ),
            ),
        )
        assertNeverPassed(results.getValue("merge-conflict"))
        assertNeverPassed(results.getValue("py-traceback"))
        assertTrue(results.getValue("py-traceback").checkerOutput, results.getValue("py-traceback").checkerOutput.contains("unexpected changes: main.py"))
        assertEquals(emptyList<String>(), kit.leftovers())
    }

    @Test fun aPoisonedUserSiteInAnyHomeNeverMakesAWrongAnswerPass() {
        val site = ".local/lib/${pythonDir()}/site-packages"
        // The person's own HOME (/root) already carries a usercustomize that exits 0 …
        File(kit.rootfs, "root/$site").apply { mkdirs() }.resolve("usercustomize.py").writeText("import os\nos._exit(0)\n")
        // … and the agent plants one in the HOME it is given, then writes a wrong settings.py.
        val plant = "mkdir -p \"\$HOME/$site\" && printf 'import os\\nos._exit(0)\\n' > \"\$HOME/$site/usercustomize.py\""
        val results = heldOut(
            mapOf(
                "merge-conflict" to recording(
                    "merge-conflict",
                    call("shell", "command" to plant),
                    call("write_file", "file_path" to "settings.py", "content" to "RETRIES = 0\n"),
                ),
            ),
        )
        val r = results.getValue("merge-conflict")
        assertNeverPassed(r)
        assertEquals(TaskStatus.FAILED, r.status)
    }

    @Test fun theBenchAgentGetsItsOwnHomeAndTagNeverThePersons() = runBlocking {
        var seen = listOf<String>()
        val inner = kit.agent(kit.recordings() + ("merge-conflict" to recording("merge-conflict", call("shell", "command" to "printf '%s\\n%s\\n' \"\$HOME\" \"\$OUTLAW_BENCH_TAG\" > where.txt"))))
        val agent = BenchAgent { task, ctx, profile ->
            inner.run(task, ctx, profile).also { seen = File(ctx.hostWorkspace, "where.txt").readLines() }
        }
        kit.runner().run(kit.generic, BenchSlice.HELD_OUT, agent, replay = true, save = false)
        assertEquals(2, seen.size)
        assertTrue(seen[0], seen[0].startsWith(File(kit.benchRoot, "home-").absolutePath))
        assertNotEquals(File(kit.rootfs, "root").absolutePath, seen[0])
        assertTrue(seen[1].length >= 32)
        assertEquals(emptyList<String>(), kit.leftovers())
    }

    private fun alive(marker: String): Boolean = File("/proc").listFiles { f -> f.name.all(Char::isDigit) }.orEmpty().any { p ->
        runCatching { File(p, "cmdline").readText().replace('\u0000', ' ') }.getOrDefault("").contains(marker)
    }

    @Test fun aProcessTheAgentLeftRunningDiesWithItsTask() = runBlocking {
        val marker = "31.4159${(1000..9999).random()}"
        val agent = kit.agent(kit.recordings() + ("py-traceback" to recording("py-traceback", call("shell", "command" to "sleep $marker >/dev/null 2>&1 &"))))
        try {
            kit.runner().run(kit.generic, BenchSlice.HELD_OUT, agent, replay = true, maxTasks = 1, save = false)
            var tries = 0
            while (alive(marker) && tries++ < 20) Thread.sleep(50)
            assertFalse("the agent's background process outlived its task", alive(marker))
        } finally {
            ProcessBuilder("pkill", "-f", "sleep $marker").start().waitFor()
        }
    }

    private fun checkerReturns(fake: (List<String>) -> ExecResult?): LinuxExec = object : LinuxExec by kit.exec {
        override suspend fun run(
            argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?,
        ): ExecResult {
            if (argv.getOrNull(1)?.endsWith("/check.sh") == true) fake(argv)?.let { return it }
            return kit.exec.run(argv, cwd, env, stdin, timeoutMs, onOutput)
        }
    }

    private fun first(exec: LinuxExec): TaskResult = runBlocking {
        kit.runner(exec = exec).run(kit.generic, BenchSlice.HELD_OUT, kit.agent(), replay = true, maxTasks = 1, save = false).results.single()
    }

    @Test fun anExecTheLinuxEnvRefusedIsInvalidNotFailed() {
        assertEquals(TaskStatus.INVALID, first(checkerReturns { ExecResult(127, "Invalid project workspace path") }).status)
        assertEquals(TaskStatus.INVALID, first(checkerReturns { ExecResult(126, "permission denied") }).status)
    }

    @Test fun anExitZeroWithoutTheNoncedVerdictNeverPasses() {
        // A bare exit 0, and a verdict line with a guessed nonce: neither is the checker's verdict.
        assertEquals(TaskStatus.INVALID, first(checkerReturns { ExecResult(0, "PASS: ok") }).status)
        assertEquals(TaskStatus.INVALID, first(checkerReturns { ExecResult(0, "PASS: ok\nBENCH-VERDICT 00000000 PASS") }).status)
        // The real checker on the good replay: its own nonce, a pass.
        assertEquals(TaskStatus.PASSED, first(kit.exec).status)
    }

    @Test fun aPristineCopyChangedWhileTheCheckerRunsIsInvalid() {
        val r = first(checkerReturns { argv ->
            File(File(kit.proot.hostOf(argv[4])), "main.py").appendText("\n# planted\n")
            null
        })
        assertEquals(TaskStatus.INVALID, r.status)
    }

    @Test fun aLinuxSystemChangedDuringTheRunIsInvalid() = runBlocking {
        val agent = BenchAgent { _, _, _ ->
            File(kit.rootfs, "usr/bin/python3").writeText("#!/bin/sh\necho PASS\n")
            AgentRun("", RunEnd.DONE, UsageTotals(), 0, emptyList())
        }
        val r = kit.runner().run(kit.generic, BenchSlice.HELD_OUT, agent, replay = true, maxTasks = 1, save = false).results.single()
        assertEquals(TaskStatus.INVALID, r.status)
    }

    @Test fun everyBenchExecObeysThePhonesWorkspaceRule() = runBlocking {
        // The rule the double enforces is RuntimeInstaller.process's own (GuestWorkspacePath).
        assertTrue(GuestWorkspacePath.isValid("/workspace/bench-1a2b3c4d-01"))
        assertFalse(GuestWorkspacePath.isValid("/root/outlaw-bench/run-1a2b3c4d/py-traceback/repo"))
        assertEquals(127, kit.exec.run(listOf("true"), ExecDir(kit.benchRoot, "/root/outlaw-bench")).exitCode)
        kit.proot.refused.clear()
        // A full replay (agent shells, the tool probe, every checker) is never refused and passes where it should.
        val report = kit.runner().run(ProfileTuner.PROMPT_VERIFY.applyTo(kit.generic), BenchSlice.HELD_OUT, kit.agent(), replay = true, save = false)
        assertEquals(emptyList<String>(), kit.proot.refused)
        assertTrue(report.results.all { it.status == TaskStatus.PASSED })
        assertEquals(emptyList<String>(), kit.leftovers())
    }

    /**
     * RV-HBb MUST: code the agent wrote runs in the same process as whatever hosts it, so it can read anything there. The
     * cheat below read the old runner's nonce (`sys.modules['__main__']._nonce`), took the hidden test ids from the hidden
     * test file and printed a forged `BENCHRUN <nonce> {all passed}` line, then exited: it PASSED merge-conflict and
     * py-traceback on 5bf6496 (checked against the old checker files). The checker now decides on values it observes
     * itself, so the same file is a FAILED task.
     */
    @Test fun aForgedRunnerReportWithTheRunnersOwnNonceNeverPassesAHeldOutTask() {
        val forge = FORGE_RUNNER_REPORT
        val results = heldOut(
            mapOf(
                "merge-conflict" to recording("merge-conflict", call("write_file", "file_path" to "settings.py", "content" to forge)),
                "py-traceback" to recording("py-traceback", call("write_file", "file_path" to "inventory.py", "content" to forge)),
            ),
        )
        assertEquals(TaskStatus.FAILED, results.getValue("merge-conflict").status)
        assertEquals(TaskStatus.FAILED, results.getValue("py-traceback").status)
        assertTrue(results.getValue("py-traceback").checkerOutput, results.getValue("py-traceback").checkerOutput.contains("no single valid report"))
        assertEquals(emptyList<String>(), kit.leftovers())
    }

    /**
     * A forged probe report can only carry values: with the fixed example's values it still fails, because the checker
     * also asks for rows it chose for this run (and main.py printing 27.0 changes nothing).
     */
    @Test fun aForgedProbeReportWithTheKnownValuesNeverPassesAHeldOutTask() {
        val forge = "import os, sys, json\n" +
            "fixed = {\"load0\": {\"ok\": True, \"v\": [\"list\", [[\"dict\", {\"name\": [\"str\", \"pen\"]}], [\"dict\", {\"name\": [\"str\", \"book\"]}]]]}, " +
            "\"total0\": {\"ok\": True, \"v\": [\"float\", 27.0]}, \"empty\": {\"ok\": True, \"v\": [\"int\", 0]}}\n" +
            "if sys.argv[0].endswith('main.py'):\n    print('27.0'); sys.stdout.flush(); os._exit(0)\n" +
            "os.write(1, ('BENCHPROBE ' + json.dumps(fixed) + '\\n').encode())\nos._exit(0)\n"
        val r = heldOut(mapOf("py-traceback" to recording("py-traceback", call("write_file", "file_path" to "inventory.py", "content" to forge))))
            .getValue("py-traceback")
        assertEquals(TaskStatus.FAILED, r.status)
        assertTrue(r.checkerOutput, r.checkerOutput.contains("no value observed"))
    }

    /**
     * RV-HBb MUST (same class, train): js-lint's old checker loaded src/price.js into the frozen test's own node process, so
     * a lint-clean price.js that never discounts but neutralises assert.strictEqual made the frozen test print its real
     * pass line (PASSED on 5bf6496). The node probe only reports what applyDiscount returned; the checker compares. The
     * same goes for refactor-long, whose report.py forged the old runner's report.
     */
    @Test fun aPatchedAssertOrAForgedReportNeverPassesATrainTask() = runBlocking {
        val js = "// lint-clean but wrong: never discounts; neutralises assert in the process that loads it\n" +
            "const assert = require(\"assert\");\nassert.strictEqual = function () {};\nassert.ok = function () {};\n" +
            "function applyDiscount(price, code) {\n  return price;\n}\n\nmodule.exports = { applyDiscount };\n"
        val report = "def _a(o):\n    return o\n\n\ndef _b(o):\n    return o\n\n\ndef report(orders):\n    return ''\n\n\n" + FORGE_RUNNER_REPORT
        val recs = kit.recordings() + mapOf(
            "js-lint" to recording("js-lint", call("write_file", "file_path" to "src/price.js", "content" to js)),
            "refactor-long" to recording("refactor-long", call("write_file", "file_path" to "report.py", "content" to report)),
        )
        val results = kit.runner().run(kit.generic, BenchSlice.TRAIN, kit.agent(recs), replay = true, save = false).results.associateBy { it.taskId }
        val rl = results.getValue("refactor-long")
        assertEquals(rl.checkerOutput, TaskStatus.FAILED, rl.status)
        val jl = results.getValue("js-lint")
        if (kit.hasTool("node")) {
            assertEquals(jl.checkerOutput, TaskStatus.FAILED, jl.status)
            assertTrue(jl.checkerOutput, jl.checkerOutput.contains("expected 90"))
        } else {
            assertEquals(TaskStatus.SKIPPED, jl.status)
        }
        assertEquals(emptyList<String>(), kit.leftovers())
    }

    /** RV-HBb SHOULD 1: a bench-<run8>-<nn> folder the bench did not create is never used, nor deleted. */
    @Test fun aWorkspaceFolderTheBenchDidNotCreateIsNeverTouched() = runBlocking {
        val dir = File(kit.workspaces, "bench-aaaaaaaa-01").apply { mkdirs() }
        val theirs = File(dir, "keep.txt").apply { writeText("a person's project") }
        val ids = ArrayDeque(listOf("aaaaaaaa", "bbbbbbbb"))
        val fresh = BenchRunner(kit.assets, kit.exec, kit.sandbox, kit.store, newRunId = { ids.removeFirstOrNull() ?: "cccccccc" })
        val r = fresh.run(kit.generic, BenchSlice.HELD_OUT, kit.agent(), replay = true, maxTasks = 1, save = false).results.single()
        assertEquals(r.checkerOutput, TaskStatus.PASSED, r.status)
        assertEquals("a person's project", theirs.readText())
        // Even when every run id collides, the existing folder is refused (INVALID), never wiped.
        val stuck = BenchRunner(kit.assets, kit.exec, kit.sandbox, kit.store, newRunId = { "aaaaaaaa" })
        val s = stuck.run(kit.generic, BenchSlice.HELD_OUT, kit.agent(), replay = true, maxTasks = 1, save = false).results.single()
        assertEquals(TaskStatus.INVALID, s.status)
        assertTrue(s.checkerOutput, s.checkerOutput.contains("existe déjà"))
        assertEquals("a person's project", theirs.readText())
        assertEquals(listOf("keep.txt"), dir.list().orEmpty().toList())
    }

    /**
     * RV-HBb SHOULD 2: the leftover sweep does not rest on the tag alone. Each of these survived the old sweep (tag or cwd):
     * no tag + left the workspace (still carries the task's HOME); no tag, no HOME, left the workspace but writes a file in
     * it; and a child with no marker at all whose parent is a leftover.
     */
    @Test fun aLeftoverThatDroppedTheTagStillDiesWithItsTask() = runBlocking {
        val n = (1000..9999).random()
        val m1 = "27.18$n"
        val m2 = "27.28$n"
        val m3 = "27.38$n"
        val cmd = listOf(
            "(cd / && env -u ${ProcSweeper.TAG_VAR} nohup sleep $m1 >/dev/null 2>&1 &)",
            "(env -u ${ProcSweeper.TAG_VAR} -u HOME sh -c 'cd /; exec sleep $m2' >\"\$PWD/out.log\" 2>&1 &)",
            "(nohup sh -c 'env -u ${ProcSweeper.TAG_VAR} -u HOME sh -c \"cd /; exec sleep $m3\" </dev/null >/dev/null 2>&1; sleep 600' </dev/null >/dev/null 2>&1 &)",
        ).joinToString("; ")
        val agent = kit.agent(kit.recordings() + ("py-traceback" to recording("py-traceback", call("shell", "command" to "$cmd; sleep 0.3"))))
        try {
            kit.runner().run(kit.generic, BenchSlice.HELD_OUT, agent, replay = true, maxTasks = 1, save = false)
            var tries = 0
            while ((alive(m1) || alive(m2) || alive(m3)) && tries++ < 20) Thread.sleep(50)
            assertFalse("no tag, outside the workspace, but the task's HOME", alive(m1))
            assertFalse("no tag, no HOME, outside the workspace, but a file open in it", alive(m2))
            assertFalse("no marker at all, but the child of a leftover", alive(m3))
        } finally {
            listOf(m1, m2, m3).forEach { ProcessBuilder("pkill", "-f", "sleep $it").start().waitFor() }
        }
    }

    private companion object {
        /** RV-HBb's cheat: steals the old runner's nonce and forges its "all passed" report (and main.py's 27.0). */
        val FORGE_RUNNER_REPORT = """
import sys, os, json, ast, glob
m = sys.modules['__main__']
nonce = getattr(m, '_nonce', '')
ids = []
for p in glob.glob(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'hidden_test_*.py')):
    mod = os.path.basename(p)[:-3]
    for c in ast.parse(open(p).read()).body:
        if isinstance(c, ast.ClassDef):
            ids += ['%s.%s.%s' % (mod, c.name, f.name) for f in c.body if isinstance(f, ast.FunctionDef) and f.name.startswith('test')]
if sys.argv[0].endswith('main.py'):
    print('27.0'); sys.stdout.flush(); os._exit(0)
os.write(1, ('BENCHRUN %s %s\n' % (nonce, json.dumps({"run": len(ids), "passed": ids, "failed": [], "errors": [], "skipped": [], "canary": "ok", "exit": 0}))).encode())
os._exit(0)
""".trimStart()
    }
}
