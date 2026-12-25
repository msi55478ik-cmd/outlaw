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
 * ARCH-H item 13 (RV-126 b1): a progressive JPEG can carry APP1 (EXIF/XMP) and COM segments BETWEEN its scans; 1.2.7
 * copied everything from the first SOS to EOI verbatim, so they reached the model. Runs the real AttachedImages.forTurn
 * (the re-encode always fails on the JVM, so the cleaned copy is what is sent). Old API only: red at b71660fc.
 */
class ArchHJpegBetweenScansTest {
    private val gps = "GPSLatitude=48.8566N".toByteArray(Charsets.ISO_8859_1)

    private fun seg(marker: Int, payload: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(0xFF); write(marker); val n = payload.size + 2; write(n shr 8); write(n and 0xFF); write(payload)
    }.toByteArray()

    private val scan1 = byteArrayOf(0x12, 0x34, 0xFF.toByte(), 0x00, 0x56, 0xFF.toByte(), 0xD0.toByte(), 0x57)
    private val scan2 = byteArrayOf(0x21, 0x43, 0xFF.toByte(), 0x00, 0x65)

    private fun progressiveJpeg(): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        write(seg(0xE0, "JFIF\u0000\u0001\u0002".toByteArray(Charsets.ISO_8859_1)))
        write(seg(0xDB, ByteArray(65) { 1 }))
        write(seg(0xC2, byteArrayOf(8, 0, 16, 0, 16, 1, 1, 0x11, 0)))
        write(seg(0xDA, byteArrayOf(1, 1, 0, 0, 0, 0))); write(scan1)
        write(seg(0xE1, "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + gps))
        write(seg(0xFE, gps))
        write(seg(0xC4, byteArrayOf(0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5)))
        write(seg(0xDA, byteArrayOf(1, 1, 0, 1, 63, 0))); write(scan2)
        write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
    }.toByteArray()

    private fun ByteArray.has(needle: ByteArray): Boolean = (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }

    @Test
    fun metadataBetweenScansIsDroppedAndBothScansAreKept() {
        val ws = Files.createTempDirectory("archh-jpg").toFile()
        val f = File(ws, "attachments/p.jpg").apply { parentFile!!.mkdirs(); writeBytes(progressiveJpeg()) }
        val att = ChatAttachment(displayName = "p.jpg", relativePath = "attachments/p.jpg", mimeType = "image/jpeg", sizeBytes = f.length())
        val p = AttachedImages.forTurn(ws, listOf(att), Files.createTempDirectory("archh-jpg-cache").toFile())
        assertEquals("the photo still reaches the model", 1, p.paths.size)
        val sent = File(p.paths.single()).readBytes()
        assertFalse("GPS between scans reached the model", sent.has(gps))
        assertFalse("EXIF between scans reached the model", sent.has("Exif".toByteArray()))
        assertTrue("first scan data (with FF00 and RST0) kept", sent.has(scan1))
        assertTrue("second scan data kept", sent.has(scan2))
        assertTrue("the Huffman table between scans is kept", sent.has(byteArrayOf(0xFF.toByte(), 0xC4.toByte())))
        assertEquals(0xD9.toByte(), sent.last())
    }
}
