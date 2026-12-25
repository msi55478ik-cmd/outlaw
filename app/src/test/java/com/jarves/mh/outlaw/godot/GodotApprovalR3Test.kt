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
 * Round-3 critic MUST 1 and MUST 2 (v22-gd R2 report). The bridge's guard is lifted only by a person's own tap, in
 * Outlaw, on a card that showed the flagged code:
 * - MUST 1: a yes on a plain card (a run, a screenshot, an open_scene, a clean write: nothing flagged was shown) never
 *   sends `approved` / `approved_id`; the bridge then scans as usual.
 * - MUST 2: a yes from the notification (it shows only the start of the request) never lifts the guard for a call that
 *   needed one; nothing is sent and the reply is « Script long : approuve-le sur la carte ».
 */
class GodotApprovalR3Test {
    private val root: File = Files.createTempDirectory("gdr3").toFile()
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val bridge = FakeGodotBridge().apply {
        handler = { req ->
            when (req.optString("cmd")) {
                "approval_preview" -> FakeGodotBridge.ok(JSONObject().put("approval_id", "a".repeat(64)).put("showable", true)
                    .put("kinds", JSONArray().put("process"))
                    .put("files", JSONArray().put(JSONObject().put("path", "res://a.gd").put("text", "func _ready():\n\tOS.execute(\"ls\", [])\n"))))
                "screenshot" -> FakeGodotBridge.ok(JSONObject().put("png_base64", java.util.Base64.getEncoder().encodeToString(byteArrayOf(-119, 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))).put("width", 1).put("height", 1))
                else -> FakeGodotBridge.ok(JSONObject().put("parse", "ok").put("errors", JSONArray()).put("errors_count", 0))
            }
        }
    }
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = GodotConnect.Ready(bridge.client())
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
    }

    @After fun tearDown() { bridge.close(); root.deleteRecursively() }

    private fun sent(cmd: String) = bridge.requests.filter { it.optString("cmd") == cmd }
    private fun lifted(cmd: String) = sent(cmd).any { it.getJSONObject("params").let { p -> p.optBoolean("approved", false) || p.has("approved_id") } }

    private fun call(id: String, tool: String, args: JSONObject) = ToolCall(id, tool, args.toString())

    // ---------------------------------------------------------------- MUST 1: a plain card's yes is not an approval
    @Test fun aYesOnAPlainRunCardDoesNotLiftTheGuard() = runBlocking<Unit> {
        val plain = call("r1", GodotTools.RUN, JSONObject().put("seconds", 1))
        withContext(ClearedPerCall(plain, personSaidYes = true)) { GodotRunTool(target).run(plain, ctx) }
        assertTrue("the run reached the bridge", sent("run_scene").isNotEmpty())
        assertFalse("a plain « Godot · run » card showed no flagged code: no approved", lifted("run_scene"))
    }

    @Test fun aYesOnAPlainOpenSceneCardDoesNotLiftTheGuard() = runBlocking<Unit> {
        val plain = call("e1", GodotTools.EDIT, JSONObject().put("op", "open_scene").put("path", "res://main.tscn"))
        withContext(ClearedPerCall(plain, personSaidYes = true)) { GodotEditTool(target).run(plain, ctx) }
        assertTrue(sent("open_scene").isNotEmpty())
        assertFalse("a plain open_scene card: the bridge must still scan the scene", lifted("open_scene"))
    }

    @Test fun aYesOnAPlainScreenshotCardDoesNotLiftTheGuard() = runBlocking<Unit> {
        val plain = call("s1", GodotTools.SCREENSHOT, JSONObject().put("path", "res://main.tscn"))
        withContext(ClearedPerCall(plain, personSaidYes = true)) { GodotScreenshotTool(target).run(plain, ctx) }
        assertTrue(sent("screenshot").isNotEmpty())
        assertFalse(lifted("screenshot"))
    }

    @Test fun aYesOnAPlainWriteCardDoesNotLiftTheGuard() = runBlocking<Unit> {
        // Demander mode: a clean script inside res:// is a WRITE card (a diff), not the full-script approval card.
        val plain = call("w1", GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://ok.gd").put("content", "extends Node\nfunc _ready():\n\tprint(1)\n"))
        withContext(ClearedPerCall(plain, personSaidYes = true)) { GodotWriteScriptTool(target).run(plain, ctx) }
        assertTrue(sent("write_file").isNotEmpty())
        assertFalse("the bridge scans a plainly approved write itself", lifted("write_file"))
    }

    @Test fun theFullScriptCardYesStillApprovesThatScript() = runBlocking<Unit> {
        val risky = call("w2", GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://a.gd").put("content", "func _ready():\n\tOS.execute(\"ls\", [])\n"))
        withContext(ClearedPerCall(risky, personSaidYes = true)) { GodotWriteScriptTool(target).run(risky, ctx) }
        assertTrue("the card showed the whole script: its yes approves exactly that content", lifted("write_file"))
    }

    // ---------------------------------------------------------------- MUST 2: a notification yes never lifts the guard
    @Test fun aNotificationYesNeverSendsAFlaggedScript() = runBlocking<Unit> {
        // Under 600 characters, invisible marks, a risky tail: the shade could even show it, it still does not count.
        val code = "extends Node\n\u200B\u200B\u200B\u200B\u200B\u200B\u200B\u200B\nfunc _ready():\n\tprint(\"hi\")\n\tOS.execute(\"ls\", [])\n"
        assertTrue(code.length < 600)
        val risky = call("n1", GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://a.gd").put("content", code))
        val out = withContext(ClearedPerCall(risky, personSaidYes = true, viaNotification = true)) { GodotWriteScriptTool(target).run(risky, ctx) }
        assertEquals("not even sent", 0, sent("write_file").size)
        assertTrue(out.isError)
        assertEquals(GodotTexts.current.seeCard, out.summary)
    }

    @Test fun aNotificationYesNeverApprovesAFlaggedRun() = runBlocking<Unit> {
        val asked = call("n2", GodotTools.RUN, JSONObject().put("seconds", 1).put("needs_approval", "the game uses OS"))
        GodotRunTool(target).preview(asked, ctx)
        val out = withContext(ClearedPerCall(asked, personSaidYes = true, viaNotification = true)) { GodotRunTool(target).run(asked, ctx) }
        assertFalse(lifted("run_scene"))
        assertEquals(GodotTexts.current.seeCard, out.summary)
    }

    @Test fun aNotificationYesNeverApprovesAFlaggedSceneOrExport() = runBlocking<Unit> {
        val edit = call("n3", GodotTools.EDIT, JSONObject().put("op", "open_scene").put("path", "res://m.tscn").put("needs_approval", "uses OS"))
        GodotEditTool(target).preview(edit, ctx)
        val o1 = withContext(ClearedPerCall(edit, personSaidYes = true, viaNotification = true)) { GodotEditTool(target).run(edit, ctx) }
        assertFalse(lifted("open_scene"))
        assertEquals(GodotTexts.current.seeCard, o1.summary)
        val shot = call("n4", GodotTools.SCREENSHOT, JSONObject().put("needs_approval", "uses OS"))
        GodotScreenshotTool(target).preview(shot, ctx)
        val o2 = withContext(ClearedPerCall(shot, personSaidYes = true, viaNotification = true)) { GodotScreenshotTool(target).run(shot, ctx) }
        assertFalse(lifted("screenshot"))
        assertEquals(GodotTexts.current.seeCard, o2.summary)
    }

    @Test fun aPlainNotificationYesStillRunsAPlainCall() = runBlocking<Unit> {
        // Nothing flagged, nothing to lift: a plain run approved from the notification just runs (scanned by the bridge).
        val plain = call("n5", GodotTools.RUN, JSONObject().put("seconds", 1))
        withContext(ClearedPerCall(plain, personSaidYes = true, viaNotification = true)) { GodotRunTool(target).run(plain, ctx) }
        assertTrue(sent("run_scene").isNotEmpty())
        assertFalse(lifted("run_scene"))
    }
}
