package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ClearedPerCall
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R5: flagged autoloads hold the bridge back (GodotEngine runs GodotAutoloads.preflight before the start). The tool says
 * needs_approval, the needs_approval card shows the autoload files whole, and only a person's yes on THAT card lets the
 * engine start with those exact bytes; unreadable autoloads give a card with nothing to approve.
 */
class GodotAutoloadToolsTest {
    private val root: File = Files.createTempDirectory("gdautotools").toFile()
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val proj = File(root, GodotEngine.PROJECT_DIR).apply { mkdirs() }
    private val boom = "extends Node\nfunc _init():\n\tOS.execute(\"true\", [])\n"
    private val bridge = FakeGodotBridge().apply {
        handler = { FakeGodotBridge.ok(JSONObject().put("output", JSONArray()).put("errors", JSONArray())) }
    }
    @Volatile private var approved: String? = null
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = when (val v = GodotAutoloads.preflight(proj)) {
            is GodotAutoloads.Verdict.Clean -> GodotConnect.Ready(bridge.client())
            is GodotAutoloads.Verdict.Flagged -> if (v.approvalId == approved) GodotConnect.Ready(bridge.client()) else GodotConnect.AutoloadsNeedApproval(v)
            is GodotAutoloads.Verdict.Unresolved -> GodotConnect.AutoloadsNeedApproval(v)
        }
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
        override fun approveAutoloads(id: String) { approved = id }
    }

    @After fun tearDown() { bridge.close(); root.deleteRecursively() }

    private fun autoload(value: String) = File(proj, "project.godot").writeText("config_version=5\n[autoload]\nBoom=\"$value\"\n")
    private fun plain(cid: String) = ToolCall(cid, GodotTools.RUN, JSONObject().put("seconds", 1).toString())
    private fun asked(cid: String) = ToolCall(cid, GodotTools.RUN, JSONObject().put("seconds", 1).put("needs_approval", "the autoload calls OS.execute").toString())
    private fun runs() = bridge.requests.count { it.optString("cmd") == "run_scene" }

    @Test fun aFlaggedAutoloadAsksAndOnlyTheCardYesStartsGodot() = runBlocking<Unit> {
        File(proj, "boom.gd").writeText(boom); autoload("*res://boom.gd")
        val tool = GodotRunTool(target)
        val out = tool.run(plain("a1"), ctx)
        assertTrue(out.content, out.isError && out.content.contains("needs_approval") && out.content.contains("res://boom.gd"))
        assertEquals("Godot never started", 0, runs())
        // a yes with no card for this call starts nothing
        val bare = asked("a2")
        withContext(ClearedPerCall(bare, personSaidYes = true)) { tool.run(bare, ctx) }
        assertNull(approved); assertEquals(0, runs())
        // the card shows the autoload whole; the yes on it lets the engine start with those bytes
        val call = asked("a3")
        val card = tool.preview(call, ctx)
        assertTrue(card.commandOrPath, card.commandOrPath.contains("res://boom.gd") && card.commandOrPath.contains("OS.execute(\"true\", [])"))
        assertFalse(card.canAlwaysAllow)
        withContext(ClearedPerCall(call, personSaidYes = true)) { tool.run(call, ctx) }
        assertEquals((GodotAutoloads.preflight(proj) as GodotAutoloads.Verdict.Flagged).approvalId, approved)
        assertEquals(1, runs())
        assertTrue("an autoload id is not a bridge approval id", bridge.requests.none { it.optJSONObject("params")?.has("approved_id") == true })
        // one changed byte is a new card
        File(proj, "boom.gd").appendText("#\n")
        assertTrue(tool.run(plain("a4"), ctx).content.contains("needs_approval"))
        assertEquals(1, runs())
    }

    @Test fun anUnreadableAutoloadGivesACardWithNothingToApprove() = runBlocking<Unit> {
        autoload("*user://x.gd")
        val tool = GodotRunTool(target)
        val out = tool.run(plain("u1"), ctx)
        assertTrue(out.content, out.isError && out.content.contains("cannot be checked") && out.content.contains("user://x.gd"))
        // R6 (critic R5 SHOULD): its own reason, not « binary or too long »
        assertEquals(GodotTexts.current.autoloadCantCheck, out.summary)
        assertTrue(GodotTools.autoloadCard(GodotAutoloads.preflight(proj)).first.startsWith(GodotTexts.current.autoloadCantCheck))
        val call = asked("u2")
        tool.preview(call, ctx)
        val after = withContext(ClearedPerCall(call, personSaidYes = true)) { tool.run(call, ctx) }
        assertTrue(after.content, after.isError)
        assertNull(approved); assertEquals(0, runs())
    }

    /** R6 (critic R5 SHOULD): a yes on the export card, which showed the autoload card, approves the autoload too. */
    @Test fun aYesOnTheExportCardApprovesTheAutoload() = runBlocking<Unit> {
        File(proj, "boom.gd").writeText(boom); autoload("*res://boom.gd")
        val tool = GodotExportTool(mapOf("local" to LocalGodotExporter(target, null)))
        fun exportCall(cid: String) = ToolCall(cid, GodotTools.EXPORT, JSONObject().put("platform", "web").put("needs_approval", "the autoload calls OS.execute").toString())
        val call = exportCall("e1")
        val card = tool.preview(call, ctx)
        assertTrue(card.commandOrPath, card.commandOrPath.contains("res://boom.gd") && card.commandOrPath.contains("OS.execute(\"true\", [])"))
        withContext(ClearedPerCall(call, personSaidYes = true)) { tool.run(call, ctx) }
        assertEquals((GodotAutoloads.preflight(proj) as GodotAutoloads.Verdict.Flagged).approvalId, approved)
        val exports = bridge.requests.filter { it.optString("cmd") == "export" }
        assertEquals("the export reached Godot", 1, exports.size)
        assertFalse("an autoload id is not a bridge approval id", exports.single().optJSONObject("params")?.has("approved_id") == true)
    }

    @Test fun aCleanAutoloadAsksNothing() = runBlocking<Unit> {
        File(proj, "ok.gd").writeText("extends Node\nvar score := 0\n"); autoload("*res://ok.gd")
        val out = GodotRunTool(target).run(plain("c1"), ctx)
        assertFalse(out.content, out.isError)
        assertEquals(1, runs())
    }
}
