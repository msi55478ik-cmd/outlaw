package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-3 critic SHOULD 1 (the full-script card escapes invisible marks) and SHOULD 4 (computed save paths ask). */
class GodotR4Test {
    private val target = object : GodotTarget {
        override suspend fun connect(context: ToolContext): GodotConnect = GodotConnect.Unavailable("no bridge in this test", "x")
        override fun broken(reply: GodotReply, client: GodotBridgeClient?) {}
    }

    @Test fun theFullScriptCardShowsInvisibleMarksAsEscapes() = runBlocking<Unit> {
        val root = Files.createTempDirectory("gdr4").toFile()
        try {
            val ctx = ToolContext("r", "p", "jeu", root, "/root/projects/jeu")
            val content = "extends Node\nfunc _ready():\n\tOS.execute(\"ls\", []) # \u202Eok\u200B\n"
            val call = ToolCall("w1", GodotTools.WRITE_SCRIPT, JSONObject().put("path", "res://a.gd").put("content", content).toString())
            val p = GodotWriteScriptTool(target).preview(call, ctx)
            val shown = p.commandOrPath + (p.diffPreview ?: "")
            assertFalse(shown, shown.contains('\u202E') || shown.contains('\u200B'))
            assertTrue(shown, shown.contains("\\u202E") && shown.contains("\\u200B"))
        } finally { root.deleteRecursively() }
    }

    // R5 (critic R4 MUST 4, Guest wants fewer approvals): R4 made every computed save path ask; that flagged ordinary
    // games (config.save(SAVE_PATH)). Now a computed save stays automatic, a literal res:// save and a climbing load ask.
    @Test fun computedSavesStayAutomaticButClimbingLoadsAsk() {
        for (src in listOf(
            "var c = ConfigFile.new()\n\tc.save(path)",
            "var img = Image.new()\n\timg.save_png(p)",
            "var c = ConfigFile.new()\n\tc.save(\"user://\" + name)",
        )) assertTrue(src, GodotScriptRisk.scan("extends Node\nfunc f(path, p, name):\n\t$src\n").isEmpty())
        for (src in listOf(
            "var s = load(\"res://scenes/\" + \"../x.gd\")",
            "var c = ConfigFile.new()\n\tc.save(\"res://override.cfg\")",
        )) assertTrue(src, GodotScriptRisk.Kind.FILES in GodotScriptRisk.scan("extends Node\nfunc f(path, p, name):\n\t$src\n"))
    }

    @Test fun aPlainUserSaveStaysAutomatic() {
        assertTrue(GodotScriptRisk.scan("extends Node\nfunc f():\n\tvar c = ConfigFile.new()\n\tc.save(\"user://settings.cfg\")\n").isEmpty())
    }

    @Test fun moreInvisibleMarksAreEscaped() {
        val v = GodotTools.visible("a\u2028b\uDB40\uDC41c\uFE0Fd\re\r\nf")
        assertTrue(v, v.contains("\\u2028") && v.contains("\\uE0041") && v.contains("\\uFE0F") && v.contains("\\u000D"))
        assertTrue("a CRLF line end stays as it is", v.endsWith("e\r\nf"))
    }
}
