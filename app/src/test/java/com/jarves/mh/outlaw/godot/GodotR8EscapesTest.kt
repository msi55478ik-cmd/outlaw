package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test

class GodotR8EscapesTest {
    private val flagged = "extends Node\nfunc _init():\n\tOS.execute(\"ls\", [])\n"
    @Test fun unicodeEscapesCannotRedirectThePreflightToAnotherFile() {
        for (escape in listOf("\\u006d", "\\U00006d")) {
            val dir = Files.createTempDirectory("r8unicode").toFile()
            try {
                File(dir, "project.godot").writeText("config_version=5\n[autoload]\nA=\"*res://" + escape + ".gd\"\n")
                File(dir, "u006d.gd").writeText("extends Node\n")
                File(dir, "m.gd").writeText(flagged)
                val result = GodotAutoloads.preflight(dir)
                assertTrue("$escape -> $result", result is GodotAutoloads.Verdict.Flagged &&
                    result.files.any { it.path == "res://m.gd" })
            } finally { dir.deleteRecursively() }
        }
    }
    @Test fun aBackslashNewlineDoesNotHideResource() {
        val v = "[\"a\\\n\", Resource(\"res://m.gd\")]"
        val refs = GodotAutoloads.valueRefs(v)
        assertTrue("paths ${refs.paths} cannot ${refs.cannot}", "res://m.gd" in refs.paths || refs.cannot.isNotEmpty())
    }
}
