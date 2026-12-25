package com.jarves.mh.outlaw.tool.mcp

import java.io.File
import java.nio.file.Files
import java.util.Base64
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ARCH-H (RV-126 #4): every MCP image that is not shown is counted in the note, never dropped without a word. */
class ArchHMcpImageNoteTest {
    private val tmp: File = Files.createTempDirectory("archh-mcp").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    private val png = Base64.getEncoder().encodeToString(
        byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) + ByteArray(16))
    private val heic = Base64.getEncoder().encodeToString(byteArrayOf(0, 0, 0, 0x18) + "ftypheic".toByteArray() + ByteArray(16))

    @Test fun aFifthImageIsCountedNotLost() {
        val s = McpTool.saveImages(tmp, "c1", List(6) { "image/png" to png })
        assertEquals(4, s.send.size)
        assertEquals(2, s.notShown)
        assertTrue(s.note(), s.note().contains("2 image(s) not shown"))
    }

    @Test fun badBase64AndAnUnknownTypeAreCounted() {
        val s = McpTool.saveImages(tmp, "c2", listOf("image/png" to "%%%not-base64", "image/heic" to heic, "image/png" to png))
        assertEquals(1, s.send.size)
        assertEquals(2, s.notShown)
        assertTrue("an unknown type is not saved as .png", tmp.listFiles().orEmpty().none { it.name.endsWith("-1.png") })
    }

    @Test fun allShownMeansNoNote() {
        assertEquals("", McpTool.saveImages(tmp, "c3", listOf("image/png" to png)).note())
    }
}
