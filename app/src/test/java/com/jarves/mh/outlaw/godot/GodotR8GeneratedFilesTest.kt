package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class GodotR8GeneratedFilesTest {
    private fun fixture(rel: String): File = listOfNotNull(
        System.getenv("OUTLAW_SRC_MAIN")?.let { File("$it/../../test/resources/godot/r8/$rel") },
        File("app/src/test/resources/godot/r8/$rel"), File("src/test/resources/godot/r8/$rel")
    ).first { it.isFile }

    @Test fun exactEditorProjectAndEveryImportGrammarParses() {
        assertNotNull(GodotAutoloads.checkedSettings(fixture("generated/project.godot").readText()))
        for (extension in listOf("png", "svg", "wav", "ogg", "mp3", "ttf", "csv")) {
            assertNotNull(extension, GodotAutoloads.checkedSettings(fixture("generated/$extension.import").readText(), importFile = true))
        }
    }

    @Test fun godotSavedFrenchAndSpacedInputActionNamesRemainClean() {
        val dir = Files.createTempDirectory("r8-quoted-actions").toFile()
        try {
            fixture("generated/quoted_input_project.godot").copyTo(File(dir, "project.godot"))
            assertEquals("Godot itself quotes input keys with spaces and accents", GodotAutoloads.Verdict.Clean,
                GodotAutoloads.preflight(dir))
        } finally { dir.deleteRecursively() }
    }

    @Test fun ordinaryTwoDimensionalFrenchEnglishCsvGameCostsZeroAsks() {
        val dir = Files.createTempDirectory("r8fr-en-ordinary").toFile()
        try {
            File(dir, "project.godot").writeText("config_version=5\n[application]\nconfig/name=\"jeu\"\n" +
                "[internationalization]\nlocale/translations=PackedStringArray(\"res://en.translation\", \"res://fr.translation\")\n" +
                "[autoload]\nGlobal=\"*res://global.gd\"\n")
            File(dir, "global.gd").writeText("extends Node\nvar score := 0\n")
            fixture("valid.translation").copyTo(File(dir, "en.translation"))
            fixture("valid_plain.translation").copyTo(File(dir, "fr.translation"))
            assertEquals(GodotAutoloads.Verdict.Clean, GodotAutoloads.preflight(dir))
        } finally { dir.deleteRecursively() }
    }
}
