package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R7, critic R6 MUST 1: Godot parses EVERY value of project.godot / override.cfg (and the [remap] of an .import file)
 * with its Variant parser, where Resource("…") loads a file and Object(…, "script": …) builds an object with a script.
 * Run on real Godot 4.7.2 first: in project.godot and override.cfg either form makes Godot refuse the whole file (no
 * loader is registered that early), so nothing ran; inside an .import [remap] a Resource("res://x.gd") value DID run
 * x.gd's static code. Every value is checked anyway; Godot's own input events ("script":null) stay quiet.
 */
class GodotR7SettingsValuesTest {
    private val flagged = "extends Node\nfunc _init():\n\tOS.execute(\"ls\", [])\n"
    private val head = "config_version=5\n\n[application]\nconfig/name=\"t\"\n"

    /** Byte for byte what Godot 4.7.2's ProjectSettings.save() wrote for an input map and a description. */
    private val realGodotSettings = "; Engine configuration file.\n; It's best edited using the editor UI and not directly,\n; since the parameters that go here are not all obvious.\n;\n; Format:\n;   [section] ; section goes between []\n;   param=value ; assign values to parameters\n\nconfig_version=5\n\n[application]\n\nconfig/name=\"p\"\nconfig/description=\"Load a Resource(\\\"x\\\") and an Object( here\"\nconfig/features=PackedStringArray(\"4.7\")\n\n[input]\n\njump={\n\"deadzone\": 0.2,\n\"events\": [Object(InputEventKey,\"resource_local_to_scene\":false,\"resource_name\":\"\",\"device\":16,\"window_id\":0,\"alt_pressed\":false,\"shift_pressed\":false,\"ctrl_pressed\":false,\"meta_pressed\":false,\"pressed\":false,\"keycode\":0,\"physical_keycode\":32,\"key_label\":0,\"unicode\":0,\"location\":0,\"echo\":false,\"script\":null)\n, Object(InputEventJoypadButton,\"resource_local_to_scene\":false,\"resource_name\":\"\",\"device\":0,\"button_index\":0,\"pressure\":0.0,\"pressed\":false,\"script\":null)\n, Object(InputEventMouseButton,\"resource_local_to_scene\":false,\"resource_name\":\"\",\"device\":32,\"window_id\":0,\"alt_pressed\":false,\"shift_pressed\":false,\"ctrl_pressed\":false,\"meta_pressed\":false,\"button_mask\":0,\"position\":Vector2(0, 0),\"global_position\":Vector2(0, 0),\"factor\":1.0,\"button_index\":1,\"canceled\":false,\"pressed\":false,\"double_click\":false,\"script\":null)\n]\n}\n"

    private fun v(pg: String, files: Map<String, String> = emptyMap()): GodotAutoloads.Verdict {
        val dir = Files.createTempDirectory("gdr7v").toFile()
        try {
            File(dir, "project.godot").writeText(pg)
            for ((p, t) in files) File(dir, p).apply { parentFile?.mkdirs() }.writeText(t)
            return GodotAutoloads.preflight(dir)
        } finally { dir.deleteRecursively() }
    }

    @Test fun valueRefsReadsWhatTheParserLoads() {
        GodotAutoloads.valueRefs("Resource(\"res://a.tres\")").let { assertEquals(listOf("res://a.tres"), it.paths); assertTrue(it.cannot.isEmpty()) }
        GodotAutoloads.valueRefs("[Resource(\"uid://b1\", \"res://b.tres\")]").let { assertEquals(listOf("uid://b1", "res://b.tres"), it.paths) }
        GodotAutoloads.valueRefs("Object(Node,\"script\":Resource(\"res://m.gd\"))").let {
            assertEquals(listOf("res://m.gd"), it.paths); assertEquals(1, it.cannot.size)
        }
        GodotAutoloads.valueRefs("[Object(InputEventKey,\"pressed\":false,\"script\":null)]").let { assertTrue(it.paths.isEmpty() && it.cannot.isEmpty()) }
        GodotAutoloads.valueRefs("\"say Resource(\\\"x\\\") and Object( and \\\"script\\\": 1\"").let { assertTrue("${it.paths} ${it.cannot}", it.paths.isEmpty() && it.cannot.isEmpty()) }
        assertEquals(1, GodotAutoloads.valueRefs("Resource( 1 )").cannot.size)
        assertEquals(1, GodotAutoloads.valueRefs("ExtResource(\"1\")").cannot.size)
        assertEquals(1, GodotAutoloads.valueRefs("SubResource(\"x\")").cannot.size)
        // A "script" key in a plain dictionary (no Object) is just data.
        assertTrue(GodotAutoloads.valueRefs("{\"script\": \"intro\"}").cannot.isEmpty())
    }

    @Test fun anOrdinaryProjectWithGodotsOwnInputMapStaysClean() {
        val x = v(realGodotSettings + "\n[autoload]\nG=\"*res://g.gd\"\n", mapOf("g.gd" to "extends Node\nvar score := 0\n"))
        assertTrue("$x", x is GodotAutoloads.Verdict.Clean)
        assertTrue(v(realGodotSettings) is GodotAutoloads.Verdict.Clean)
    }

    @Test fun aResourceInAnySettingIsWalked() {
        val x = v(head + "\n[custom]\nmy/thing=Resource(\"res://m.gd\")\n", mapOf("m.gd" to flagged))
        assertTrue("$x", x is GodotAutoloads.Verdict.Flagged && x.files.any { it.path == "res://m.gd" })
        val y = v(head + "\n[custom]\nmy/thing=[1, {\"k\": Resource(\"res://e.tres\")}]\n",
            mapOf("e.tres" to "[gd_resource type=\"Resource\" format=3]\n\n[ext_resource type=\"Script\" path=\"res://m.gd\" id=\"1\"]\n\n[resource]\nscript = ExtResource(\"1\")\n", "m.gd" to flagged))
        assertTrue("$y", y is GodotAutoloads.Verdict.Flagged)
        val z = v(head + "\n[custom]\nmy/thing=Resource(\"user://m.gd\")\n")
        assertTrue("$z", z is GodotAutoloads.Verdict.Unresolved && z.entries.any { it.startsWith("custom/my/thing=Resource(") })
    }

    @Test fun anObjectWithAScriptCannotBeChecked() {
        val ev = "\n[input]\njump={\n\"deadzone\": 0.5,\n\"events\": [Object(InputEventKey,\"pressed\":false,\"script\":Resource(\"res://ok.gd\"))\n]\n}\n"
        val x = v(head + ev, mapOf("ok.gd" to "extends Node\n"))
        assertTrue("$x", x is GodotAutoloads.Verdict.Unresolved && x.entries.any { it.startsWith("input/jump=Object(") })
    }

    @Test fun overrideCfgValuesToo() {
        val dir = Files.createTempDirectory("gdr7o").toFile()
        try {
            File(dir, "project.godot").writeText(head)
            File(dir, "override.cfg").writeText("[custom]\nx=Object(Node,\"script\":Resource(\"res://m.gd\"))\n")
            File(dir, "m.gd").writeText(flagged)
            assertTrue(GodotAutoloads.preflight(dir) is GodotAutoloads.Verdict.Unresolved)
        } finally { dir.deleteRecursively() }
    }

    /** Run on 4.7.2: a Resource("res://m.gd") value inside an autoload image's .import [remap] ran m.gd at start. */
    @Test fun anImportFilesValuesAreCheckedTheSameWay() {
        val remap = "[remap]\n\nimporter=\"texture\"\ntype=\"CompressedTexture2D\"\npath=\"res://.godot/imported/p.png-0a.ctex\"\n"
        val auto = head + "\n[autoload]\nP=\"*res://p.png\"\n"
        val x = v(auto, mapOf("p.png" to "x", "p.png.import" to remap + "x=Resource(\"res://m.gd\")\n", "m.gd" to flagged))
        assertTrue("$x", x is GodotAutoloads.Verdict.Flagged && x.files.any { it.path == "res://m.gd" })
        val y = v(auto, mapOf("p.png" to "x", "p.png.import" to remap + "\n[params]\nnodes/root=Object(Node,\"script\":Resource(\"res://m.gd\"))\n", "m.gd" to flagged))
        assertTrue("$y", y is GodotAutoloads.Verdict.Unresolved && y.entries.any { it.contains("p.png.import") })
        val z = v(auto, mapOf("p.png" to "x", "p.png.import" to remap + "x=Resource(\"user://m.gd\")\n"))
        assertTrue("$z", z is GodotAutoloads.Verdict.Unresolved)
        assertTrue(v(auto, mapOf("p.png" to "x", "p.png.import" to remap)) is GodotAutoloads.Verdict.Clean)
    }
}
