package com.jarves.mh.outlaw.agent

import com.jarves.mh.model.ChatAttachment
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H item 13 (RV-126 b3): a GIF went to the model as is, with its XMP application extension and comment blocks.
 * Now it goes as a cleaned copy (looping block and image data kept). Runs the real AttachedImages.forTurn. Old API only:
 * red at b71660fc (the sent file was the original, XMP included).
 */
class ArchHGifMetadataTest {
    private val secret = "GPSLatitude=48.8566N".toByteArray(Charsets.ISO_8859_1)
    private val pixels = byteArrayOf(0x02, 0x02, 0x44, 0x01, 0x00)

    private fun blocks(data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        var i = 0
        while (i < data.size) { val n = minOf(255, data.size - i); write(n); write(data, i, n); i += n }
        write(0)
    }.toByteArray()

    private fun gif(): ByteArray = ByteArrayOutputStream().apply {
        write("GIF89a".toByteArray(Charsets.ISO_8859_1))
        write(byteArrayOf(1, 0, 1, 0, 0x80.toByte(), 0, 0)) // 1x1, global colour table of 2
        write(byteArrayOf(0, 0, 0, -1, -1, -1))
        write(byteArrayOf(0x21, 0xFF.toByte(), 11)); write("NETSCAPE2.0".toByteArray(Charsets.ISO_8859_1)); write(byteArrayOf(3, 1, 0, 0, 0))
        write(byteArrayOf(0x21, 0xFF.toByte(), 11)); write("XMP DataXMP".toByteArray(Charsets.ISO_8859_1)); write(blocks(secret))
        write(byteArrayOf(0x21, 0xFE.toByte())); write(blocks(secret))
        write(byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 0, 0, 0, 0))
        write(byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0)); write(pixels)
        write(0x3B)
        write(secret) // junk after the trailer
    }.toByteArray()

    private fun ByteArray.has(needle: ByteArray): Boolean = (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }

    @Test
    fun aGifIsSentWithoutItsXmpAndCommentBlocks() {
        val ws = Files.createTempDirectory("archh-gif").toFile()
        val f = File(ws, "attachments/a.gif").apply { parentFile!!.mkdirs(); writeBytes(gif()) }
        val att = ChatAttachment(displayName = "a.gif", relativePath = "attachments/a.gif", mimeType = "image/gif", sizeBytes = f.length())
        val p = AttachedImages.forTurn(ws, listOf(att), Files.createTempDirectory("archh-gif-cache").toFile())
        assertEquals("the GIF still reaches the model", 1, p.paths.size)
        val sent = File(p.paths.single()).readBytes()
        assertFalse("XMP/comment text reached the model", sent.has(secret))
        assertFalse(sent.has("XMP DataXMP".toByteArray()))
        assertTrue("the looping block is kept", sent.has("NETSCAPE2.0".toByteArray()))
        assertTrue("image data kept", sent.has(pixels))
        assertEquals("ends at the trailer", 0x3B.toByte(), sent.last())
        assertTrue(String(sent, 0, 6, Charsets.ISO_8859_1) == "GIF89a")
    }
}
