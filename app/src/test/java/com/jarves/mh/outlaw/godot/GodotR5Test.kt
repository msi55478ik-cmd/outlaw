package com.jarves.mh.outlaw.godot

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round-4 critic MUST 4 (ordinary game code asks nothing) and the bridge/Kotlin rule lists staying equal. */
class GodotR5Test {
    private val normal = """
        extends Node
        const SAVE_PATH = "user://save.cfg"
        var config := ConfigFile.new()
        func _ready():
        	var p = get_node("../Player")
        	var h = ${'$'}"../HUD"
        	var a = NodePath("../AnimationPlayer")
        	var l = get_node("../../Level")
        	var t = ${'$'}AnimationTree
        	t.anim_player = NodePath("../AnimationPlayer")
        func save_game(slot):
        	config.set_value("s", "slot", slot)
        	config.save(SAVE_PATH)
        func on_quit():
        	save_game(1)
        	GameState.save_game(2)
    """.trimIndent() + "\n"

    @Test fun ordinaryGameCodeAsksNothing() {
        assertTrue(GodotScriptRisk.hits(normal).toString(), GodotScriptRisk.scan(normal).isEmpty())
        val scene = "[gd_scene format=3]\n\n[node name=\"R\" type=\"Node\"]\n\n[node name=\"AnimationTree\" type=\"AnimationTree\" parent=\".\"]\nanim_player = NodePath(\"../AnimationPlayer\")\n"
        assertTrue(GodotScriptRisk.scan(scene).isEmpty())
    }

    @Test fun fileWritesAndClimbingFilePathsStillAsk() {
        for (src in listOf(
            "ResourceSaver.save(res, path)",
            "var f = FileAccess.open(p, FileAccess.WRITE)",
            "var s = load(\"res://a/\" + \"../x.gd\")",
            "var f = FileAccess.open(\"../../etc/x\", FileAccess.READ)",
            "var d = DirAccess.open(\"res://../\")",
        )) assertTrue(src, GodotScriptRisk.Kind.FILES in GodotScriptRisk.scan("extends Node\nfunc f(res, path, p):\n\t$src\n"))
    }

    @Test fun theBridgeRuleListEqualsGodotScriptRisk() {
        val text = listOfNotNull(System.getenv("OUTLAW_SRC_MAIN")?.let { "$it/../assets" }, "app/src/main/assets", "src/main/assets")
            .map { File(it, "godot/outlaw_godot_bridge.gd") }.first { it.isFile }.readText()
        val consts = Regex("""(?m)^const (\w+) := "((?:[^"\\]|\\.)*)"$""").findAll(text).associate { it.groupValues[1] to unescape(it.groupValues[2]) }
        val body = text.substringAfter("var SCAN_RULES := [\n").substringBefore("\n]\n")
        val bridge = body.lines().map { it.trim() }.filter { it.startsWith("[") }.map { line ->
            val inner = line.removePrefix("[").removeSuffix(",").removeSuffix("]")
            val kind = Regex("""^"(\w+)",\s*""").find(inner)!!
            val scope = Regex(""",\s*"(\w+)"$""").find(inner)!!
            val expr = inner.substring(kind.range.last + 1, scope.range.first)
            val pattern = Regex(""""((?:[^"\\]|\\.)*)"|(\w+)""").findAll(expr).joinToString("") { m ->
                if (m.groupValues[2].isNotEmpty()) consts.getValue(m.groupValues[2]) else unescape(m.groupValues[1])
            }
            Triple(kind.groupValues[1], pattern, scope.groupValues[1])
        }
        assertEquals(bridge.size, GodotScriptRisk.ruleTable().size)
        bridge.zip(GodotScriptRisk.ruleTable()).forEachIndexed { i, (b, k) -> assertEquals("rule $i", b, k) }
    }

    private fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) { 'n' -> out.append('\n'); 't' -> out.append('\t'); else -> out.append(n) }
                i += 2
            } else { out.append(ch); i++ }
        }
        return out.toString()
    }
}
