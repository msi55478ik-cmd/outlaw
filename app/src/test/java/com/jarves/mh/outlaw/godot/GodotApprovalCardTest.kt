package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Steer 2: the approval card shows the WHOLE script, or Outlaw refuses a script longer than the card can show. */
class GodotApprovalCardTest {
    private val root: File = Files.createTempDirectory("gdcard").toFile()
    private val ctx = ToolContext("run1", "p1", "jeu", root, "/root/projects/jeu")
    private val bridge = FakeGodotBridge()
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = GodotConnect.Ready(bridge.client())
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
    }

    @After fun tearDown() { bridge.close(); root.deleteRecursively() }

    private fun write(content: String) = ToolCall("c1", GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://risky.gd").put("content", content).toString())

    @Test fun aRiskyScriptIsShownWholeOnTheCard() = runBlocking<Unit> {
        // 3,000 characters: the old card cut at 1,500, so the OS.execute at the end was never on screen
        val content = "extends Node\n" + "# filler line to push the call down the file\n".repeat(64) + "func _ready():\n\tOS.execute(\"rm\", [\"-rf\", \"/sdcard\"])\n"
        assertTrue(content.length in 2_000..GodotTools.MAX_APPROVED_CHARS)
        val p = GodotWriteScriptTool(target).preview(write(content), ctx)
        val shown = p.commandOrPath + (p.diffPreview ?: "")
        assertTrue("the whole script, the last line included", shown.contains(content))
        assertTrue(shown.contains("OS.execute(\"rm\""))
        assertFalse(p.canAlwaysAllow)
    }

    @Test fun aRiskyScriptTooLongForTheCardIsRefusedWithoutReachingGodot() = runBlocking<Unit> {
        val content = "extends Node\nfunc _ready():\n\tOS.execute(\"ls\", [])\n" + "# x\n".repeat(4_000)
        assertTrue(content.length > GodotTools.MAX_APPROVED_CHARS)
        val t = GodotWriteScriptTool(target)
        val p = t.preview(write(content), ctx)
        assertFalse("never a cut-down script on the card", (p.commandOrPath + (p.diffPreview ?: "")).contains("OS.execute"))
        val out = t.run(write(content), ctx)
        assertTrue(out.isError)
        assertEquals(GodotTexts.current.tooLong, out.summary)
        Thread.sleep(50)
        assertTrue(bridge.requests.isEmpty())
    }

    @Test fun aPlainWriteShowsEveryLineAsANewFileDiff() = runBlocking<Unit> {
        val content = (1..300).joinToString("\n") { "var v$it := $it" }
        val c = ToolCall("c1", GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://plain.gd").put("content", content).toString())
        val d = GodotWriteScriptTool(target).preview(c, ctx).diffPreview.orEmpty()
        assertTrue(d.startsWith("--- /dev/null"))
        assertTrue(d.contains("+var v1 := 1\n") && d.contains("+var v300 := 300\n"))
    }

    @Test fun kindsAreNamedInPlainWords() {
        val t = GodotTexts()
        assertEquals("lance des programmes", t.kindName("process"))
        assertEquals("brand_new_kind", t.kindName("brand_new_kind"))
    }

    @Test fun aRunRetryCardShowsTheFlaggedFilesThatWouldRunWhole() = runBlocking<Unit> {
        // r3 MUST 3 replaced the per-project cache of flagged lines (8 snippets, possibly another call's): the retry card
        // asks the bridge what it flags now and shows every such file whole.
        val evil = "extends Node\nfunc _ready():\n\tprint(1)\n\tOS.execute(\"sh\", [])\n"
        bridge.handler = { r ->
            if (r.optString("cmd") == "approval_preview") FakeGodotBridge.ok(JSONObject().put("approval_id", "e".repeat(64)).put("showable", true)
                .put("files", org.json.JSONArray().put(JSONObject().put("path", "res://evil.gd").put("text", evil))))
            else FakeGodotBridge.err("needs_approval", "flagged", JSONObject().put("kinds", org.json.JSONArray().put("process")))
        }
        val run = GodotRunTool(target)
        assertTrue(run.run(ToolCall("c1", GodotTools.RUN, "{}"), ctx).isError)
        val retry = ToolCall("c2", GodotTools.RUN, JSONObject().put("needs_approval", "le jeu lance un outil").toString())
        val p = run.preview(retry, ctx)
        val shown = p.commandOrPath + (p.diffPreview ?: "")
        assertTrue(shown, shown.contains("res://evil.gd") && shown.contains(evil.trimEnd()))
        assertFalse(p.canAlwaysAllow)
    }
}
