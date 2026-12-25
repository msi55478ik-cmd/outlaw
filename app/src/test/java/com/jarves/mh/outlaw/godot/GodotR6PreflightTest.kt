package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round 6, critic R5 MUST 1: the autoload pre-flight reads what Godot 4.7.2 reads at start. Every form below was first
 * proved on the real binary (a marker script runs at start without the pre-flight): a top-level autoload/ key, an
 * [autoload/x] section, project.binary, application/config/project_settings_override, the uid and class caches in
 * .godot (they win over .uid sidecars and the sources), and a theme / font / bus layout / environment .tres.
 */
class GodotR6PreflightTest {
    private val flagged = "extends Node\nfunc _init():\n\tOS.execute(\"ls\", [])\n"
    private val clean = "extends Node\nvar score := 0\n"
    private val head = "config_version=5\n\n[application]\nconfig/name=\"t\"\n"

    private fun project(pg: String, files: Map<String, String> = emptyMap(), bin: Map<String, ByteArray> = emptyMap(), body: (File) -> Unit) {
        val dir = Files.createTempDirectory("gdr6").toFile()
        try {
            File(dir, "project.godot").writeText(pg)
            for ((p, t) in files) File(dir, p).apply { parentFile?.mkdirs() }.writeText(t)
            for ((p, b) in bin) File(dir, p).apply { parentFile?.mkdirs() }.writeBytes(b)
            body(dir)
        } finally { dir.deleteRecursively() }
    }

    private fun v(dir: File, exeDir: File? = null) = GodotAutoloads.preflight(dir, exeDir)
    private fun assertFlagged(msg: String, x: GodotAutoloads.Verdict) = assertTrue("$msg -> $x", x is GodotAutoloads.Verdict.Flagged)
    private fun assertUnresolved(msg: String, x: GodotAutoloads.Verdict) = assertTrue("$msg -> $x", x is GodotAutoloads.Verdict.Unresolved)

    @Test fun aTopLevelKeyAndAnAutoloadSubsectionAreAutoloads() {
        project("config_version=5\nautoload/Boom=\"*res://m.gd\"\n\n[application]\nconfig/name=\"t\"\n", mapOf("m.gd" to flagged)) { assertFlagged("top-level key", v(it)) }
        project(head + "\n[autoload/x]\nBoom=\"*res://m.gd\"\n", mapOf("m.gd" to flagged)) { assertFlagged("[autoload/x]", v(it)) }
        project(head, mapOf("m.gd" to flagged, "override.cfg" to "autoload/Boom=\"*res://m.gd\"\n")) { assertFlagged("override.cfg top-level", v(it)) }
        project(head + "\n[autoload]\nBoom.linux=\"*res://m.gd\"\n", mapOf("m.gd" to flagged)) { assertFlagged("feature tag", v(it)) }
    }

    @Test fun projectBinaryOverrideSettingAndNativeExtensionsAskWithNothingApprovable() {
        project(head, mapOf("m.gd" to flagged), bin = mapOf("project.binary" to byteArrayOf(0x45, 0x43, 0x46, 0x47))) { assertUnresolved("project.binary", v(it)) }
        for (pg in listOf(head + "config/project_settings_override=\"user://o.cfg\"\n", "config_version=5\napplication/config/project_settings_override=\"res://o.cfg\"\n",
            head + "config/project_settings_override.android=\"res://o.cfg\"\n")) {
            project(pg, mapOf("o.cfg" to "")) { assertUnresolved(pg, v(it)) }
        }
        project(head, mapOf("override.cfg" to "[application]\nconfig/project_settings_override=\"user://o.cfg\"\n")) { assertUnresolved("override in override.cfg", v(it)) }
        project(head, mapOf(".godot/extension_list.cfg" to "res://bin/native.gdextension\n")) { assertUnresolved("extension_list.cfg", v(it)) }
        project(head, mapOf(".godot/extension_list.cfg" to "\n")) { assertEquals(GodotAutoloads.Verdict.Clean, v(it)) }
        // an override.cfg next to the Godot binary is read too; Outlaw never writes one there
        val exe = Files.createTempDirectory("gdexe").toFile()
        try {
            File(exe, "override.cfg").writeText("[autoload]\nBoom=\"*res://m.gd\"\n")
            project(head, mapOf("m.gd" to flagged)) { assertUnresolved("override.cfg beside the binary", v(it, exe)) }
        } finally { exe.deleteRecursively() }
    }

    /** The cache bytes Godot 4.7.2 itself wrote for three scripts (`godot --headless --import`). */
    private val realCache: ByteArray = javaClass.classLoader!!.getResourceAsStream("godot/uid_cache_4_7_2.bin")!!.readBytes()

    @Test fun theUidCacheIsReadAsGodotWritesIt() {
        project(head) {
            File(it, ".godot").mkdirs(); File(it, ".godot/uid_cache.bin").writeBytes(realCache)
            assertEquals(mapOf("uid://do0yf2vph3hg6" to "res://sub/helper.gd", "uid://bv0gf3486gwic" to "res://a.gd", "uid://bq33j7jf6v7ia" to "res://one.gd"),
                GodotAutoloads.uidCache(it))
        }
    }

    private fun cache(vararg e: Pair<Long, String>): ByteArray {
        val b = ByteBuffer.allocate(4 + e.sumOf { 12 + it.second.length }).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(e.size); for ((id, p) in e) { b.putLong(id); b.putInt(p.length); b.put(p.toByteArray()) }
        return b.array()
    }

    @Test fun whereTheUidCacheAndTheSidecarsDisagreeBothAreWalked() {
        val id = 123456789L
        val uid = GodotAutoloads.idToText(id)
        // the sidecar names a clean script, Godot's cache names the flagged one: Godot loads the cache's
        project(head + "\n[autoload]\nA=\"*$uid\"\n", mapOf("ok.gd" to clean, "ok.gd.uid" to uid, "m.gd" to flagged), bin = mapOf(".godot/uid_cache.bin" to cache(id to "res://m.gd"))) {
            assertFlagged("cache vs sidecar", v(it))
        }
        // a uid only the cache knows resolves through it
        project(head + "\n[autoload]\nA=\"*$uid\"\n", mapOf("m.gd" to flagged), bin = mapOf(".godot/uid_cache.bin" to cache(id to "res://m.gd"))) { assertFlagged("cache only", v(it)) }
        // a cache this check cannot read: a uid reference cannot be followed
        project(head + "\n[autoload]\nA=\"*$uid\"\n", mapOf("ok.gd" to clean, "ok.gd.uid" to uid), bin = mapOf(".godot/uid_cache.bin" to byteArrayOf(9, 0, 0, 0, 1))) {
            assertUnresolved("broken cache", v(it))
        }
        // a cache naming something outside the project
        project(head + "\n[autoload]\nA=\"*$uid\"\n", mapOf("ok.gd" to clean, "ok.gd.uid" to uid), bin = mapOf(".godot/uid_cache.bin" to cache(id to "user://x.gd"))) {
            assertUnresolved("cache outside res://", v(it))
        }
    }

    private val classCache = "list=[{\n\"base\": &\"Node\",\n\"class\": &\"Helper\",\n\"icon\": \"\",\n\"is_abstract\": false,\n\"is_tool\": false,\n\"language\": &\"GDScript\",\n\"path\": \"res://m.gd\"\n}]\n"

    @Test fun theClassCacheAndOneLineDeclarationsAreFollowed() {
        project(head + "\n[autoload]\nA=\"*res://a.gd\"\n", mapOf("a.gd" to "extends Node\nstatic var h = Helper.new()\n", "h.gd" to "extends Node\nclass_name Helper\n",
            "m.gd" to flagged, ".godot/global_script_class_cache.cfg" to classCache)) { assertFlagged("class cache wins", v(it)) }
        project(head + "\n[autoload]\nA=\"*res://a.gd\"\n", mapOf("a.gd" to "extends Node\nstatic var h = Evil.new()\n",
            "e.gd" to "@icon(\"res://i.svg\") class_name Evil extends Node\nfunc _init():\n\tOS.execute(\"ls\", [])\n")) { assertFlagged("@icon(...) class_name", v(it)) }
        project(head + "\n[autoload]\nA=\"*res://a.gd\"\n", mapOf("a.gd" to "extends Node\nstatic var h = Helper.new()\n",
            ".godot/global_script_class_cache.cfg" to "list=[{\n\"class\": &\"Helper\"\n}]\n")) { assertUnresolved("class cache it cannot read", v(it)) }
        // a class_name declared twice (a backup copy): both candidates are walked instead of refusing
        project(head + "\n[autoload]\nA=\"*res://a.gd\"\n", mapOf("a.gd" to "extends Node\nvar h = Dup.new()\n", "x/d.gd" to "class_name Dup\n" + clean, "y/d.gd" to "class_name Dup\n" + clean)) {
            assertEquals(GodotAutoloads.Verdict.Clean, v(it))
        }
        project(head + "\n[autoload]\nA=\"*res://a.gd\"\n", mapOf("a.gd" to "extends Node\nvar h = Dup.new()\n", "x/d.gd" to "class_name Dup\n" + clean, "y/d.gd" to "class_name Dup\n" + flagged)) {
            assertFlagged("duplicate class, one flagged", v(it))
        }
    }

    private fun scriptedRes(type: String) = "[gd_resource type=\"$type\" format=3]\n\n[ext_resource type=\"Script\" path=\"res://m.gd\" id=\"1\"]\n\n[resource]\nscript = ExtResource(\"1\")\n"

    @Test fun startResourcesNamedInSettingsAreWalkedLikeScenes() {
        for ((sec, key, type) in listOf(Triple("gui", "theme/custom", "Theme"), Triple("gui", "theme/custom_font", "FontVariation"),
            Triple("audio", "buses/default_bus_layout", "AudioBusLayout"), Triple("rendering", "environment/defaults/default_environment", "Environment"))) {
            project("$head\n[$sec]\n$key=\"res://r.tres\"\n", mapOf("r.tres" to scriptedRes(type), "m.gd" to flagged)) { assertFlagged(key, v(it)) }
            project("$head\n[$sec]\n$key=\"res://r.tres\"\n", mapOf("r.tres" to "[gd_resource type=\"$type\" format=3]\n\n[resource]\n")) { assertEquals(key, GodotAutoloads.Verdict.Clean, v(it)) }
            project("$head\n[$sec]\n$key=\"user://r.tres\"\n") { assertUnresolved("$key user://", v(it)) }
        }
        // translations: a PackedStringArray, possibly over several lines; gettext files are data
        project("$head\n[internationalization]\nlocale/translations=PackedStringArray(\"res://fr.po\",\n\"res://t.tres\")\n", mapOf("fr.po" to "msgid \"\"\n", "t.tres" to scriptedRes("Translation"), "m.gd" to flagged)) {
            assertFlagged("translations", v(it))
        }
        project("$head\n[internationalization]\nlocale/translations=PackedStringArray(\"res://fr.po\", \"res://en.po\")\n", mapOf("fr.po" to "", "en.po" to "")) {
            assertEquals(GodotAutoloads.Verdict.Clean, v(it))
        }
        // a script embedded in the theme itself
        project("$head\n[gui]\ntheme/custom=\"res://t.tres\"\n", mapOf("t.tres" to "[gd_resource type=\"Theme\" format=3]\n\n[sub_resource type=\"GDScript\" id=\"1\"]\nscript/source = \"extends Theme\nfunc _init():\n\tOS.execute(\\\"ls\\\", [])\n\"\n\n[resource]\nscript = SubResource(\"1\")\n")) {
            assertFlagged("embedded script", v(it))
        }
    }

    /** What Outlaw itself writes, plus what an ordinary game adds: a flagged MAIN scene is not a start file (the bridge runs -s). */
    @Test fun anOrdinaryProjectStartsWithZeroAsks() = project(
        "config_version=5\n\n[application]\nconfig/name=\"Jeu\"\nrun/main_scene=\"res://main.tscn\"\nconfig/features=PackedStringArray(\"4.7\", \"GL Compatibility\")\n" +
            "config/icon=\"res://icon.svg\"\n\n[display]\nwindow/size/viewport_width=720\nwindow/stretch/mode=\"canvas_items\"\n\n[gui]\ntheme/custom=\"res://ui/theme.tres\"\n" +
            "theme/custom_font=\"res://ui/font.ttf\"\n\n[input]\njump={\n\"deadzone\": 0.5,\n\"events\": [Object(InputEventKey,\"resource_local_to_scene\":false,\"keycode\":32)]\n}\n\n" +
            "[rendering]\nrenderer/rendering_method=\"gl_compatibility\"\nrenderer/rendering_method.mobile=\"gl_compatibility\"\n",
        mapOf("main.tscn" to "[gd_scene format=3]\n\n[ext_resource type=\"Script\" path=\"res://m.gd\" id=\"1\"]\n\n[node name=\"R\" type=\"Node\"]\nscript = ExtResource(\"1\")\n",
            "m.gd" to flagged, "icon.svg" to "<svg/>", "ui/theme.tres" to "[gd_resource type=\"Theme\" format=3]\n\n[resource]\ndefault_font_size = 18\n", "ui/font.ttf" to "x"),
    ) { assertEquals(GodotAutoloads.Verdict.Clean, v(it)) }
}
