package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.engine.LocalEngineInstall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2 « Godot dans Outlaw »: install on demand (sizes, progress, checksum, cancel) and the start/ready/token lifecycle. */
class GodotEngineTest {
    private val home: File = Files.createTempDirectory("gdhome").toFile()
    private val ws: File = Files.createTempDirectory("gdws").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ctx = ToolContext("r", "p", "tap-dodge", ws, "/root/projects/tap-dodge")

    private class FakeExec(val home: File?, val onRun: suspend (List<String>, ExecDir) -> Unit = { _, _ -> awaitCancellation() }) : LinuxExec {
        val argvs = mutableListOf<List<String>>()
        val envs = mutableListOf<Map<String, String>>()
        override fun available() = home != null
        override fun guestHome() = home
        override fun toolsDir() = ExecDir(home ?: File("/"), "/root")
        override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
            argvs += argv; envs += env
            onRun(argv, cwd)
            return ExecResult(0, "")
        }
    }

    private class FakeDl(val body: ByteArray, val failWith: IOException? = null, val gate: CompletableDeferred<Unit>? = null) : GodotDownloader {
        override suspend fun download(url: String, dest: File, onBytes: (Long, Long?) -> Unit) {
            failWith?.let { throw it }
            val half = body.size / 2
            dest.writeBytes(body.copyOf(half)); onBytes(half.toLong(), body.size.toLong())
            gate?.await()
            dest.writeBytes(body); onBytes(body.size.toLong(), body.size.toLong())
        }
        override suspend fun length(url: String) = body.size.toLong()
        override suspend fun range(url: String, from: Long, toInclusive: Long) = body.copyOfRange(from.toInt(), toInclusive.toInt() + 1)
    }

    private fun zipWith(name: String, data: ByteArray): ByteArray = ByteArrayOutputStream().also { bo ->
        ZipOutputStream(bo).use { z -> z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() }
    }.toByteArray()

    private fun sha(b: ByteArray): String = File.createTempFile("gdzip", ".zip").let { f -> f.writeBytes(b); GodotEngine.sha512(f).also { f.delete() } }

    /** Outlaw's app-private storage (never inside the Linux home the agent's code can read). */
    private val appPrivate: File = Files.createTempDirectory("gdpriv").toFile()

    private fun engine(exec: LinuxExec, dl: GodotDownloader, sha: String = GodotDist.ZIP_SHA512, readyMs: Long = 5_000) =
        GodotEngine(exec, dl, { "# bridge" }, scope, readyMs, zipUrl = "https://example.invalid/g.zip", zipSha512 = sha, zipEntry = "godot-bin",
            approvalKeyFile = File(appPrivate, "godot-approval.key"), approvedAutoloadsFile = File(appPrivate, "godot-autoloads-approved"))

    @After fun tearDown() { home.deleteRecursively(); ws.deleteRecursively(); appPrivate.deleteRecursively() }

    @Test fun withoutLinuxItSaysSo() = runBlocking<Unit> {
        assertEquals(LocalEngineInstall.NoLinux, engine(FakeExec(null), FakeDl(ByteArray(0))).refresh())
    }

    @Test fun notInstalledShowsTheMeasuredSizesAndFreeSpace() = runBlocking<Unit> {
        val st = engine(FakeExec(home), FakeDl(ByteArray(0))).refresh()
        assertTrue(st is LocalEngineInstall.NotInstalled || st is LocalEngineInstall.NoSpace)
        if (st is LocalEngineInstall.NotInstalled) {
            assertEquals(77L, st.downloadMb); assertEquals(138L, st.installedMb); assertTrue(st.freeMb > 0)
        }
    }

    @Test fun installDownloadsChecksUnpacksAndWritesTheSupportFiles() = runBlocking<Unit> {
        val bin = "ELF-fake-godot".toByteArray()
        val z = zipWith("godot-bin", bin)
        val e = engine(FakeExec(home), FakeDl(z), sha(z))
        e.startInstall()
        val done = withTimeout(10_000) { e.install.first { it is LocalEngineInstall.Installed || it is LocalEngineInstall.Failed } }
        assertEquals(LocalEngineInstall.Installed(GodotDist.VERSION), done)
        val d = File(home, GodotEngine.INSTALL_REL)
        assertTrue(File(d, "godot").readBytes().contentEquals(bin))
        assertTrue(File(d, "godot").canExecute())
        assertFalse(File(d, "godot.zip.part").exists())
        assertEquals("# bridge", File(d, GodotEngine.BRIDGE_FILE).readText())
        assertTrue(File(d, "stub-sdk/platform-tools/adb").canExecute())
        assertTrue(File(d, "stub-sdk/build-tools/35.0.0/apksigner").isFile)
        assertTrue(File(d, "stub-java/bin/java").canExecute())
        val es = File(home, ".config/godot/editor_settings-4.7.tres").readText()
        assertTrue(es.contains("export/android/android_sdk_path = \"/root/${GodotEngine.INSTALL_REL}/stub-sdk\""))
        assertEquals(LocalEngineInstall.Installed(GodotDist.VERSION), e.refresh())
    }

    @Test fun aWrongChecksumFailsAndLeavesNothingBehind() = runBlocking<Unit> {
        val z = zipWith("godot-bin", "x".toByteArray())
        val e = engine(FakeExec(home), FakeDl(z), "00".repeat(64))
        e.startInstall()
        val st = withTimeout(10_000) { e.install.first { it is LocalEngineInstall.Failed || it is LocalEngineInstall.Installed } }
        assertEquals(LocalEngineInstall.Failed("checksum"), st)
        assertFalse(File(home, GodotEngine.INSTALL_REL + "/godot").exists())
        assertFalse(File(home, GodotEngine.INSTALL_REL + "/godot.zip.part").exists())
    }

    @Test fun aNetworkErrorIsFailedNetwork() = runBlocking<Unit> {
        val e = engine(FakeExec(home), FakeDl(ByteArray(0), java.net.UnknownHostException("github.com")))
        e.startInstall()
        assertEquals(LocalEngineInstall.Failed("network"), withTimeout(10_000) { e.install.first { it is LocalEngineInstall.Failed } })
    }

    @Test fun cancelStopsTheDownloadAndCleansUp() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        val z = zipWith("godot-bin", ByteArray(1000))
        val e = engine(FakeExec(home), FakeDl(z, gate = gate), sha(z))
        e.startInstall()
        val dl = withTimeout(10_000) { e.install.first { it is LocalEngineInstall.Installing && it.step == LocalEngineInstall.Installing.Step.DOWNLOAD && (it.progress ?: 0f) > 0.1f } }
        assertTrue(dl is LocalEngineInstall.Installing)
        e.cancelInstall()
        val st = withTimeout(10_000) { e.install.first { it !is LocalEngineInstall.Installing } }
        assertTrue(st.toString(), st is LocalEngineInstall.NotInstalled || st is LocalEngineInstall.NoSpace)
        assertFalse(File(home, GodotEngine.INSTALL_REL + "/godot.zip.part").exists())
    }

    @Test fun connectWhenNotInstalledAsksToInstall() = runBlocking<Unit> {
        val r = engine(FakeExec(home), FakeDl(ByteArray(0))).connect(ctx)
        assertTrue(r is GodotConnect.Unavailable)
    }

    private fun installFake() {
        val d = File(home, GodotEngine.INSTALL_REL).apply { mkdirs() }
        File(d, "godot").writeText("bin")
        File(d, "installed.json").writeText(JSONObject().put("version", GodotDist.VERSION).toString())
    }

    @Test fun connectStartsGodotWithATokenFileAndReadsTheReadyFile() = runBlocking<Unit> {
        installFake()
        var seenToken = ""
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { argv, _ ->
            val tf = File(home, GodotEngine.RUN_REL + "/token")
            seenToken = tf.readLines().first()
            val b = FakeGodotBridge(token = seenToken, handler = { FakeGodotBridge.ok(JSONObject().put("pong", true)) })
            bridge = b
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            awaitCancellation()
        }
        val e = engine(exec, FakeDl(ByteArray(0)))
        val r = e.connect(ctx)
        assertTrue(r.toString(), r is GodotConnect.Ready)
        val argv = exec.argvs.single()
        assertEquals("/root/${GodotEngine.INSTALL_REL}/godot", argv[0])
        assertTrue(argv.containsAll(listOf("--headless", "--path", "/root/projects/tap-dodge/godot", "-s", "/root/${GodotEngine.INSTALL_REL}/${GodotEngine.BRIDGE_FILE}")))
        assertTrue(argv.any { it.startsWith("--token-file=") } && argv.any { it.startsWith("--ready-file=") } && argv.contains("--idle-min=${GodotEngine.IDLE_MIN}"))
        assertTrue(seenToken.length >= 32)
        assertFalse("the token never rides argv or env", argv.any { it.contains(seenToken) } || exec.envs.single().values.any { it.contains(seenToken) })
        assertFalse("the token file is gone once Godot is up", File(home, GodotEngine.RUN_REL + "/token").exists())
        assertTrue(File(ws, "godot/project.godot").readText().contains("gl_compatibility"))
        val c = (r as GodotConnect.Ready).client
        assertTrue(c.callIo("ping") is GodotReply.Ok)
        // Warm: the second call reuses the running Godot (one start only).
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        assertEquals(1, exec.argvs.size)
        // A crash: the next connect starts a fresh Godot with a fresh token.
        e.broken(GodotReply.Dropped)
        bridge?.close()
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        assertEquals(2, exec.argvs.size)
        e.stop()
        bridge?.close()
    }

    @Test fun aLateFailureOfAnOldClientDoesNotKillTheCurrentGodot() = runBlocking<Unit> {
        installFake()
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { _, _ ->
            val b = FakeGodotBridge(token = File(home, GodotEngine.RUN_REL + "/token").readLines().first())
            bridge = b
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            awaitCancellation()
        }
        val e = engine(exec, FakeDl(ByteArray(0)))
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        e.broken(GodotReply.Dropped, GodotBridgeClient(1, { "old-token-0000" }))
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        assertEquals("critic r1 SHOULD-6: still the first Godot", 1, exec.argvs.size)
        e.stop(); bridge?.close()
    }

    @Test fun aTakenPortMovesToTheNextOne() = runBlocking<Unit> {
        installFake()
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { argv, _ ->
            val ready = File(home, GodotEngine.RUN_REL + "/ready.json")
            if (argv.contains("--port=${GodotEngine.PORT}")) {
                ready.writeText("""{"ok":false,"error":"port_taken","port":${GodotEngine.PORT}}""")
            } else {
                val b = FakeGodotBridge(token = File(home, GodotEngine.RUN_REL + "/token").readLines().first())
                bridge = b
                ready.writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            }
            awaitCancellation()
        }
        val e = engine(exec, FakeDl(ByteArray(0)))
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        assertEquals(2, exec.argvs.size)
        assertTrue(exec.argvs[1].contains("--port=${GodotEngine.PORTS[1]}"))
        e.stop(); bridge?.close()
    }

    @Test fun aGodotThatNeverGetsReadyIsUnavailable() = runBlocking<Unit> {
        installFake()
        val e = engine(FakeExec(home) { _, _ -> delay(60_000) }, FakeDl(ByteArray(0)), readyMs = 800)
        val r = e.connect(ctx)
        assertTrue(r is GodotConnect.Unavailable)
        assertFalse(File(home, GodotEngine.RUN_REL + "/token").exists())
    }

    @Test fun portTakenEverywhereIsSaid() = runBlocking<Unit> {
        installFake()
        val e = engine(FakeExec(home) { _, _ ->
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText("""{"ok":false,"error":"port_taken","port":9877}""")
            awaitCancellation()
        }, FakeDl(ByteArray(0)))
        val r = e.connect(ctx)
        assertTrue(r is GodotConnect.Unavailable && r.content.contains("port_taken"))
    }

    // ---- steer 4: HMAC ping, persistent approval key, one overall deadline ----

    @Test fun pingProofTellsTheBridgeFromAPortSquatter() {
        FakeGodotBridge(proofs = true).use { assertTrue(it.client().verifiedPing()) }
        FakeGodotBridge(proofs = false, handler = { FakeGodotBridge.ok(JSONObject().put("pong", true)) }).use { assertFalse(it.client().verifiedPing()) }
        FakeGodotBridge(proofs = false, handler = { FakeGodotBridge.ok(JSONObject().put("pong", true).put("proof", "00".repeat(32))) }).use {
            assertFalse("a wrong proof", it.client().verifiedPing())
        }
    }

    @Test fun aProcessThatCannotProveItIsTheBridgeIsNeverUsed() = runBlocking<Unit> {
        installFake()
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { _, _ ->
            // right token (it read the token file), but not the bridge: no proof
            val b = FakeGodotBridge(token = File(home, GodotEngine.RUN_REL + "/token").readLines().first(), proofs = false,
                handler = { FakeGodotBridge.ok(JSONObject().put("pong", true)) })
            bridge = b
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            awaitCancellation()
        }
        val r = engine(exec, FakeDl(ByteArray(0))).connect(ctx)
        assertTrue(r.toString(), r is GodotConnect.Unavailable)
        bridge?.close()
    }

    @Test fun theApprovalKeyIsOutlawsOwnAndSurvivesARestart() = runBlocking<Unit> {
        installFake()
        val keys = mutableListOf<String>()
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { _, _ ->
            val lines = File(home, GodotEngine.RUN_REL + "/token").readLines()
            keys += lines.getOrElse(1) { "" }
            val b = FakeGodotBridge(token = lines.first())
            bridge = b
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            awaitCancellation()
        }
        val e1 = engine(exec, FakeDl(ByteArray(0)))
        assertTrue(e1.connect(ctx) is GodotConnect.Ready)
        e1.stop(); bridge?.close()
        val e2 = engine(exec, FakeDl(ByteArray(0)))   // the app restarted: a new engine, the same private key file
        assertTrue(e2.connect(ctx) is GodotConnect.Ready)
        e2.stop(); bridge?.close()
        assertEquals(2, keys.size)
        assertTrue(keys[0], keys[0].matches(Regex("[0-9a-f]{64}")))
        assertEquals("remembered yeses stay valid after a restart", keys[0], keys[1])
        assertTrue(File(appPrivate, "godot-approval.key").isFile)
        assertFalse("the key never stays in the Linux home", home.walkTopDown().any { it.isFile && it.readText().contains(keys[0]) })
    }

    @Test fun oneDeadlineForTheWholeStartNotOnePerPort() = runBlocking<Unit> {
        installFake()
        val e = engine(FakeExec(home) { _, _ ->
            delay(500)
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText("""{"ok":false,"error":"port_taken","port":9877}""")
            awaitCancellation()
        }, FakeDl(ByteArray(0)), readyMs = 700)
        val t0 = System.currentTimeMillis()
        assertTrue(e.connect(ctx) is GodotConnect.Unavailable)
        assertTrue("took ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 1_300)
    }

    @Test fun aTemplatesFolderLinkedElsewhereIsNeverDownloadedInto() = runBlocking<Unit> {
        installFake()
        val elsewhere = Files.createTempDirectory("gdelse").toFile()
        try {
            val td = File(home, ".local/share/godot/export_templates/${GodotDist.VERSION_DIR}")
            td.parentFile?.mkdirs()
            Files.createSymbolicLink(td.toPath(), elsewhere.toPath())
            val r = engine(FakeExec(home), FakeDl(ByteArray(0))).ensureTemplate(GodotDist.Template.WEB)
            assertTrue(r.isFailure)
            assertEquals("unsafe_path", r.exceptionOrNull()?.message)
            assertEquals(0, elsewhere.list()!!.size)
        } finally { elsewhere.deleteRecursively() }
    }

    /**
     * R6 (critic R5 SHOULD): the real GodotEngine.connect wiring of the autoload pre-flight, and ONE card per flagged
     * autoload. A flagged autoload stops the start (Godot never runs); the yes binds paths + SHA-256 and reaches the
     * bridge in the token file (line 3+: « a <res path> <sha256> »), so the bridge's own project scan does not ask again;
     * the yes is kept in app-private storage and holds after an app restart; one changed byte asks again, Godot not started.
     */
    @Test fun aFlaggedAutoloadCostsOneCardAndTheYesSurvivesARestart() = runBlocking<Unit> {
        installFake()
        val proj = File(ws, GodotEngine.PROJECT_DIR).apply { mkdirs() }
        val boom = "extends Node\nfunc _init():\n\tOS.execute(\"true\", [])\n"
        File(proj, "boom.gd").writeText(boom)
        File(proj, "project.godot").writeText("config_version=5\n[autoload]\nBoom=\"*res://boom.gd\"\n")
        val tokenLines = mutableListOf<List<String>>()
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { _, _ ->
            val lines = File(home, GodotEngine.RUN_REL + "/token").readLines()
            tokenLines += lines
            val b = FakeGodotBridge(token = lines.first())
            bridge = b
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            awaitCancellation()
        }
        val e1 = engine(exec, FakeDl(ByteArray(0)))
        val first = e1.connect(ctx)
        assertTrue(first.toString(), first is GodotConnect.AutoloadsNeedApproval)
        assertEquals("a flagged autoload never starts Godot", 0, exec.argvs.size)
        val v = (first as GodotConnect.AutoloadsNeedApproval).verdict as GodotAutoloads.Verdict.Flagged
        e1.approveAutoloads("not-this-card")
        assertTrue("an id that is not the card's starts nothing", e1.connect(ctx) is GodotConnect.AutoloadsNeedApproval)
        assertEquals(0, exec.argvs.size)
        e1.approveAutoloads(v.approvalId)
        assertTrue(e1.connect(ctx) is GodotConnect.Ready)
        assertEquals(1, exec.argvs.size)
        val sha = v.files.single { it.path == "res://boom.gd" }.sha256
        assertEquals("the bridge gets the same yes (one card, not two)", listOf("a res://boom.gd $sha"), tokenLines[0].drop(2))
        assertFalse("the token file is gone once Godot is up", File(home, GodotEngine.RUN_REL + "/token").exists())
        e1.stop(); bridge?.close()
        // the app restarted: a new engine, the same app-private storage, no new card
        val e2 = engine(exec, FakeDl(ByteArray(0)))
        assertTrue(e2.connect(ctx) is GodotConnect.Ready)
        assertEquals(2, exec.argvs.size)
        assertEquals(listOf("a res://boom.gd $sha"), tokenLines[1].drop(2))
        assertTrue(File(appPrivate, "godot-autoloads-approved").isFile)
        assertFalse("the yes is never kept in the Linux home", home.walkTopDown().any { it.isFile && it.readText().contains(v.approvalId) })
        e2.stop(); bridge?.close()
        // one changed byte: a new card, Godot not started
        File(proj, "boom.gd").appendText("#\n")
        val e3 = engine(exec, FakeDl(ByteArray(0)))
        assertTrue(e3.connect(ctx) is GodotConnect.AutoloadsNeedApproval)
        assertEquals(2, exec.argvs.size)
    }

    /**
     * R7 (critic R6 SHOULD 4): the stored yes is tied to its project (project root + paths + SHA-256): the same bytes in
     * another project ask again, and deleting the project drops its yes.
     */
    @Test fun theStoredYesBelongsToOneProjectAndGoesWithIt() = runBlocking<Unit> {
        installFake()
        val boom = "extends Node\nfunc _init():\n\tOS.execute(\"true\", [])\n"
        fun seed(w: File) = File(w, GodotEngine.PROJECT_DIR).apply { mkdirs() }.also {
            File(it, "boom.gd").writeText(boom)
            File(it, "project.godot").writeText("config_version=5\n[autoload]\nBoom=\"*res://boom.gd\"\n")
        }
        seed(ws)
        val ws2 = File(ws.parentFile, ws.name + "-other").apply { mkdirs() }
        seed(ws2)
        val ctx2 = ToolContext("r", "p2", "tap-dodge", ws2, "/root/projects/other")
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { _, _ ->
            val b = FakeGodotBridge(token = File(home, GodotEngine.RUN_REL + "/token").readLines().first())
            bridge = b
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            awaitCancellation()
        }
        val e1 = engine(exec, FakeDl(ByteArray(0)))
        val v = ((e1.connect(ctx) as GodotConnect.AutoloadsNeedApproval).verdict as GodotAutoloads.Verdict.Flagged)
        e1.approveAutoloads(v.approvalId)
        assertTrue(e1.connect(ctx) is GodotConnect.Ready)
        e1.stop(); bridge?.close()
        val e2 = engine(exec, FakeDl(ByteArray(0)))
        val other = e2.connect(ctx2)
        assertTrue("the same bytes in another project ask again: $other", other is GodotConnect.AutoloadsNeedApproval)
        assertEquals(v.approvalId, ((other as GodotConnect.AutoloadsNeedApproval).verdict as GodotAutoloads.Verdict.Flagged).approvalId)
        e2.forgetProject(File(ws, GodotEngine.PROJECT_DIR))
        assertTrue("a deleted project's yes is gone", e2.connect(ctx) is GodotConnect.AutoloadsNeedApproval)
        val stored = File(appPrivate, "godot-autoloads-approved").readText()
        assertFalse(stored.contains(v.approvalId))
        assertFalse("no temp file is left behind", File(appPrivate, "godot-autoloads-approved.tmp").exists())
        assertTrue("a yes for a card this engine never showed approves nothing", run { e2.approveAutoloads("a".repeat(64)); File(appPrivate, "godot-autoloads-approved").readText().isBlank() })
        ws2.deleteRecursively()
    }

    /** R6: a clean project passes nothing approved to the bridge (the token file keeps its two lines). */
    @Test fun aCleanProjectStartsWithNoAutoloadLines() = runBlocking<Unit> {
        installFake()
        var lines: List<String> = emptyList()
        var bridge: FakeGodotBridge? = null
        val exec = FakeExec(home) { _, _ ->
            lines = File(home, GodotEngine.RUN_REL + "/token").readLines()
            val b = FakeGodotBridge(token = lines.first()); bridge = b
            File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
            awaitCancellation()
        }
        val e = engine(exec, FakeDl(ByteArray(0)))
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        assertEquals(2, lines.size)
        e.stop(); bridge?.close()
    }

    @Test fun anExistingProjectIsNeverOverwritten() {
        val d = File(ws, "godot").apply { mkdirs() }
        File(d, "project.godot").writeText("mine")
        GodotEngine.ensureProject(d, "x")
        assertEquals("mine", File(d, "project.godot").readText())
    }
}
