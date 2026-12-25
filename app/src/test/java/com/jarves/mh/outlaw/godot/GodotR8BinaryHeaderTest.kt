package com.jarves.mh.outlaw.godot

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GodotR8BinaryHeaderTest {
    private fun fixture(name: String): File = listOfNotNull(
        System.getenv("OUTLAW_SRC_MAIN")?.let { File("$it/../../test/resources/godot/r8/$name") },
        File("app/src/test/resources/godot/r8/$name"), File("src/test/resources/godot/r8/$name")
    ).first { it.isFile }
    @Test fun ordinaryGodotResourceHeadersAreAccepted() {
        assertTrue(GodotAutoloads.safeImportedResource(fixture("valid.fontdata"), "font_data_dynamic"))
        assertTrue("Godot's own Plane/Quaternion metadata must not desync properties",
            GodotAutoloads.safeImportedResource(fixture("valid_plane_quat.fontdata"), "font_data_dynamic"))
        assertTrue(GodotAutoloads.safeImportedResource(fixture("valid.sample"), "wav"))
        assertTrue(GodotAutoloads.safeImportedResource(fixture("valid.translation"), "csv_translation"))
        assertTrue(GodotAutoloads.safeImportedResource(fixture("valid_plain.translation"), "csv_translation"))
        assertTrue(GodotAutoloads.safeImportedResource(fixture("valid.oggvorbisstr"), "oggvorbisstr"))
        assertTrue(GodotAutoloads.safeImportedResource(fixture("valid.mp3str"), "mp3"))
    }
    @Test fun aScriptedOrUnreadableResourceNeverPasses() {
        assertFalse(GodotAutoloads.safeImportedResource(fixture("script.fontdata"), "font_data_dynamic"))
        assertFalse(GodotAutoloads.safeImportedResource(fixture("script.sample"), "wav"))
        assertFalse(GodotAutoloads.safeImportedResource(fixture("script.fontdata"), "oggvorbisstr"))
        assertFalse(GodotAutoloads.safeImportedResource(fixture("script.fontdata"), "mp3"))
        val padded = Files.createTempFile("r8-extra", ".sample").toFile()
        try {
            val bytes = fixture("valid.sample").readBytes()
            padded.writeBytes(bytes.copyOfRange(0, bytes.size - 4) + byteArrayOf(0, 0, 0, 0) + bytes.copyOfRange(bytes.size - 4, bytes.size))
            assertFalse("a property walk must end exactly at the resource footer", GodotAutoloads.safeImportedResource(padded, "wav"))
        } finally { padded.delete() }
        val truncated = Files.createTempFile("r8-header", ".sample").toFile()
        try { truncated.writeBytes(fixture("valid.sample").readBytes().copyOf(110))
            assertFalse(GodotAutoloads.safeImportedResource(truncated, "wav"))
        } finally { truncated.delete() }
    }
}
