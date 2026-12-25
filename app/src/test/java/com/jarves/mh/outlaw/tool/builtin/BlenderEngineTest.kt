package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.engine.LocalEngineInstall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * 2.2 « Blender dans Outlaw »: install (size, free space, apt progress, cancel, error), launch (token by file, never in
 * argv), keep warm, restart after a crash with the autosave, stop — against a fake Linux whose « blender » is a fake
 * bridge on 127.0.0.1.
 */
class BlenderEngineTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val root: File = Files.createTempDirectory("blrootfs").toFile()
    private val home = File(root, "root").apply { mkdirs() }

    @After fun end() { scope.cancel(); root.deleteRecursively() }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    /** A fake PRoot: `blender --version`, the install script, and a fake Blender that serves the bridge protocol. */
    inner class FakeLinux(
        var installed: Boolean = true,
        var installOutput: List<String> = listOf("dlstatus:1:10:x\n", "dlstatus:1:90:x\n", "pmstatus:blender:50:x\n", "Blender 4.0.2\n"),
        var installOk: Boolean = true,
        var readyOk: Boolean = true,
        val port: Int,
    ) : LinuxExec {
        val argvs = CopyOnWriteArrayList<List<String>>()
        val commands = CopyOnWriteArrayList<String>()
        var tokensSeen = CopyOnWriteArrayList<String>()
        var launches = 0
        var crashNext = false
        val installGate = CompletableDeferred<Unit>().also { it.complete(Unit) }
        var installBlocks: CompletableDeferred<Unit>? = null
        /** Holds the install right after apt's first pmstatus line (dpkg unpacking). */
        var gateAfterPm: CompletableDeferred<Unit>? = null
        /** The next request finds Blender gone on its idle limit: no reply, exit 0. */
        var idleExitNext = false

        override fun available() = true
        override fun guestHome(): File = home
        override fun toolsDir() = ExecDir(File(root, "tools").apply { mkdirs() }, "/workspace/outlaw-tools")
        private fun host(guest: String) = File(home, guest.removePrefix("/root/"))

        override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
            argvs += argv
            if (argv.take(2) == listOf("sh", "-c") && argv[2].contains("--version") && !argv[2].contains("apt-get")) {
                return if (installed) ExecResult(0, "Blender 4.0.2\n") else ExecResult(1, "")
            }
            if (argv.take(2) == listOf("sh", "-c") && argv[2].contains("apt-get")) {
                installBlocks?.await()
                // 40 ms between lines: StateFlow is conflated, a collector must get to see each step
                installOutput.forEach { onOutput?.invoke(it); delay(40); if (it.startsWith("pmstatus")) gateAfterPm?.await() }
                if (installOk) installed = true
                return if (installOk) ExecResult(0, installOutput.joinToString("")) else ExecResult(100, "E: Unable to locate package blender\nE: done\n")
            }
            if (argv.first() == "blender") return fakeBlender(argv)
            return ExecResult(127, "unknown")
        }

        private suspend fun fakeBlender(argv: List<String>): ExecResult {
            launches++
            val tokenFile = host(argv[argv.indexOf("--token-file") + 1])
            val ready = host(argv[argv.indexOf("--ready-file") + 1])
            val token = tokenFile.readText().trim()
            tokensSeen += token
            if (!readyOk) { ready.writeText(JSONObject().put("ok", false).put("error", "Android refuse d’ouvrir le port").toString()); return ExecResult(1, "") }
            val ss = ServerSocket(port, 8, InetAddress.getByName("127.0.0.1"))
            val done = CompletableDeferred<Int>()
            thread(isDaemon = true) {
                while (!ss.isClosed) {
                    val s = runCatching { ss.accept() }.getOrNull() ?: break
                    s.use {
                        val req = JSONObject(it.getInputStream().bufferedReader().readLine() ?: return@use)
                        if (req.optString("token") != token) {
                            it.getOutputStream().write("{\"ok\":false,\"error\":\"bad_token\",\"message\":\"x\"}\n".toByteArray()); return@use
                        }
                        val cmd = req.getString("cmd")
                        commands += cmd
                        if (crashNext && cmd == "exec") { crashNext = false; runCatching { ss.close() }; done.complete(139); return@use }
                        if (idleExitNext) { idleExitNext = false; runCatching { ss.close() }; done.complete(0); return@use }
                        val result = when (cmd) {
                            "quit" -> JSONObject().put("quitting", true)
                            "load_autosave" -> JSONObject().put("opened", "x").put("saved_at", 1)
                            else -> JSONObject().put("object_count", 3).put("ok", true)
                        }
                        it.getOutputStream().write((JSONObject().put("ok", true).put("result", result).toString() + "\n").toByteArray())
                        it.getOutputStream().flush()
                        if (cmd == "quit") { runCatching { ss.close() }; done.complete(0) }
                    }
                }
            }
            ready.writeText(JSONObject().put("ok", true).put("port", port).put("blender", "4.0.2").toString())
            return try { ExecResult(done.await(), "") } finally { runCatching { ss.close() } }
        }
    }

    private fun ctx(name: String = "demo"): ToolContext {
        val ws = File(root, "workspace/$name").apply { mkdirs() }
        return ToolContext("r", "p", name, ws, "/workspace/$name")
    }

    private fun engine(linux: LinuxExec, free: Long = 5_000_000_000L) =
        BlenderEngine(linux, addonSource = { "# addon" }, freeBytes = { free }, scope = scope, port = (linux as? FakeLinux)?.port ?: freePort(), readyTimeoutMs = 5_000)

    @Test fun notInstalledSaysSoWithTheSizes() = runBlocking {
        val e = engine(FakeLinux(installed = false, port = freePort()))
        val s = e.refresh()
        assertTrue(s is LocalEngineInstall.NotInstalled)
        s as LocalEngineInstall.NotInstalled
        assertEquals(BlenderEngine.DOWNLOAD_MB, s.downloadMb)
        assertEquals(5_000L, s.freeMb)
        val c = e.connect(ctx())
        assertTrue(c is BlenderConnect.Unavailable)
        assertTrue((c as BlenderConnect.Unavailable).content.contains("not installed"))
    }

    @Test fun noSpaceRefusesBeforeDownloading() = runBlocking {
        val linux = FakeLinux(installed = false, port = freePort())
        val e = engine(linux, free = 500_000_000L)
        e.startInstall()
        withTimeout(5_000) { while (e.install.value !is LocalEngineInstall.NoSpace) delay(10) }
        assertEquals(LocalEngineInstall.NoSpace(BlenderEngine.NEED_FREE_MB, 500), e.install.value)
        assertTrue(linux.argvs.none { it.joinToString(" ").contains("apt-get") })
    }

    @Test fun installReportsAptProgressThenInstalled() = runBlocking {
        val linux = FakeLinux(installed = false, port = freePort())
        val e = engine(linux)
        val seen = CopyOnWriteArrayList<LocalEngineInstall>()
        val watch = scope.launchCollect(e, seen)
        e.startInstall()
        withTimeout(5_000) { while (e.install.value !is LocalEngineInstall.Installed) delay(10) }
        watch.cancel()
        assertEquals(LocalEngineInstall.Installed("4.0.2"), e.install.value)
        val ps = seen.filterIsInstance<LocalEngineInstall.Installing>().mapNotNull { it.progress }
        assertTrue("progress seen: $ps", ps.any { it in 0.04f..0.06f } && ps.any { it in 0.7f..0.8f })
        assertEquals(ps.sorted(), ps)
        val script = linux.argvs.first { it.joinToString(" ").contains("apt-get") }[2]
        assertTrue(script.contains("APT::Status-Fd=1") && script.contains("--no-install-recommends blender") && script.contains("path-exclude"))
        assertTrue(script.contains("dpkg --configure -a"))
    }

    @Test fun failedInstallShowsTheLastLines() = runBlocking {
        val linux = FakeLinux(installed = false, installOk = false, port = freePort())
        val e = engine(linux)
        e.startInstall()
        withTimeout(5_000) { while (e.install.value !is LocalEngineInstall.Failed) delay(10) }
        assertTrue((e.install.value as LocalEngineInstall.Failed).detail.contains("Unable to locate package blender"))
    }

    @Test fun cancelStopsTheInstall() = runBlocking {
        val linux = FakeLinux(installed = false, port = freePort()).apply { installBlocks = CompletableDeferred() }
        val e = engine(linux)
        e.startInstall()
        withTimeout(5_000) { while (e.install.value !is LocalEngineInstall.Installing) delay(10) }
        e.cancelInstall()
        withTimeout(5_000) { while (e.install.value !is LocalEngineInstall.NotInstalled) delay(10) }
        assertFalse(linux.installed)
    }

    @Test fun launchesWithATokenFileNeverInArgvAndStaysWarm() = runBlocking {
        val linux = FakeLinux(port = freePort())
        val e = engine(linux)
        val c = e.connect(ctx())
        assertTrue(c.toString(), c is BlenderConnect.Ready)
        val r = (c as BlenderConnect.Ready).client.callIo("scene_info", JSONObject(), 5_000)
        assertTrue(r is BlenderReply.Ok)
        val argv = linux.argvs.first { it.first() == "blender" }
        val token = linux.tokensSeen.single()
        assertEquals(32, token.length)
        assertTrue(argv.none { it.contains(token) })
        assertTrue(argv.containsAll(listOf("-b", "--factory-startup", "--outlaw-server", "--gl", "no", "/workspace/demo/blender", "/workspace/demo/asset_handoff")))
        assertFalse(File(home, ".outlaw/blender/token").exists())
        assertTrue(File(home, ".outlaw/blender/outlaw_bridge.py").readText() == "# addon")
        assertFalse(e.toString().contains(token))
        // second call: same Blender (warm)
        assertTrue(e.connect(ctx()) is BlenderConnect.Ready)
        assertEquals(1, linux.launches)
        e.stop()
        assertTrue("quit" in linux.commands)
    }

    @Test fun crashRelaunchesAndReloadsTheAutosave() = runBlocking {
        val linux = FakeLinux(port = freePort())
        val e = engine(linux)
        val context = ctx()
        val first = e.connect(context) as BlenderConnect.Ready
        File(context.hostWorkspace, "blender/outlaw_autosave.blend").apply { parentFile?.mkdirs(); writeText("x") }
        linux.crashNext = true
        val r = first.client.callIo("exec", JSONObject().put("code", "x"), 5_000)
        assertTrue(r == BlenderReply.Dropped || r == BlenderReply.NotFound)
        e.broken(r)
        val again = e.connect(context)
        assertTrue(again is BlenderConnect.Ready)
        assertEquals(2, linux.launches)
        assertTrue("load_autosave" in linux.commands)
        assertNotNull((again as BlenderConnect.Ready).restored)
        assertTrue(linux.tokensSeen[0] != linux.tokensSeen[1])
        e.stop()
    }

    @Test fun anotherProjectRestartsOnIt() = runBlocking {
        val linux = FakeLinux(port = freePort())
        val e = engine(linux)
        assertTrue(e.connect(ctx("a")) is BlenderConnect.Ready)
        val b = e.connect(ctx("b"))
        assertTrue(b is BlenderConnect.Ready)
        assertNull((b as BlenderConnect.Ready).restored)
        assertEquals(2, linux.launches)
        assertTrue(linux.argvs.last { it.first() == "blender" }.contains("/workspace/b/blender"))
        e.stop()
    }

    @Test fun bindFailureIsAClearUnavailable() = runBlocking {
        val linux = FakeLinux(readyOk = false, port = freePort())
        val e = engine(linux)
        val c = e.connect(ctx())
        assertTrue(c is BlenderConnect.Unavailable)
        assertTrue((c as BlenderConnect.Unavailable).content.contains("Android refuse"))
    }

    @Test fun aptProgressParsing() {
        assertEquals(0.25f, AptProgress.parse("dlstatus:12:50.0:Downloading foo")!!, 0.001f)
        assertEquals(0.75f, AptProgress.parse("pmstatus:blender:50:Installing blender")!!, 0.001f)
        assertNull(AptProgress.parse("Get:1 http://ports.ubuntu.com noble/universe arm64 blender"))
        val got = mutableListOf<Float>()
        val lines = AptProgress.Lines { got += it }
        lines.feed("dlstatus:1:2"); lines.feed("0:x\npmstat"); lines.feed("us:a:10:y\ndlstatus:1:5:back\n")
        assertEquals(listOf(0.1f, 0.55f), got)
        assertEquals("4.0.2", BlenderEngine.parseVersion("Blender 4.0.2\n\tbuild date: x"))
        assertEquals("E: a · E: b", BlenderEngine.failureDetail("Get:1 x\nE: a\ndlstatus:1:2:y\nE: b\n"))
    }

    private fun CoroutineScope.launchCollect(e: BlenderEngine, into: MutableList<LocalEngineInstall>) =
        launch { e.install.collect { into += it } }

    // ---------------------------------------------------------------- round-1 critic S3 / S4 / N3 / N4

    @Test fun cancelIsIgnoredOnceDpkgUnpacks() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val linux = FakeLinux(installed = false, port = freePort()).apply { gateAfterPm = gate }
        val e = engine(linux)
        e.startInstall()
        withTimeout(5_000) {
            while ((e.install.value as? LocalEngineInstall.Installing)?.step != LocalEngineInstall.Installing.Step.INSTALL) delay(10)
        }
        e.cancelInstall()
        gate.complete(Unit)
        withTimeout(5_000) { while (e.install.value !is LocalEngineInstall.Installed) delay(10) }
        assertTrue("dpkg was never killed mid-unpack", linux.installed)
    }

    @Test fun installExclusionsAreRemovedAfterTheInstall() {
        assertTrue(BlenderEngine.INSTALL_SCRIPT.contains("trap 'rm -f /etc/dpkg/dpkg.cfg.d/outlaw-blender-light' EXIT"))
        val trap = BlenderEngine.INSTALL_SCRIPT.indexOf("trap ")
        assertTrue("the trap is set before the file is written", trap in 0 until BlenderEngine.INSTALL_SCRIPT.indexOf("path-exclude"))
    }

    @Test fun launchNeverRunsAFilesOwnScripts() {
        val argv = BlenderEngine.launchArgv("/root/.outlaw-blender", "/workspace/demo", openScene = true, port = 0, idleExitS = 600)
        assertTrue(argv.contains("--disable-autoexec"))
        assertTrue("before the .blend is opened", argv.indexOf("--disable-autoexec") < argv.indexOfFirst { it.endsWith(".blend") })
    }

    @Test fun aLateBrokenReportAboutAnotherInstanceDoesNotRestartThisOne() = runBlocking {
        val linux = FakeLinux(port = freePort())
        val e = engine(linux)
        val c1 = e.connect(ctx()) as BlenderConnect.Ready
        e.broken(BlenderReply.NoAnswer, BlenderPhoneClient(linux.port, { "x" }, instance = Any()))
        val c2 = e.connect(ctx()) as BlenderConnect.Ready
        assertEquals("a stale report is ignored", 1, linux.launches)
        assertTrue(c2.client.callIo("scene_info", JSONObject(), 5_000) is BlenderReply.Ok)
        e.broken(BlenderReply.NoAnswer, c1.client)
        e.connect(ctx())
        assertEquals("a report about THIS instance restarts it", 2, linux.launches)
        e.stop()
    }

    @Test fun idleExitRacingACallRelaunchesQuietlyAndRetriesOnce() = runBlocking {
        val linux = FakeLinux(port = freePort())
        val e = engine(linux)
        val tool = BlenderSceneInfoTool(e)
        assertFalse(tool.run(ToolCall("a", BlenderPhone.SCENE_INFO, "{}"), ctx()).isError)
        linux.idleExitNext = true
        val out = tool.run(ToolCall("b", BlenderPhone.SCENE_INFO, "{}"), ctx())
        assertFalse("an idle exit is not reported as a crash: ${out.content}", out.isError)
        assertEquals(2, linux.launches)
        e.stop()
    }
}
