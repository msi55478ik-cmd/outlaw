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
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-3 critic MUST 3: the yes is tied to what the card showed. The card asks the bridge (approval_preview) for the
 * files it flags NOW and shows them whole, or refuses; the yes sends back the bridge's approval_id for exactly those
 * files; the bridge approves only if they still match (tested on real Godot in scripts/godot/test_bridge.py). No shared
 * per-project cache of flagged lines: a card never shows another call's lines.
 */
class GodotApprovalBindTest {
    private val root: File = Files.createTempDirectory("gdbind").toFile()
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val id = "b".repeat(64)
    @Volatile private var preview: JSONObject = JSONObject().put("approval_id", id).put("showable", true).put("kinds", JSONArray().put("process"))
        .put("files", JSONArray().put(JSONObject().put("path", "res://boom.gd").put("text", "extends Node\nfunc _ready():\n\tOS.execute(\"true\", [])\n")))
    @Volatile private var runReply: String? = null
    private val bridge = FakeGodotBridge().apply {
        handler = { req ->
            when (req.optString("cmd")) {
                "approval_preview" -> FakeGodotBridge.ok(preview)
                "run_scene" -> runReply ?: FakeGodotBridge.ok(JSONObject().put("output", JSONArray()).put("errors", JSONArray()))
                else -> FakeGodotBridge.ok(JSONObject().put("output", JSONArray()).put("errors", JSONArray()).put("parse", "ok"))
            }
        }
    }
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = GodotConnect.Ready(bridge.client())
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
    }

    @After fun tearDown() { bridge.close(); root.deleteRecursively() }

    private fun sent(cmd: String) = bridge.requests.filter { it.optString("cmd") == cmd }
    private fun asked(cid: String) = ToolCall(cid, GodotTools.RUN, JSONObject().put("seconds", 1).put("needs_approval", "the game calls OS.execute").toString())

    @Test fun theCardShowsEveryFlaggedFileWholeAndTheYesSendsItsId() = runBlocking<Unit> {
        val tool = GodotRunTool(target)
        val call = asked("b1")
        val card = tool.preview(call, ctx)
        assertEquals("project", sent("approval_preview").single().getJSONObject("params").optString("scope"))
        assertTrue(card.commandOrPath, card.commandOrPath.contains("res://boom.gd"))
        assertTrue("the whole file, not a snippet", card.commandOrPath.contains("extends Node\nfunc _ready():\n\tOS.execute(\"true\", [])"))
        assertFalse(card.canAlwaysAllow)
        withContext(ClearedPerCall(call, personSaidYes = true)) { tool.run(call, ctx) }
        val p = sent("run_scene").single().getJSONObject("params")
        assertEquals("the yes names the card it was given on", id, p.optString("approved_id"))
        assertFalse("no bare approved flag any more", p.has("approved"))
    }

    @Test fun aYesWithoutThatCardSendsNoId() = runBlocking<Unit> {
        val call = asked("b2")
        withContext(ClearedPerCall(call, personSaidYes = true)) { GodotRunTool(target).run(call, ctx) }
        assertTrue(sent("run_scene").none { it.getJSONObject("params").has("approved_id") || it.getJSONObject("params").has("approved") })
    }

    @Test fun anotherCallsCardIdDoesNotCarryOver() = runBlocking<Unit> {
        val tool = GodotRunTool(target)
        tool.preview(asked("b3"), ctx)
        val other = asked("b4")
        withContext(ClearedPerCall(other, personSaidYes = true)) { tool.run(other, ctx) }
        assertTrue(sent("run_scene").none { it.getJSONObject("params").has("approved_id") })
    }

    @Test fun aCardNeverShowsAnotherCallsLines() = runBlocking<Unit> {
        // Call A's needs_approval named a line; call B's card must show only what the bridge flags for B now.
        runReply = FakeGodotBridge.err("needs_approval", "flagged", JSONObject().put("kinds", JSONArray().put("process"))
            .put("matches", JSONArray().put(JSONObject().put("file", "res://other.gd").put("line", 3).put("text", "EVIL_LINE_FROM_A"))))
        GodotRunTool(target).run(ToolCall("a", GodotTools.RUN, JSONObject().put("seconds", 1).toString()), ctx)
        val card = GodotRunTool(target).preview(asked("b5"), ctx)
        assertFalse(card.commandOrPath, card.commandOrPath.contains("EVIL_LINE_FROM_A"))
        assertTrue(GodotTools::class.java.declaredMethods.none { it.name.startsWith("flaggedLines") || it.name.startsWith("rememberFlagged") })
    }

    @Test fun filesThatCannotBeShownWholeMeanNoYes() = runBlocking<Unit> {
        preview = JSONObject().put("approval_id", "").put("showable", false).put("kinds", JSONArray().put("dynamic"))
            .put("files", JSONArray().put(JSONObject().put("path", "res://blob.scn").put("unshowable", "binary")))
        val tool = GodotRunTool(target)
        val call = asked("b6")
        val card = tool.preview(call, ctx)
        assertTrue(card.commandOrPath, card.commandOrPath.contains(GodotTexts.current.flaggedUnshowable))
        assertTrue(card.commandOrPath.contains("res://blob.scn"))
        val out = withContext(ClearedPerCall(call, personSaidYes = true)) { tool.run(call, ctx) }
        assertTrue(out.isError)
        assertEquals("nothing runs on a yes to a card that could not show the code", 0, sent("run_scene").size)
    }

    @Test fun invisibleMarksAreShownAsEscapesOnTheCard() = runBlocking<Unit> {
        preview = JSONObject().put("approval_id", id).put("showable", true).put("kinds", JSONArray().put("process"))
            .put("files", JSONArray().put(JSONObject().put("path", "res://z.gd").put("text", "OS\u200B.execute()\u202E")))
        val card = GodotRunTool(target).preview(asked("b7"), ctx)
        assertFalse(card.commandOrPath.contains('\u200B'))
        assertFalse(card.commandOrPath.contains('\u202E'))
        assertTrue(card.commandOrPath, card.commandOrPath.contains("\\u200B"))
    }

    @Test fun editCardsAskForTheirOwnPathsAndNodes() = runBlocking<Unit> {
        val open = ToolCall("e1", GodotTools.EDIT, JSONObject().put("op", "open_scene").put("path", "res://m.tscn").put("needs_approval", "x").toString())
        GodotEditTool(target).preview(open, ctx)
        assertEquals("res://m.tscn", sent("approval_preview").last().getJSONObject("params").getJSONArray("paths").getString(0))
        val add = ToolCall("e2", GodotTools.EDIT, JSONObject().put("op", "add_node").put("type", "HTTPRequest").put("needs_approval", "x").toString())
        GodotEditTool(target).preview(add, ctx)
        assertEquals("HTTPRequest", sent("approval_preview").last().getJSONObject("params").getJSONArray("nodes").getString(0))
        withContext(ClearedPerCall(add, personSaidYes = true)) { GodotEditTool(target).run(add, ctx) }
        assertEquals(id, sent("add_node").single().getJSONObject("params").optString("approved_id"))
    }

    @Test fun aLocalExportYesSendsTheCardsId() = runBlocking<Unit> {
        val ex = GodotExportTool(mapOf("local" to LocalGodotExporter(target, null)))
        val call = ToolCall("x1", GodotTools.EXPORT, JSONObject().put("platform", "web").put("needs_approval", "uses OS").toString())
        val card = ex.preview(call, ctx)
        assertTrue(card.commandOrPath.contains("res://boom.gd"))
        withContext(ClearedPerCall(call, personSaidYes = true)) { ex.run(call, ctx) }
        assertEquals(id, sent("export").single().getJSONObject("params").optString("approved_id"))
    }
}
