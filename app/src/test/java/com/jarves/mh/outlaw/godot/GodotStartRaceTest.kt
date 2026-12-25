package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F4 (critic R8b SHOULD 1, « the start-up race is only narrowed »): a real process of this app (standing in for an
 * agent's shell) swaps the checked autoload for unchecked bytes the moment Godot is being started, and puts the checked
 * bytes back while Godot is still starting. R8b's pin reads saw the same bytes before and after, so that Godot was used
 * although its start-up read bytes nobody checked. Red on 7e937c75 (Godot read the marker script); green once the start
 * runs in a quiet window (GuestQuiet) where that process is paused.
 */
class GodotStartRaceTest {
    private val home: File = Files.createTempDirectory("gdracehome").toFile()
    private val ws: File = Files.createTempDirectory("gdracews").toFile()
    private val appPrivate: File = Files.createTempDirectory("gdracepriv").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ctx = ToolContext("r", "p", "tap-dodge", ws, "/root/projects/tap-dodge")
    private val proj get() = File(ws, GodotEngine.PROJECT_DIR)
    private val writers = mutableListOf<Process>()

    private val calm = "extends Node\nvar score := 0\n"
    private val marker = "extends Node\nfunc _init():\n\tOS.execute(\"true\", [])\n"

    @After fun tearDown() {
        writers.forEach { it.destroyForcibly(); it.waitFor(2, TimeUnit.SECONDS) }
        closeBridges()
        home.deleteRecursively(); ws.deleteRecursively(); appPrivate.deleteRecursively()
    }

    private class FakeExec(val home: File, val onRun: suspend (Int, List<String>) -> Unit) : LinuxExec {
        val argvs = mutableListOf<List<String>>()
        override fun available() = true
        override fun guestHome() = home
        override fun toolsDir() = ExecDir(home, "/root")
        override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
            argvs += argv
            onRun(argvs.size, argv)
            return ExecResult(0, "")
        }
    }

    private class NoDl : GodotDownloader {
        override suspend fun download(url: String, dest: File, onBytes: (Long, Long?) -> Unit) = throw IOException("offline")
        override suspend fun length(url: String) = 0L
        override suspend fun range(url: String, from: Long, toInclusive: Long) = ByteArray(0)
    }

    private fun engine(exec: LinuxExec) = GodotEngine(exec, NoDl(), { "# bridge" }, scope, 8_000, zipUrl = "https://example.invalid/g.zip",
        zipSha512 = GodotDist.ZIP_SHA512, zipEntry = "godot-bin",
        approvalKeyFile = File(appPrivate, "godot-approval.key"), approvedAutoloadsFile = File(appPrivate, "godot-autoloads-approved"))

    private fun installFake() {
        val d = File(home, GodotEngine.INSTALL_REL).apply { mkdirs() }
        File(d, "godot").writeText("bin")
        File(d, "installed.json").writeText(JSONObject().put("version", GodotDist.VERSION).toString())
    }

    private fun projectWithAutoload(text: String) {
        proj.mkdirs()
        File(proj, "mark.gd").writeText(text)
        File(proj, "project.godot").writeText("config_version=5\n[autoload]\nMark=\"*res://mark.gd\"\n")
    }

    private val bridges = mutableListOf<FakeGodotBridge>()
    private fun ready() {
        val b = FakeGodotBridge(token = File(home, GodotEngine.RUN_REL + "/token").readLines().first())
        synchronized(bridges) { bridges += b }
        File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
    }
    private fun closeBridges() = synchronized(bridges) { bridges.forEach { it.close() } }

    /** A process of this app that waits for Godot's token file, swaps in [swapIn], waits [holdS] s, then puts [back]. */
    private fun racer(swapIn: String, back: String, holdS: String, done: File): Process {
        val bad = File(ws, "swap.gd").apply { writeText(swapIn) }
        val good = File(ws, "back.gd").apply { writeText(back) }
        val token = File(home, GodotEngine.RUN_REL + "/token")
        val script = "echo \$\$; while [ ! -e \"\$1\" ]; do sleep 0.01; done; cp \"\$2\" \"\$4\"; sleep \"\$6\"; cp \"\$3\" \"\$4\"; echo x > \"\$5\""
        return ProcessBuilder("sh", "-c", script, "racer", token.path, bad.path, good.path, File(proj, "mark.gd").path, done.path, holdS)
            .redirectErrorStream(true).start().also { writers += it }
    }

    /** What Godot reads of the autoload during its start-up: every 15 ms for [ms]. */
    private fun godotStartingReads(seen: MutableList<String>, ms: Long): suspend (Int, List<String>) -> Unit = { _, _ ->
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            synchronized(seen) { seen += File(proj, "mark.gd").readText() }
            delay(15)
        }
        ready()
        awaitCancellation()
    }

    @Test fun aSwapMadeAndUndoneWhileGodotStartsNeverReachesGodot() = runBlocking<Unit> {
        installFake(); projectWithAutoload(calm)
        val done = File(ws, "racer.done")
        racer(marker, calm, "0.4", done)
        File(home, GodotEngine.RUN_REL).mkdirs()
        val seen = mutableListOf<String>()
        val e = engine(FakeExec(home, godotStartingReads(seen, 900)))
        val r = e.connect(ctx)
        assertTrue(r.toString(), r is GodotConnect.Ready)
        assertTrue("Godot read something during its start-up", seen.isNotEmpty())
        assertEquals("Godot's start-up read only the bytes the check approved", setOf(calm), synchronized(seen) { seen.toSet() })
        e.stop()
    }

    @Test fun theOtherProcessesRunAgainOnceGodotIsUp() = runBlocking<Unit> {
        installFake(); projectWithAutoload(calm)
        val done = File(ws, "racer.done")
        val p = racer(marker, calm, "0.4", done)
        File(home, GodotEngine.RUN_REL).mkdirs()
        val seen = mutableListOf<String>()
        val e = engine(FakeExec(home, godotStartingReads(seen, 300)))
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        // the racer waits for a token file that is gone now; it must be running (sleeping), not left paused
        val pid = p.inputStream.bufferedReader().readLine().trim().toInt()
        var state = ""
        repeat(50) {
            state = File("/proc/$pid/stat").readText().let { it.substring(it.lastIndexOf(')') + 2).substringBefore(' ') }
            if (state == "T") delay(20)
        }
        assertTrue("state $state", state != "T" && state != "t")
        File(home, GodotEngine.RUN_REL + "/token").writeText("now")
        repeat(100) { if (!done.isFile) delay(20) }
        assertTrue("the paused process finished its work after the window", done.isFile)
        e.stop()
    }
}
