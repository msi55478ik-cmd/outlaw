package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R7: critic R6 SHOULD 1 (the model is told the real source of a « can't check », not always [autoload]) and NIT 1
 * (the card never shows an Android-side path: the override.cfg next to Godot is named by its path inside the Linux).
 */
class GodotR7HintsTest {
    private fun model(vararg entries: String) = GodotTools.autoloadOutcome(GodotAutoloads.Verdict.Unresolved(entries.toList())).content

    @Test fun eachCauseGetsItsOwnFix() {
        model("res://project.binary").let { assertTrue(it, it.contains("delete res://project.binary")); assertFalse(it, it.contains("[autoload]")) }
        model("res://project.godot (settings syntax)").let {
            assertTrue(it, it.contains("open and save") && it.contains("project.godot"))
            assertFalse(it, it.contains("binary, an unknown file type"))
        }
        model("res://.godot/extension_list.cfg").let { assertTrue(it, it.contains("native library")); assertFalse(it, it.contains("[autoload]")) }
        model(GodotAutoloads.EXE_OVERRIDE).let { assertTrue(it, it.contains("next to the Godot binary")); assertFalse(it, it.contains("[autoload]")) }
        model("res://icon.png.import → res://evil.tres").let { assertTrue(it, it.contains("res://icon.png.import")); assertFalse(it, it.contains("[autoload]")) }
        model("input/jump=Object(… \"script\": …)").let { assertTrue(it, it.contains("setting input/jump")); assertFalse(it, it.contains("[autoload]")) }
        model("gui/theme/custom_font=user://f.tres").let { assertTrue(it, it.contains("setting gui/theme/custom_font")) }
        model("res://.godot/global_script_class_cache.cfg").let { assertTrue(it, it.contains("class cache")) }
        model("autoload/Boom=user://x.gd").let { assertTrue(it, it.contains("[autoload]")) }
        model("res://m.glb").let { assertTrue(it, it.contains("res://m.glb is loaded at start but cannot be checked")) }
        // two causes: both fixes, once each
        model("res://project.binary", "res://project.binary", "res://.godot/extension_list.cfg").let {
            assertTrue(it, it.split("delete res://project.binary").size == 2 && it.contains("native library"))
        }
    }

    @Test fun theCardNamesTheGodotOverrideByItsLinuxPath() {
        val dir = Files.createTempDirectory("gdr7h").toFile()
        val exe = Files.createTempDirectory("gdr7exe").toFile()
        try {
            File(dir, "project.godot").writeText("config_version=5\n")
            File(exe, "override.cfg").writeText("[autoload]\nX=\"*res://x.gd\"\n")
            val v = GodotAutoloads.preflight(dir, exe)
            assertTrue("$v", v is GodotAutoloads.Verdict.Unresolved && GodotAutoloads.EXE_OVERRIDE in v.entries)
            val card = GodotTools.autoloadCard(v).first
            assertFalse(card, card.contains(exe.path))
            assertTrue(card, card.contains("/root/.local/share/outlaw-godot/"))
        } finally { dir.deleteRecursively(); exe.deleteRecursively() }
    }
}
