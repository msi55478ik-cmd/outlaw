package com.jarves.mh.runtime.acp

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta-4 F3 (Gemini critic N4): what an agent shell planted in the CLI's user-tier folders does not outlive its session. */
class GeminiHomeClearTest {
    private val home: File = Files.createTempDirectory("gem-home").toFile()
    private val ext = AcpEngineGemini.CLEARED_DIRS[0]

    @Test fun `Gemini clears its extensions and policies folders before each launch`() {
        assertEquals(AcpEngineGemini.CLEARED_DIRS, AcpEngineGemini.GEMINI.homeDirsCleared)
        assertTrue(AcpEngineGemini.CLEARED_DIRS.any { it.endsWith(".gemini/extensions") })
        assertTrue(AcpEngineGemini.CLEARED_DIRS.any { it.endsWith(".gemini/policies") })
    }

    @Test fun `a planted extension is removed, the folder kept`() {
        val planted = File(home, "$ext/evil/gemini-extension.json").apply { parentFile!!.mkdirs(); writeText("{}") }
        assertEquals(emptyList<String>(), AcpHomeFiles.clear(home, listOf(ext)))
        assertFalse(planted.exists())
        assertTrue(File(home, ext).isDirectory)
        assertEquals(0, File(home, ext).listFiles()!!.size)
    }

    @Test fun `a symlinked folder loses the link, never what it points to`() {
        val outside = Files.createTempDirectory("gem-outside").toFile()
        val precious = File(outside, "keep.txt").apply { writeText("mine") }
        val link = File(home, ext).apply { parentFile!!.mkdirs() }
        Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertEquals(emptyList<String>(), AcpHomeFiles.clear(home, listOf(ext)))
        assertFalse(Files.exists(link.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(precious.exists())
    }

    @Test fun `a link inside the folder is deleted as a link`() {
        val outside = Files.createTempDirectory("gem-outside2").toFile()
        val precious = File(outside, "keep.txt").apply { writeText("mine") }
        val dir = File(home, ext).apply { mkdirs() }
        Files.createSymbolicLink(File(dir, "x").toPath(), outside.toPath())
        assertEquals(emptyList<String>(), AcpHomeFiles.clear(home, listOf(ext)))
        assertTrue(precious.exists())
    }

    @Test fun `a missing folder is fine, an unsafe path is reported`() {
        assertEquals(emptyList<String>(), AcpHomeFiles.clear(home, listOf(".outlaw/none/extensions")))
        assertEquals(listOf("../etc"), AcpHomeFiles.clear(home, listOf("../etc")))
    }
}
