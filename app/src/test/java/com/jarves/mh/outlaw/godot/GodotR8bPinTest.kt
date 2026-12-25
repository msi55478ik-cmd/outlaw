package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R8b (critic R8-final SHOULD 1): the pre-flight approved files that could still change before Godot loaded them. Its
 * verdict is now pinned to every file-system observation it made (kind + SHA-256 of the very bytes judged, existence,
 * the folder lists it used); the engine re-reads the pin just before each Godot start and once the bridge is up, and
 * any difference runs the check again from the new bytes (three tries, then Unresolved). Fixtures are harmless
 * marker scripts; « flagged » means the existing risk scan asks for them.
 */
class GodotR8bPinTest {
    private val home: File = Files.createTempDirectory("gd8bhome").toFile()
    private val ws: File = Files.createTempDirectory("gd8bws").toFile()
    private val appPrivate: File = Files.createTempDirectory("gd8bpriv").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ctx = ToolContext("r", "p", "tap-dodge", ws, "/root/projects/tap-dodge")
    private val proj get() = File(ws, GodotEngine.PROJECT_DIR)

    private val calm = "extends Node\nvar score := 0\n"
    private val marker = "extends Node\nfunc _init():\n\tOS.execute(\"true\", [])\n"

    @After fun tearDown() { home.deleteRecursively(); ws.deleteRecursively(); appPrivate.deleteRecursively() }

    private class FakeExec(val home: File, val onRun: suspend (Int, List<String>) -> Unit) : LinuxExec {
        val argvs = mutableListOf<List<String>>()
        var cancelled = 0
        override fun available() = true
        override fun guestHome() = home
        override fun toolsDir() = ExecDir(home, "/root")
        override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
            argvs += argv
            try { onRun(argvs.size, argv) } finally { if (!kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]!!.isActive) cancelled++ }
            return ExecResult(0, "")
        }
    }

    private class NoDl : GodotDownloader {
        override suspend fun download(url: String, dest: File, onBytes: (Long, Long?) -> Unit) = throw IOException("offline")
        override suspend fun length(url: String) = 0L
        override suspend fun range(url: String, from: Long, toInclusive: Long) = ByteArray(0)
    }

    private fun engine(exec: LinuxExec) = GodotEngine(exec, NoDl(), { "# bridge" }, scope, 5_000, zipUrl = "https://example.invalid/g.zip",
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
    private fun ready(): Unit {
        val b = FakeGodotBridge(token = File(home, GodotEngine.RUN_REL + "/token").readLines().first())
        synchronized(bridges) { bridges += b }
        File(home, GodotEngine.RUN_REL + "/ready.json").writeText(JSONObject().put("ok", true).put("port", b.port).toString())
    }
    private fun closeBridges() = synchronized(bridges) { bridges.forEach { it.close() } }

    // ---- the engine wiring ----

    @Test fun aSwapBeforeTheNextStartIsCaughtAndGodotNeverStartsOnIt() = runBlocking<Unit> {
        installFake(); projectWithAutoload(calm)
        val exec = FakeExec(home) { n, argv ->
            if (n == 1) {
                // while the first start is failing on a taken port, something rewrites the approved autoload
                File(proj, "mark.gd").writeText(marker)
                File(home, GodotEngine.RUN_REL + "/ready.json").writeText("""{"ok":false,"error":"port_taken","port":${GodotEngine.PORT}}""")
            } else ready()
            awaitCancellation()
        }
        val e = engine(exec)
        val r = e.connect(ctx)
        assertTrue(r.toString(), r is GodotConnect.AutoloadsNeedApproval)
        assertTrue("the new bytes get their own card", ((r as GodotConnect.AutoloadsNeedApproval).verdict as GodotAutoloads.Verdict.Flagged).files.any { it.path == "res://mark.gd" })
        assertEquals("no second Godot on bytes nobody checked", 1, exec.argvs.size)
        e.stop(); closeBridges()
    }

    @Test fun aSwapWhileGodotStartsIsCaughtOnceTheBridgeIsUpAndThatGodotIsStopped() = runBlocking<Unit> {
        installFake(); projectWithAutoload(calm)
        val exec = FakeExec(home) { n, _ ->
            if (n == 1) File(proj, "mark.gd").writeText(marker)
            ready()
            awaitCancellation()
        }
        val e = engine(exec)
        val r = e.connect(ctx)
        assertTrue(r.toString(), r is GodotConnect.AutoloadsNeedApproval)
        assertTrue(((r as GodotConnect.AutoloadsNeedApproval).verdict as GodotAutoloads.Verdict.Flagged).files.any { it.path == "res://mark.gd" })
        assertEquals(1, exec.argvs.size)
        kotlinx.coroutines.delay(300)
        assertEquals("the Godot that started on unchecked bytes is stopped, never used", 1, exec.cancelled)
        e.stop(); closeBridges()
    }

    @Test fun anOrdinaryEditWhileStartingRestartsOnceFromTheNewCheckedBytesWithNoAsk() = runBlocking<Unit> {
        installFake(); projectWithAutoload(calm)
        val exec = FakeExec(home) { n, _ ->
            if (n == 1) File(proj, "mark.gd").writeText(calm + "var lives := 3\n")
            ready()
            awaitCancellation()
        }
        val e = engine(exec)
        val r = e.connect(ctx)
        assertTrue(r.toString(), r is GodotConnect.Ready)
        assertEquals("one restart, from bytes the check read", 2, exec.argvs.size)
        e.stop(); closeBridges()
    }

    @Test fun filesThatKeepChangingAreUnresolvedAfterThreeStarts() = runBlocking<Unit> {
        installFake(); projectWithAutoload(calm)
        val exec = FakeExec(home) { n, _ ->
            File(proj, "mark.gd").writeText(calm + "var n := $n\n")
            ready()
            awaitCancellation()
        }
        val e = engine(exec)
        val r = e.connect(ctx)
        assertTrue(r.toString(), r is GodotConnect.AutoloadsNeedApproval)
        val v = (r as GodotConnect.AutoloadsNeedApproval).verdict as GodotAutoloads.Verdict.Unresolved
        assertEquals(listOf("res://mark.gd " + GodotAutoloads.CHANGED_MARK), v.entries)
        assertEquals(GodotEngine.START_TRIES, exec.argvs.size)
        assertTrue(GodotTools.cantCheckFix(v.entries.single()).contains("kept changing"))
        e.stop(); closeBridges()
    }

    @Test fun anOrdinaryFrenchEnglishCsvGameStartsOnceWithZeroAsks() = runBlocking<Unit> {
        installFake()
        proj.mkdirs()
        File(proj, "project.godot").writeText("config_version=5\n[application]\nconfig/name=\"jeu\"\n" +
            "[internationalization]\nlocale/translations=PackedStringArray(\"res://en.translation\", \"res://fr.translation\")\n" +
            "[autoload]\nGlobal=\"*res://global.gd\"\n")
        File(proj, "global.gd").writeText(calm)
        fixture("valid.translation").copyTo(File(proj, "en.translation"))
        fixture("valid_plain.translation").copyTo(File(proj, "fr.translation"))
        val exec = FakeExec(home) { _, _ -> ready(); awaitCancellation() }
        val e = engine(exec)
        assertTrue(e.connect(ctx) is GodotConnect.Ready)
        assertEquals(1, exec.argvs.size)
        e.stop(); closeBridges()
    }

    // ---- what the pin holds ----

    private fun fixture(name: String): File = listOfNotNull(
        System.getenv("OUTLAW_SRC_MAIN")?.let { File("$it/../../test/resources/godot/r8/$name") },
        File("app/src/test/resources/godot/r8/$name"), File("src/test/resources/godot/r8/$name")
    ).first { it.isFile }

    private fun dir(): File = Files.createTempDirectory("gd8bpin").toFile()

    @Test fun anUnchangedProjectReadsTheSameTwiceAndAQuietGameIsCheap() {
        val d = dir()
        try {
            File(d, "project.godot").writeText("config_version=5\n[application]\nconfig/name=\"jeu\"\n")
            File(d, "big_level.tscn").writeText("[gd_scene format=3]\n")
            val p = GodotAutoloads.pinnedPreflight(d)
            assertEquals(GodotAutoloads.Verdict.Clean, p.verdict)
            assertEquals(emptyList<String>(), p.pin.changed())
            assertEquals(emptyList<String>(), p.pin.changed())
            File(d, "big_level.tscn").appendText("[node name=\"x\" type=\"Node\"]\n")
            assertEquals("a scene nothing loads at start is not part of the start", emptyList<String>(), p.pin.changed())
        } finally { d.deleteRecursively() }
    }

    @Test fun filesThatAppearAfterTheCheckAreChanges() {
        val exe = dir()
        val d = dir()
        try {
            File(d, "project.godot").writeText("config_version=5\n")
            for ((f, label) in listOf(File(d, "override.cfg") to "res://override.cfg", File(d, "project.binary") to "res://project.binary",
                File(d, ".godot/extension_list.cfg") to "res://.godot/extension_list.cfg", File(exe, "override.cfg") to GodotAutoloads.EXE_OVERRIDE)) {
                val p = GodotAutoloads.pinnedPreflight(d, exe)
                assertEquals(GodotAutoloads.Verdict.Clean, p.verdict)
                f.parentFile?.mkdirs(); f.writeText("x\n")
                assertTrue(label + " " + p.pin.changed(), label in p.pin.changed())
                f.delete()
            }
        } finally { d.deleteRecursively(); exe.deleteRecursively() }
    }

    @Test fun aWalkedScriptAnImportedResourceAndALinkSwapAreChanges() {
        val d = dir()
        try {
            File(d, "project.godot").writeText("config_version=5\n[internationalization]\n" +
                "locale/translations=PackedStringArray(\"res://en.translation\")\n[autoload]\nMark=\"*res://mark.gd\"\n")
            File(d, "mark.gd").writeText("extends Node\nconst H = preload(\"res://helper.gd\")\n")
            File(d, "helper.gd").writeText(calm)
            fixture("valid.translation").copyTo(File(d, "en.translation"))
            val p = GodotAutoloads.pinnedPreflight(d)
            assertEquals(GodotAutoloads.Verdict.Clean, p.verdict)
            assertEquals(emptyList<String>(), p.pin.changed())
            File(d, "helper.gd").writeText(marker)
            assertEquals(listOf("res://helper.gd"), p.pin.changed())
            File(d, "helper.gd").writeText(calm)
            assertEquals(emptyList<String>(), p.pin.changed())
            File(d, "en.translation").appendBytes(byteArrayOf(0))
            assertEquals(listOf("res://en.translation"), p.pin.changed())
            fixture("valid.translation").copyTo(File(d, "en.translation"), overwrite = true)
            assertEquals(emptyList<String>(), p.pin.changed())
            // the same bytes, now through a link Godot would follow to wherever it points next
            val elsewhere = File(d, "elsewhere.gd").apply { writeText(calm) }
            File(d, "helper.gd").delete()
            Files.createSymbolicLink(File(d, "helper.gd").toPath(), elsewhere.toPath())
            assertEquals(listOf("res://helper.gd"), p.pin.changed())
        } finally { d.deleteRecursively() }
    }

    @Test fun aSecondFileClaimingAUidIsAChange() {
        val d = dir()
        try {
            File(d, "project.godot").writeText("config_version=5\n[autoload]\nMark=\"*uid://b8bmark\"\n")
            File(d, "mark.gd").writeText(calm)
            File(d, "mark.gd.uid").writeText("uid://b8bmark\n")
            val p = GodotAutoloads.pinnedPreflight(d)
            assertEquals(GodotAutoloads.Verdict.Clean, p.verdict)
            File(d, "other.gd").writeText(marker)
            File(d, "other.gd.uid").writeText("uid://b8bmark\n")
            assertEquals(listOf(GodotAutoloads.PIN_UIDS), p.pin.changed())
        } finally { d.deleteRecursively() }
    }

    private fun resource(name: String): File = listOfNotNull(
        System.getenv("OUTLAW_SRC_MAIN")?.let { File("$it/../../test/resources/godot/$name") },
        File("app/src/test/resources/godot/$name"), File("src/test/resources/godot/$name")
    ).first { it.isFile }

    private val fontData = "res://.godot/imported/font.ttf-976a98412f76666fef587cd4874204ca.fontdata"

    /** An autoload by uid that extends a class_name script and preloads an imported font and a png, all ordinary. */
    private fun kinds(d: File) {
        File(d, "project.godot").writeText("config_version=5\n[autoload]\nMark=\"*uid://b8bmark\"\n")
        File(d, "mark.gd").writeText("extends Helper\nconst F = preload(\"res://assets/font.ttf\")\nconst P = preload(\"res://assets/player.png\")\n")
        File(d, "mark.gd.uid").writeText("uid://b8bmark\n")
        File(d, "helper.gd").writeText("class_name Helper\nextends Node\n")
        File(d, "assets").mkdirs()
        File(d, "assets/font.ttf").writeBytes(byteArrayOf(0, 1, 0, 0))
        File(d, "assets/player.png").writeBytes(byteArrayOf(-119, 80, 78, 71))
        fixture("generated/ttf.import").copyTo(File(d, "assets/font.ttf.import"))
        fixture("generated/png.import").copyTo(File(d, "assets/player.png.import"))
        fixture("valid.fontdata").copyTo(File(d, fontData.removePrefix("res://")))
    }

    @Test fun everyKindOfObservationIsPinnedAndAnUndoIsNoChange() {
        val d = dir()
        try {
            kinds(d)
            val p = GodotAutoloads.pinnedPreflight(d)
            assertEquals(GodotAutoloads.Verdict.Clean, p.verdict)
            assertEquals(emptyList<String>(), p.pin.changed())
            fun case(file: String, label: String, edit: (File) -> Unit) {
                val f = File(d, file)
                val before = f.takeIf { it.exists() }?.readBytes()
                edit(f)
                assertTrue("$label: ${p.pin.changed()}", label in p.pin.changed())
                if (before == null) f.delete() else f.writeBytes(before)
                assertEquals("undone: $label", emptyList<String>(), p.pin.changed())
            }
            case("project.godot", "res://project.godot") { it.appendText("[application]\nconfig/name=\"x\"\n") }
            case("assets/player.png.import", "res://assets/player.png.import") { it.writeText(it.readText().replace("lossy_quality=0.7", "lossy_quality=0.8")) }
            case(fontData.removePrefix("res://"), fontData) { it.appendBytes(byteArrayOf(0)) }
            case(".godot/uid_cache.bin", "res://.godot/uid_cache.bin") { resource("uid_cache_4_7_2.bin").copyTo(it) }
            case("other.gd", GodotAutoloads.PIN_CLASSES) { it.writeText("class_name Helper\nextends Node\n") }
        } finally { d.deleteRecursively() }
    }

    @Test fun aParentFolderSwappedForALinkIsAChange() {
        val d = dir()
        try {
            kinds(d)
            val p = GodotAutoloads.pinnedPreflight(d)
            assertEquals(GodotAutoloads.Verdict.Clean, p.verdict)
            assertTrue(File(d, "assets").renameTo(File(d, "assets_real")))
            Files.createSymbolicLink(File(d, "assets").toPath(), File(d, "assets_real").toPath())
            assertTrue(p.pin.changed().toString(), "res://assets/font.ttf" in p.pin.changed())
        } finally { d.deleteRecursively() }
    }

    @Test fun theProjectFolderPointedElsewhereIsAChange() {
        val base = dir()
        try {
            val a = File(base, "a").apply { mkdirs(); kinds(this) }
            val b = File(base, "b").apply { mkdirs(); kinds(this) }
            val link = File(base, "project")
            Files.createSymbolicLink(link.toPath(), a.toPath())
            val p = GodotAutoloads.pinnedPreflight(link)
            assertEquals(GodotAutoloads.Verdict.Clean, p.verdict)
            assertEquals(emptyList<String>(), p.pin.changed())
            Files.delete(link.toPath())
            Files.createSymbolicLink(link.toPath(), b.toPath())
            assertTrue(p.pin.changed().toString(), GodotAutoloads.PIN_ROOT in p.pin.changed())
        } finally { base.deleteRecursively() }
    }

    @Test fun aFileReadTwiceWithTwoAnswersInOneCheckIsAlwaysAChange() {
        val pin = GodotAutoloads.Pin()
        var answer = "a"
        pin.observe("k", "res://torn.gd") { answer to Unit }
        answer = "b"
        pin.observe("k", "res://torn.gd") { answer to Unit }
        answer = "a"
        assertEquals("the first answer is back, but the verdict saw both", listOf("res://torn.gd"), pin.changed())
    }
}
