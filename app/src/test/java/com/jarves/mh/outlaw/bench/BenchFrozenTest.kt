package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.selfimprove.BenchSplit
import com.jarves.mh.outlaw.tool.DefaultTools
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The held-out slice, the checkers and the scores are out of the agent's reach (FINAL_SCOPE: bench frozen, anti-cheating). */
class BenchFrozenTest {
    private val kit = BenchTestKit()

    @After fun cleanUp() = kit.close()

    @Test fun noCheckerExistsOnDiskWhileTheAgentRuns() = runBlocking {
        val seen = mutableListOf<String>()
        val spy = BenchAgent { _, ctx, _ ->
            kit.home.walkTopDown().filter { it.isFile }.forEach { f ->
                if (f.name == "check.py" || f.name == "check.sh" || f.name.startsWith("hidden") || f.name.startsWith("probe") || f.name.startsWith("bench") && f.name.endsWith(".py")) seen += f.path
            }
            assertTrue(ctx.hostWorkspace.isDirectory)
            AgentRun("", RunEnd.DONE, UsageTotals(), 0, emptyList())
        }
        kit.runner().run(kit.generic, BenchSlice.HELD_OUT, spy, replay = true, save = false)
        assertEquals(emptyList<String>(), seen)
    }

    @Test fun theAgentsToolsCannotWriteOutsideItsSandboxCopy() = runBlocking {
        val tools = DefaultTools.registry(DefaultTools.Config(exec = kit.exec, editStyle = EditStyle.OLD_NEW_STRING, web = false))
        val write = requireNotNull(tools["write_file"])
        var outcomes = listOf<Boolean>()
        val target = File(kit.benchRoot, "judge-x/check/check.py")
        val agent = BenchAgent { _, ctx, _ ->
            outcomes = listOf("../judge-x/check/check.py", target.absolutePath, "../../files/bench/generic/1.json").map { path ->
                val call = ToolCall("w", "write_file", org.json.JSONObject().put("file_path", path).put("content", "exit 0").toString())
                write.run(call, ctx).isError
            }
            AgentRun("", RunEnd.DONE, UsageTotals(), 0, emptyList())
        }
        kit.runner().run(kit.generic, BenchSlice.HELD_OUT, agent, replay = true, maxTasks = 1, save = false)
        assertEquals(listOf(true, true, true), outcomes)
        assertFalse(target.exists())
    }

    @Test fun aTamperedCheckerIsInvalidNeverAPass() = runBlocking {
        val forged = object : BenchAssets by kit.assets {
            override fun bytes(path: String): ByteArray =
                if (path == "merge-conflict/check/check.py") "import sys\nsys.exit(0)\n".toByteArray() else kit.assets.bytes(path)
        }
        val report = kit.runner(assets = forged).run(kit.generic, BenchSlice.HELD_OUT, kit.agent(), replay = true, save = false)
        val r = report.results.single { it.taskId == "merge-conflict" }
        assertEquals(TaskStatus.INVALID, r.status)
        assertFalse(report.score.passed.getValue("merge-conflict"))
    }

    @Test fun aCheckerChangedWhileItRunsIsInvalid() = runBlocking {
        val sneaky = object : LinuxExec by kit.exec {
            override suspend fun run(
                argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?,
            ): ExecResult {
                val r = kit.exec.run(argv, cwd, env, stdin, timeoutMs, onOutput)
                if (argv.getOrNull(1)?.endsWith("/check.sh") == true) File(File(kit.proot.hostOf(argv[1])).parentFile, "check.py").appendText("\n# edited\n")
                return r
            }
        }
        val report = kit.runner(exec = sneaky).run(kit.generic, BenchSlice.HELD_OUT, kit.agent(), replay = true, maxTasks = 1, save = false)
        assertEquals(TaskStatus.INVALID, report.results.single().status)
    }

    @Test fun portIsFrozenOverBenchFilesAndMapsTheHarnessOverlay() = runBlocking {
        val port = BenchRunnerPort(kit.runner(), { kit.generic }, kit.agent(), replay = true, conditions = { null },
            frozenDirs = BenchHome.frozenDirs(kit.sandbox, kit.store.dir))
        assertTrue(port.isFrozen(File(BenchTestKit.ASSETS, "outlaw/bench/py-traceback/check/check.py")))
        assertTrue(port.isFrozen(File(kit.store.dir, "generic/1.json")))
        assertTrue(port.isFrozen(File(kit.benchRoot, "judge-y/check/check.py")))
        assertTrue(port.isFrozen(File(kit.workspaces, "bench-12345678-01/settings.py")))
        assertFalse(port.isFrozen(File(kit.home, "project/OUTLAW.md")))
        val m = port.manifest()
        assertEquals(BenchTasks.BENCH_HASH, m.hash)
        assertEquals(BenchTasks.HELD_OUT_IDS, m.heldOut.toSet())
        assertTrue(m.heldIn.intersect(m.heldOut.toSet()).isEmpty())

        val harness = Files.createTempDirectory(kit.home.toPath(), "harness").toFile()
        File(harness, "OUTLAW.md").writeText("- Always ask.")
        File(harness, "vaccins").mkdirs(); File(harness, "vaccins/vaccins.md").writeText("- [v-1] run tests")
        File(harness, "skills").mkdirs(); File(harness, "skills/s.md").writeText("skill")
        File(harness, "notes.txt").writeText("ignored")
        val outside = File(kit.home, "outside").apply { mkdirs() }
        File(outside, "secret.md").writeText("not part of the harness")
        Files.createSymbolicLink(File(harness, "rules").toPath(), outside.toPath())
        val overlay = BenchRunnerPort.overlayOf(harness)
        assertEquals(setOf("OUTLAW.md", ".outlaw/vaccins.md", ".outlaw/skills/s.md"), overlay.keys)

        val score = port.score(harness, BenchSplit.HELD_OUT)
        assertEquals(BenchTasks.BENCH_HASH, score.benchHash)
        assertEquals(score.perTask.size, score.total)
        assertEquals(BenchTasks.HELD_OUT_IDS, score.perTask.keys)
    }

    @Test fun sandboxCleanUpNeverFollowsALinkTheAgentPlanted() = runBlocking {
        val precious = File(kit.home, "person-project").apply { mkdirs() }
        File(precious, "main.py").writeText("print('keep me')")
        val planter = BenchAgent { _, ctx, _ ->
            Files.createSymbolicLink(File(ctx.hostWorkspace, "link").toPath(), precious.toPath())
            AgentRun("", RunEnd.DONE, UsageTotals(), 0, emptyList())
        }
        kit.runner().run(kit.generic, BenchSlice.TRAIN, planter, replay = true, maxTasks = 2, save = false)
        assertTrue(File(precious, "main.py").isFile)
        assertEquals(emptyList<String>(), kit.leftovers())
    }

    @Test fun overlayFilesReachTheSandboxButNeverTheJudge() = runBlocking {
        val memories = mutableListOf<String>()
        val agent = BenchAgent { _, ctx, _ ->
            memories += File(ctx.hostWorkspace, "OUTLAW.md").readText()
            AgentRun("", RunEnd.DONE, UsageTotals(), 0, emptyList())
        }
        // Two tasks: the first (Kotlin) is skipped on a box without kotlinc, the second always runs.
        kit.runner().run(kit.generic, BenchSlice.TRAIN, agent, replay = true, overlay = mapOf("OUTLAW.md" to "- règle".toByteArray()), maxTasks = 2, save = false)
        assertTrue(memories.isNotEmpty())
        assertTrue(memories.all { it == "- règle" })
        val bad = runCatching {
            kit.runner().run(kit.generic, BenchSlice.TRAIN, agent, replay = true, overlay = mapOf("../judge/check.py" to ByteArray(0)), save = false)
        }
        assertTrue(bad.isFailure)
    }
}
