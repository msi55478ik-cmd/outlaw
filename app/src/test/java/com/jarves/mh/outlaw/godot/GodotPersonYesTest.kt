package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ClearedPerCall
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-2 steer: `approved` reaches Godot ONLY after a real yes from the person through the gate (a card tap in Outlaw:
 * ClearedPerCall.personSaidYes for THIS call; since round 3 never a notification yes, see GodotApprovalR3Test). Not from the access class, not from Auto, not from a
 * « Toujours » rule, not from a yes given to another call.
 */
class GodotPersonYesTest {
    private val root: File = Files.createTempDirectory("gdyes").toFile()
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val bridge = FakeGodotBridge().apply { handler = { r ->
        if (r.optString("cmd") == "approval_preview") FakeGodotBridge.ok(JSONObject().put("approval_id", "d".repeat(64)).put("showable", true)
            .put("files", org.json.JSONArray().put(JSONObject().put("path", "res://g.gd").put("text", "OS.execute(\"ls\", [])"))))
        else FakeGodotBridge.ok(JSONObject().put("parse", "ok").put("errors", org.json.JSONArray()))
    } }
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = GodotConnect.Ready(bridge.client())
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
    }

    @After fun tearDown() { bridge.close(); root.deleteRecursively() }

    private val risky = ToolCall("c7", GodotTools.WRITE_SCRIPT,
        JSONObject().put("path", "res://a.gd").put("content", "func _ready():\n\tOS.execute(\"ls\", [])\n").toString())
    private val asked = ToolCall("c8", GodotTools.RUN, JSONObject().put("seconds", 1).put("needs_approval", "the game uses OS").toString())

    private fun lastApproved() = bridge.requests.last().getJSONObject("params").let { it.optBoolean("approved", false) || it.has("approved_id") }

    @Test fun noGateContextMeansNoApproved() = runBlocking<Unit> {
        GodotWriteScriptTool(target).run(risky, ctx)
        assertFalse("a NETWORK/DESTRUCTIVE access class alone is not a yes", lastApproved())
        GodotRunTool(target).run(asked, ctx)
        assertFalse(lastApproved())
    }

    @Test fun aGateClearanceWithoutAPersonIsNotAYes() = runBlocking<Unit> {
        // Auto, or a « Toujours » rule: the loop cleared the call but nobody tapped
        withContext(ClearedPerCall(risky, personSaidYes = false)) { GodotWriteScriptTool(target).run(risky, ctx) }
        assertFalse(lastApproved())
    }

    @Test fun aPersonsYesForThisVeryCallIsTheOnlyApproved() = runBlocking<Unit> {
        withContext(ClearedPerCall(risky, personSaidYes = true)) { GodotWriteScriptTool(target).run(risky, ctx) }
        assertTrue(lastApproved())
        val run = GodotRunTool(target)
        run.preview(asked, ctx)   // r3 MUST 3: the yes is given on the card that showed the flagged files
        withContext(ClearedPerCall(asked, personSaidYes = true)) { run.run(asked, ctx) }
        assertTrue(lastApproved())
    }

    @Test fun aYesGivenToAnotherCallDoesNotCarryOver() = runBlocking<Unit> {
        val other = ToolCall("c7", GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://a.gd").put("content", "pass").toString())
        withContext(ClearedPerCall(other, personSaidYes = true)) { GodotWriteScriptTool(target).run(risky, ctx) }
        assertFalse("same id, different arguments", lastApproved())
    }

    @Test fun riskyPreviewsNeverOfferToujours() = runBlocking<Unit> {
        assertFalse(GodotWriteScriptTool(target).preview(risky, ctx).canAlwaysAllow)
        assertFalse(GodotRunTool(target).preview(asked, ctx).canAlwaysAllow)
    }
}
