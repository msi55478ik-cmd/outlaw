package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.provider.codec.ImageSource
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** HF126 LT-3: image type from the bytes, and MCP images never dropped without a word (49fe4951: .png + image/png for a WebP). */
class Hf126McpImageTypeTest {
    private val dir = Files.createTempDirectory("hf126img").toFile()
    private val webp = "RIFF".toByteArray() + byteArrayOf(36, 0, 0, 0) + "WEBPVP8 ".toByteArray() + ByteArray(32)
    private val gif = "GIF89a".toByteArray() + ByteArray(32)

    @Test
    fun aWebpSavedWithTheWrongExtensionIsSentAsWebp() {
        val f = File(dir, "mcp-x-0.png").apply { writeBytes(webp) }
        assertEquals("image/webp", ImageSource.files().load(f.path)?.first)
    }

    @Test
    fun aGifIsSentAsGif() {
        val f = File(dir, "pic.jpg").apply { writeBytes(gif) }
        assertEquals("image/gif", ImageSource.files().load(f.path)?.first)
    }

    @Test
    fun mcpToolKeepsTheRealExtensionAndNamesImagesItCannotSend() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val mcp = File(src, "com/jarves/mh/outlaw/tool/mcp/McpTool.kt").readText()
        assertTrue("no webp extension in McpTool", mcp.contains("\"image/webp\" -> \"webp\""))
        assertTrue("an oversized MCP image must be named in the tool result", mcp.contains("too large to show the model"))
    }
}
