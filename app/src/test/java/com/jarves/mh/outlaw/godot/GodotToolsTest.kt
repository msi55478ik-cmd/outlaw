package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.AutoLine
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2 « Godot dans Outlaw »: the godot_* tools against a fake bridge — access per call, what goes on the wire, outcomes. */
class GodotToolsTest {
    private val root: File = Files.createTempDirectory("gdtools").toFile()
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val bridge = FakeGodotBridge()
    private val broken = mutableListOf<GodotReply>()

    private val target = object : GodotTarget {
        var unavailable: GodotConnect.Unavailable? = null
        override suspend fun connect(context: ToolContext): GodotConnect = unavailable ?: GodotConnect.Ready(bridge.client())
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) { broken += reply }
    }

    private fun call(name: String, args: JSONObject) = ToolCall("c1", name, args.toString())

    /** Runs [block] as the loop does after the person tapped yes on THIS call's card. */
    private suspend fun <T> yes(c: ToolCall, block: suspend () -> T): T =
        kotlinx.coroutines.withContext(com.jarves.mh.outlaw.tool.ClearedPerCall(c, personSaidYes = true)) { block() }

    @After fun tearDown() { bridge.close(); root.deleteRecursively() }

    @Test fun everyToolIsOfferedWithItsAccess() {
        val tools = GodotTools.tools(target, mapOf("local" to fakeExporter()))
        assertEquals(GodotTools.NAMES, tools.map { it.spec.name }.toSet())
        val by = tools.associateBy { it.spec.name }
        assertEquals(ToolAccess.READ, by.getValue(GodotTools.PROJECT_INFO).spec.access)
        assertEquals(ToolAccess.READ, by.getValue(GodotTools.SCENE_TREE).spec.access)
        assertEquals(ToolAccess.WRITE, by.getValue(GodotTools.EDIT).spec.access)
        assertEquals(ToolAccess.EXEC, by.getValue(GodotTools.EXPORT).spec.access)
        tools.forEach { JSONObject(it.spec.parametersSchema) }
        assertTrue(by.getValue(GodotTools.WRITE_SCRIPT) is AutoLine && by.getValue(GodotTools.EDIT) is AutoLine)
    }

    @Test fun aCleanScriptInsideTheProjectIsAutoAndWritesWithoutApproved() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("path", "res://player.gd").put("parse", "ok")) }
        val t = GodotWriteScriptTool(target)
        val c = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://player.gd").put("content", "extends Node2D\nfunc _ready():\n\tprint(1)\n"))
        assertEquals(ToolAccess.WRITE, t.accessFor(c))
        assertTrue(t.preview(c, ctx).canAlwaysAllow)
        val out = t.run(c, ctx)
        assertFalse(out.content, out.isError)
        assertEquals(listOf("godot/player.gd"), out.changedPaths)
        val req = bridge.requests.single()
        assertEquals("write_file", req.getString("cmd"))
        assertFalse(req.getJSONObject("params").has("approved"))
    }

    @Test fun riskyScriptsAskFirstAndThenTheBridgeIsToldApproved() = runBlocking<Unit> {
        val t = GodotWriteScriptTool(target)
        val exec = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://a.gd").put("content", "func _ready():\n\tOS.execute(\"ls\", [])\n"))
        assertEquals(ToolAccess.NETWORK, t.accessFor(exec))
        assertFalse(t.preview(exec, ctx).canAlwaysAllow)
        val net = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://b.gd").put("content", "var h := HTTPRequest.new()"))
        assertEquals(ToolAccess.NETWORK, t.accessFor(net))
        val settings = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://project.godot").put("content", "x"))
        assertEquals(ToolAccess.DESTRUCTIVE, t.accessFor(settings))
        val outside = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "/etc/passwd").put("content", "x"))
        assertEquals(ToolAccess.DESTRUCTIVE, t.accessFor(outside))
        val climb = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://../x.gd").put("content", "x"))
        assertEquals(ToolAccess.DESTRUCTIVE, t.accessFor(climb))
        val text = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://notes.txt").put("content", "OS.execute is mentioned in a note"))
        assertEquals(ToolAccess.WRITE, t.accessFor(text))
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("parse", "ok")) }
        yes(exec) { t.run(exec, ctx) }   // round-2: approved only inside the person's yes for this call
        assertTrue(bridge.requests.single().getJSONObject("params").getBoolean("approved"))
    }

    @Test fun theBridgeFolderIsRefusedWithoutAsking() = runBlocking<Unit> {
        val t = GodotWriteScriptTool(target)
        val c = call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://addons/outlaw_bridge/x.gd").put("content", "x"))
        val out = t.run(c, ctx)
        assertTrue(out.isError)
        Thread.sleep(50)
        assertTrue(bridge.requests.isEmpty())
    }

    @Test fun aParseErrorIsAnErrorWithTheDetails() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("parse", "error").put("errors", org.json.JSONArray(listOf("line 2: expected indent")))) }
        val out = GodotWriteScriptTool(target).run(call(GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://p.gd").put("content", "func x():\nprint(1)")), ctx)
        assertTrue(out.isError)
        assertTrue(out.content.contains("expected indent"))
    }

    @Test fun needsApprovalFromTheBridgeTellsTheModelHowToAsk() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.err("needs_approval", "outside res://", JSONObject().put("kinds", org.json.JSONArray(listOf("files")))) }
        val out = GodotEditTool(target).run(call(GodotTools.EDIT, JSONObject().put("op", "open_scene").put("path", "res://a.tscn")), ctx)
        assertTrue(out.isError)
        assertTrue(out.content.contains("needs_approval"))
        val again = call(GodotTools.EDIT, JSONObject().put("op", "open_scene").put("path", "res://a.tscn").put("needs_approval", "the person asked"))
        assertEquals(ToolAccess.DESTRUCTIVE, GodotEditTool(target).accessFor(again))
        bridge.handler = { r -> if (r.optString("cmd") == "approval_preview") cardReply() else FakeGodotBridge.ok(JSONObject().put("scene", "res://a.tscn")) }
        bridge.requests.clear()
        GodotEditTool(target).preview(again, ctx)   // r3 MUST 3: the card shows the flagged files and holds their id
        yes(again) { GodotEditTool(target).run(again, ctx) }
        val p = bridge.requests.single { it.getString("cmd") == "open_scene" }.getJSONObject("params")
        assertEquals(CARD_ID, p.getString("approved_id"))
        assertFalse("no bare approved flag for an edit", p.has("approved"))
        assertFalse(p.has("needs_approval"))
    }

    @Test fun editPassesTheOpAsTheCommandAndRejectsUnknownOps() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("node", "Player")) }
        val out = GodotEditTool(target).run(call(GodotTools.EDIT, JSONObject().put("op", "add_node").put("parent", ".").put("type", "Sprite2D").put("name", "Player")), ctx)
        assertFalse(out.isError)
        val req = bridge.requests.single()
        assertEquals("add_node", req.getString("cmd"))
        assertEquals("Sprite2D", req.getJSONObject("params").getString("type"))
        assertFalse(req.getJSONObject("params").has("op"))
        assertTrue(GodotEditTool(target).run(call(GodotTools.EDIT, JSONObject().put("op", "shutdown")), ctx).isError)
        assertTrue(GodotEditTool(target).run(ToolCall("c", GodotTools.EDIT, "not json"), ctx).isError)
    }

    @Test fun importFromHandoffCopiesBlendersGlbIntoTheGodotProject() = runBlocking<Unit> {
        val hand = File(root, "asset_handoff").apply { mkdirs() }
        File(hand, "ship.glb").writeBytes(byteArrayOf(0x67, 0x6c, 0x54, 0x46))
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("scene", "res://assets/ship.scn")) }
        val out = GodotEditTool(target).run(call(GodotTools.EDIT, JSONObject().put("op", "import_gltf").put("from_handoff", "ship.glb")), ctx)
        assertFalse(out.content, out.isError)
        assertTrue(File(root, "godot/asset_handoff/ship.glb").isFile)
        assertEquals("res://asset_handoff/ship.glb", bridge.requests.single().getJSONObject("params").getString("path"))
        val bad = GodotEditTool(target).run(call(GodotTools.EDIT, JSONObject().put("op", "import_gltf").put("from_handoff", "../../etc/passwd")), ctx)
        assertTrue(bad.isError)
        val missing = GodotEditTool(target).run(call(GodotTools.EDIT, JSONObject().put("op", "import_gltf").put("from_handoff", "nope.glb")), ctx)
        assertTrue(missing.isError)
    }

    @Test fun aScreenshotIsSavedInTheProjectAndShownInline() = runBlocking<Unit> {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("width", 480).put("height", 270).put("png_base64", Base64.getEncoder().encodeToString(png))) }
        val out = GodotScreenshotTool(target).run(call(GodotTools.SCREENSHOT, JSONObject()), ctx)
        assertFalse(out.content, out.isError)
        val f = File(out.imagePaths.single())
        assertTrue(f.isFile && f.readBytes().contentEquals(png))
        assertFalse(out.content.contains("png_base64"))
        val rel = GodotTools.outputPath(GodotTools.SCREENSHOT, out.summary)
        assertEquals(GodotTools.SHOT_DIR + "/" + f.name, rel)
    }

    @Test fun onlyTheNewestScreenshotsAreKept() = runBlocking<Unit> {
        val png = Base64.getEncoder().encodeToString(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3, 4))
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("width", 8).put("height", 8).put("png_base64", png)) }
        repeat(GodotTools.KEEP_SHOTS + 3) { GodotScreenshotTool(target).run(call(GodotTools.SCREENSHOT, JSONObject()), ctx); Thread.sleep(2) }
        assertEquals(GodotTools.KEEP_SHOTS, File(root, GodotTools.SHOT_DIR).listFiles()!!.count { it.name.endsWith(".png") })
    }

    @Test fun noRendererSaysUsePlay() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.err("no_renderer", "headless") }
        val out = GodotScreenshotTool(target).run(call(GodotTools.SCREENSHOT, JSONObject()), ctx)
        assertTrue(out.isError)
        assertEquals(GodotTexts.current.noRenderer, out.summary)
    }

    @Test fun aCrashedBridgeIsReportedToTheEngineForARestart() = runBlocking<Unit> {
        bridge.handler = { null }
        val out = GodotSceneTreeTool(target).run(call(GodotTools.SCENE_TREE, JSONObject()), ctx)
        assertTrue(out.isError)
        assertEquals(listOf<GodotReply>(GodotReply.Dropped), broken)
    }

    @Test fun notInstalledIsSaidPlainly() = runBlocking<Unit> {
        target.unavailable = GodotConnect.Unavailable("error: Godot is not installed", "pas installé")
        val out = GodotProjectInfoTool(target).run(call(GodotTools.PROJECT_INFO, JSONObject()), ctx)
        assertTrue(out.isError)
        assertEquals("pas installé", out.summary)
    }

    @Test fun runReportsTheErrorCount() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("errors", org.json.JSONArray(listOf("a", "b"))).put("output", "hi")) }
        val out = GodotRunTool(target).run(call(GodotTools.RUN, JSONObject().put("seconds", 2)), ctx)
        assertTrue(out.summary.contains("2"))
        assertEquals(2.0, bridge.requests.single().getJSONObject("params").getDouble("seconds"), 0.0)
    }

    @Test fun exportUsesTheChosenExporterAndNamesTheFile() = runBlocking<Unit> {
        val apk = File(root, "godot/.outlaw/export/android/jeu.apk").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(2_000_000)) }
        val local = fakeExporter(GodotExportResult.Done(apk, apk.length(), "ab12", 14.0, emptyList()))
        val cloud = CloudGodotExporter(null, null)
        val tool = GodotExportTool(mapOf("local" to local, "cloud" to cloud))
        val out = tool.run(call(GodotTools.EXPORT, JSONObject().put("platform", "android")), ctx)
        assertFalse(out.content, out.isError)
        assertEquals("godot/.outlaw/export/android/jeu.apk", GodotTools.outputPath(GodotTools.EXPORT, out.summary))
        assertTrue(out.content.contains("ab12"))
        val c = tool.run(call(GodotTools.EXPORT, JSONObject().put("platform", "web").put("target", "cloud")), ctx)
        assertTrue(c.isError)
        assertEquals(GodotTexts.current.cloudNotConnected, c.summary)
        assertTrue(tool.run(call(GodotTools.EXPORT, JSONObject().put("platform", "ios")), ctx).isError)
    }

    @Test fun anApprovedFlagFromTheModelNeverReachesGodot() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.ok(JSONObject().put("scene", "res://risky.tscn")) }
        val raw = ToolCall("c", GodotTools.EDIT, """{"op":"open_scene","path":"res://risky.tscn","approved":true,"cmd":"shutdown","token":"x"}""")
        assertEquals(ToolAccess.WRITE, GodotEditTool(target).accessFor(raw))
        GodotEditTool(target).run(raw, ctx)
        val req = bridge.requests.single()
        assertEquals("open_scene", req.getString("cmd"))
        val p = req.getJSONObject("params")
        assertFalse("critic r1 MUST-2", p.has("approved"))
        assertFalse(p.has("cmd") || p.has("token"))
        assertEquals("res://risky.tscn", p.getString("path"))
    }

    @Test fun runAndScreenshotAskWhenTheModelSaysSoAndOnlyThenSendApproved() = runBlocking<Unit> {
        bridge.handler = { FakeGodotBridge.err("needs_approval", "running the game runs project code that needs your OK", JSONObject().put("kinds", org.json.JSONArray(listOf("process")))) }
        val plain = call(GodotTools.RUN, JSONObject().put("seconds", 1))
        val run = GodotRunTool(target)
        assertEquals(ToolAccess.EXEC, run.accessFor(plain))
        val out = run.run(plain, ctx)
        assertTrue(out.isError && out.content.contains("needs_approval"))
        assertFalse(bridge.requests.last().getJSONObject("params").has("approved"))
        val asked = call(GodotTools.RUN, JSONObject().put("seconds", 1).put("needs_approval", "the game saves scores with OS"))
        assertEquals(ToolAccess.DESTRUCTIVE, run.accessFor(asked))
        assertFalse(run.preview(asked, ctx).canAlwaysAllow)
        bridge.handler = { r -> if (r.optString("cmd") == "approval_preview") cardReply() else FakeGodotBridge.ok(JSONObject().put("errors", org.json.JSONArray())) }
        assertTrue(run.preview(asked, ctx).commandOrPath.contains("res://boom.gd"))
        yes(asked) { run.run(asked, ctx) }
        assertEquals(CARD_ID, bridge.requests.last().getJSONObject("params").getString("approved_id"))
        assertFalse(bridge.requests.last().getJSONObject("params").has("approved"))
        val shot = GodotScreenshotTool(target)
        assertEquals(ToolAccess.DESTRUCTIVE, shot.accessFor(call(GodotTools.SCREENSHOT, JSONObject().put("needs_approval", "x"))))
        assertEquals(ToolAccess.EXEC, shot.accessFor(call(GodotTools.SCREENSHOT, JSONObject())))
    }

    @Test fun exportPassesTheApprovalOnlyAfterAskingAndSaysWhenItIsNeeded() = runBlocking<Unit> {
        val ex = fakeExporter(GodotExportResult.NeedsApproval(listOf("editor"), "the export runs project code"))
        val tool = GodotExportTool(mapOf("local" to ex))
        val plain = call(GodotTools.EXPORT, JSONObject().put("platform", "android"))
        assertEquals(ToolAccess.EXEC, tool.accessFor(plain))
        val out = tool.run(plain, ctx)
        assertTrue(out.isError && out.content.contains("needs_approval"))
        assertEquals(null, lastApproved)
        val asked = call(GodotTools.EXPORT, JSONObject().put("platform", "android").put("needs_approval", "an editor plugin is part of the game"))
        assertEquals(ToolAccess.DESTRUCTIVE, tool.accessFor(asked))
        yes(asked) { tool.run(asked, ctx) }
        // r3 MUST 3: no flagged-code card was shown (this fake has no bridge to ask), so the yes approves nothing; the
        // card path with a real local exporter is GodotApprovalBindTest.aLocalExportYesSendsTheCardsId.
        assertEquals(null, lastApproved)
    }

    @Test fun ordinaryGameCodeIsNotFlaggedButRealRisksAre() {
        val common = "extends Node2D\nfunc _ready():\n\tvar g = get_node(\"/root/Global\")\n\tvar l = ResourceLoader.load(\"res://lvl.tscn\")\n" +
            "\tvar t = create_tween()\n\tt.kill()\n\tcall_deferred(\"start\")\n"
        assertTrue(GodotScriptRisk.scan(common).toString(), GodotScriptRisk.scan(common).isEmpty())
        assertEquals(setOf(GodotScriptRisk.Kind.PROCESS), GodotScriptRisk.scan("OS.execute(\"ls\", [])"))
        assertEquals(setOf(GodotScriptRisk.Kind.DYNAMIC), GodotScriptRisk.scan("OS.call(\"exe\" + \"cute\", \"ls\")"))
        assertEquals(setOf(GodotScriptRisk.Kind.DYNAMIC), GodotScriptRisk.scan("static func _static_init():\n\tpass"))
        assertEquals(setOf(GodotScriptRisk.Kind.FILES), GodotScriptRisk.scan("var f = FileAccess.open(\"/etc/passwd\", FileAccess.READ)"))
        // round-2 steer: FileAccess / load on user:// ask too (stricter, owner spec: a user:// script is code the scan never saw)
        assertEquals(setOf(GodotScriptRisk.Kind.FILES), GodotScriptRisk.scan("var s = load(\"user://save.gd\")"))
        assertEquals(setOf(GodotScriptRisk.Kind.FILES), GodotScriptRisk.scan("var f = FileAccess.open(\"user://save.json\", FileAccess.WRITE)"))
    }

    @Test fun outputPathOnlyAcceptsTheFixedFolders() {
        assertNull(GodotTools.outputPath(GodotTools.SCREENSHOT, "Aperçu · ../../secret.png"))
        assertNull(GodotTools.outputPath(GodotTools.SCREENSHOT, "Aperçu · .outlaw/godot/../x.png"))
        assertNull(GodotTools.outputPath("write_file", "x · .outlaw/godot/godot-1.png"))
        assertNull(GodotTools.outputPath(GodotTools.EXPORT, "x · godot/.outlaw/export/android/A B.apk"))
        assertEquals("godot/.outlaw/export/web/index.html", GodotTools.outputPath(GodotTools.EXPORT, "Prêt à jouer · 10.4 Mo · godot/.outlaw/export/web/index.html"))
    }

    private var lastApproved: String? = null

    private fun fakeExporter(result: GodotExportResult = GodotExportResult.Failed("x", "y")) = object : GodotExporter {
        override val id = "local"
        override suspend fun export(platform: GodotPlatform, context: ToolContext, debug: Boolean, approvedId: String?) = result.also { lastApproved = approvedId }
    }

    private val CARD_ID = "c".repeat(64)
    private fun cardReply() = FakeGodotBridge.ok(JSONObject().put("approval_id", CARD_ID).put("showable", true).put("kinds", org.json.JSONArray().put("process"))
        .put("files", org.json.JSONArray().put(JSONObject().put("path", "res://boom.gd").put("text", "extends Node\nfunc _ready():\n\tOS.execute(\"true\", [])\n"))))
}
