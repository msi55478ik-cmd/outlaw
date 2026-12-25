package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GodotR8StrictReaderTest {
    private fun check(project: String, imp: String? = null): GodotAutoloads.Verdict {
        val dir = Files.createTempDirectory("r8strict").toFile()
        try {
            File(dir, "project.godot").writeText(project)
            if (imp != null) {
                File(dir, "p.png").writeText("image data")
                File(dir, "p.png.import").writeText(imp)
            }
            return GodotAutoloads.preflight(dir)
        } finally { dir.deleteRecursively() }
    }
    private val base = "config_version=5\n[application]\nconfig/name=\"X\"\n"
    @Test fun nonCanonicalSettingsAlwaysRefuseBeforeGodotStarts() {
        val bad = listOf(
            "#autoload/X=\"*res://m.gd\"",
            "auto load/X=\"*res://m.gd\"",
            "autoload/X\n=\"*res://m.gd\"",
            "\"autoload/X\"=\"*res://m.gd\"",
            "zz\"autoload/X\"=\"*res://m.gd\"",
            "config/name=\"X\"; comment \"\n[autoload]\nX=\"*res://m.gd\"",
            "config/name=\"X\" junk",
            "config/name=\"X",
            "config/name=\"X\"\n=ignored"
        )
        for (shape in bad) assertTrue(shape + " -> " + check(base + shape + "\n"), check(base + shape + "\n") is GodotAutoloads.Verdict.Unresolved)
    }
    @Test fun nonCanonicalImportAlwaysRefuses() {
        val valid = "[remap]\nimporter=\"texture\"\npath=\"res://.godot/imported/p.ctex\"\n"
        val bad = listOf(
            "path=\"res://x.tres\"\n" + valid,
            valid + "path=\"res://x.tres\"\n",
            valid.replace("path=", "pa th="),
            valid.replace("path=", "path\n="),
            valid.replace("path=", "#path="),
            valid.replace("path=", "\"path\"="),
            valid.replace("path=", "zz\"path\"="),
            valid + "garbage\n",
            valid.replace("path=\"res://.godot/imported/p.ctex\"", "path=\"res://.godot/imported/p.ctex\" trailing")
        )
        val project = base + "[autoload]\nI=\"*res://p.png\"\n"
        for (imp in bad) assertTrue(imp + " -> " + check(project, imp), check(project, imp) is GodotAutoloads.Verdict.Unresolved)
    }
    @Test fun aCommentInsideAMultilineValueCannotHideAResource() {
        val import = "[remap]\nimporter=\"texture\"\n" +
            "x=[ ; \"\nResource(\"res://m.gd\") ; \"\n]\npath=\"res://.godot/imported/a.ctex\"\n"
        assertTrue(GodotAutoloads.checkedSettings(import, importFile = true) == null)
    }
    @Test fun editorMultilineValuesAndCommentsStayClean() {
        val ordinary = base + "[input]\njump={\n\"deadzone\": 0.2,\n\"events\": [Object(InputEventKey,\"script\":null)]\n}\n; comment \" ignored\n"
        assertEquals(GodotAutoloads.Verdict.Clean, check(ordinary))
    }
}
