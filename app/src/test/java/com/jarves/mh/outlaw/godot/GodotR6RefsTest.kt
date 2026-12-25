package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round 6, critic R5 MUST 2: literal spellings Godot 4.7.2 accepts (each checked on the real binary: the referred
 * script's static initialiser ran) must be followed by the pre-flight and by the bridge alike: raw strings r"…" / r'…',
 * triple quotes, preload(CONST) through a same-file const, preload inside a script built into a scene (escaped quotes),
 * and a tag carrying an array before path=. What the check cannot follow (a const built by an expression, a computed
 * preload, an unknown name) asks with nothing approvable. The bridge's patterns are the same strings (parity test).
 */
class GodotR6RefsTest {
    private val flagged = "extends Node\nfunc _init():\n\tOS.execute(\"ls\", [])\n"
    private val clean = "extends Node\nvar score := 0\n"

    private fun verdict(root: String, files: Map<String, String>): GodotAutoloads.Verdict {
        val dir = Files.createTempDirectory("gdr6r").toFile()
        try {
            File(dir, "project.godot").writeText("config_version=5\n[application]\nconfig/name=\"t\"\n\n[autoload]\nA=\"*$root\"\n")
            for ((p, t) in files) File(dir, p).apply { parentFile?.mkdirs() }.writeText(t)
            return GodotAutoloads.preflight(dir)
        } finally { dir.deleteRecursively() }
    }

    private val q3 = "\"\"\""

    @Test fun everyLiteralSpellingIsFollowed() {
        for (a in listOf(
            "extends r\"res://m.gd\"\n",
            "extends Node\nconst X = preload(r\"res://m.gd\")\n",
            "extends Node\nconst X = preload(R'res://m.gd')\n",
            "extends ${q3}res://m.gd$q3\n",
            "extends Node\nconst X = preload(${q3}res://m.gd$q3)\n",
            "extends Node\nconst X = preload('''res://m.gd''')\n",
            "extends Node\nconst P = \"res://m.gd\"\nconst X = preload(P)\n",
            "extends Node\nconst P: String = r\"res://m.gd\" # where it lives\nconst X = preload( P )\n",
            "extends Node\nconst P := \"res://m.gd\"; const X = preload(P)\n",
            "extends Node\nvar x = load(\"res://m.gd\", \"\", ResourceLoader.CACHE_MODE_REUSE)\n",
        )) {
            val v = verdict("res://a.gd", mapOf("a.gd" to a, "m.gd" to flagged))
            assertTrue(a + " -> " + v, v is GodotAutoloads.Verdict.Flagged && v.files.any { it.path == "res://m.gd" })
        }
    }

    @Test fun aScriptBuiltIntoASceneIsFollowedThroughItsEscapes() {
        val scene = "[gd_scene format=3]\n\n[sub_resource type=\"GDScript\" id=\"1\"]\nscript/source = \"extends Node\nconst X = preload(\\\"res://m.gd\\\")\n\"\n\n[node name=\"R\" type=\"Node\"]\nscript = SubResource(\"1\")\n"
        val v = verdict("res://a.tscn", mapOf("a.tscn" to scene, "m.gd" to flagged))
        assertTrue(v.toString(), v is GodotAutoloads.Verdict.Flagged && v.files.any { it.path == "res://m.gd" })
        // a built-in script asks on its own (the scan names GDScript); the walk itself adds nothing for a clean target
        val clean2 = scene.replace("res://m.gd", "res://c.gd")
        val v2 = verdict("res://a.tscn", mapOf("a.tscn" to clean2, "c.gd" to clean))
        assertTrue(v2.toString(), v2 is GodotAutoloads.Verdict.Flagged && v2.files.map { it.path } == listOf("res://a.tscn"))
    }

    @Test fun aTagWithAnArrayBeforePathIsRead() {
        val scene = "[gd_scene format=3]\n\n[ext_resource type=\"Script\" extra=[1, \"]\", [2]] path=\"res://m.gd\" id=\"1\"]\n\n[node name=\"R\" type=\"Node\"]\nscript = ExtResource(\"1\")\n"
        val v = verdict("res://a.tscn", mapOf("a.tscn" to scene, "m.gd" to flagged))
        assertTrue(v.toString(), v is GodotAutoloads.Verdict.Flagged)
    }

    @Test fun whatCannotBeFollowedAsksWithNothingApprovable() {
        for (a in listOf(
            "extends Node\nconst P = \"res://\" + \"m.gd\"\nconst X = preload(P)\n",
            "extends Node\nconst X = preload(\"res://\" + \"m.gd\")\n",
            "extends Node\nconst X = preload(NOWHERE)\n",
            "extends Node\nconst X = preload(r\"user://m.gd\")\n",
        )) {
            val v = verdict("res://a.gd", mapOf("a.gd" to a, "m.gd" to flagged))
            assertTrue(a + " -> " + v, v is GodotAutoloads.Verdict.Unresolved)
        }
    }

    @Test fun ordinaryCodeStillAsksNothing() {
        for (a in listOf(
            "extends Node\nfunc level(n):\n\treturn load(\"res://levels/\" + str(n) + \".tscn\")\n",
            "extends Node\nvar help = \"use preload(x) to cache a scene\"\n",
            "extends Node\nconst SCENE = \"res://c.tscn\"\nconst S = preload(SCENE)\n",
            "extends Node\n# const X = preload(SOMETHING)\nvar y = 1\n",
        )) assertEquals(a, GodotAutoloads.Verdict.Clean, verdict("res://a.gd", mapOf("a.gd" to a, "c.tscn" to "[gd_scene format=3]\n\n[node name=\"R\" type=\"Node\"]\n")))
    }

    @Test fun theFilesRuleSeesRawAndTripleQuotes() {
        assertTrue(GodotScriptRisk.Kind.FILES in GodotScriptRisk.scan("extends Node\nvar s = load(r\"/abs/x.gd\")\n"))
        assertTrue(GodotScriptRisk.Kind.FILES in GodotScriptRisk.scan("extends Node\nvar s = load(${q3}user://x.gd$q3)\n"))
        assertFalse(GodotScriptRisk.Kind.FILES in GodotScriptRisk.scan("extends Node\nvar s = load(${q3}res://x.gd$q3)\n"))
        assertFalse(GodotScriptRisk.Kind.FILES in GodotScriptRisk.scan("extends Node\nvar s = load(r\"res://x.gd\")\n"))
    }

    /** The bridge's reference patterns are the same strings as the pre-flight's (both walk the same graph). */
    @Test fun theBridgeReferencePatternsEqualThePreflights() {
        val text = listOfNotNull(System.getenv("OUTLAW_SRC_MAIN")?.let { "$it/../assets" }, "app/src/main/assets", "src/main/assets")
            .map { File(it, "godot/outlaw_godot_bridge.gd") }.first { it.isFile }.readText()
        val consts = Regex("""(?m)^const (REF_\w+) := "((?:[^"\\]|\\.)*)"$""").findAll(text).associate { it.groupValues[1] to unescapeGd(it.groupValues[2]) }
        assertEquals(GodotAutoloads.REF_PATTERNS.keys, consts.keys)
        for ((k, v) in GodotAutoloads.REF_PATTERNS) assertEquals(k, v, consts[k])
    }

    private fun unescapeGd(s: String): String {
        val b = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) { b.append(when (val n = s[i + 1]) { 'n' -> '\n'; 't' -> '\t'; else -> n }); i += 2 } else b.append(s[i++])
        }
        return b.toString()
    }
}
