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
 * HF126d (RV-126 #3): when the re-encode fails (here always: no android Bitmap on the JVM), a7d139ad sent the ORIGINAL
 * file, EXIF and GPS included. Now a JPEG/PNG goes as a cleaned copy, a WebP is named instead of sent raw.
 */
class Hf126dAttachedExifTest {
    private val gps = "GPSLatitude=48.8566N".toByteArray(Charsets.ISO_8859_1)

    private fun seg(marker: Int, payload: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(0xFF); write(marker); val n = payload.size + 2; write(n shr 8); write(n and 0xFF); write(payload)
    }.toByteArray()

    private fun cameraJpeg(): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        write(seg(0xE0, "JFIF\u0000\u0001\u0002".toByteArray(Charsets.ISO_8859_1)))
        write(seg(0xE1, "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + gps))
        write(seg(0xE1, "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.ISO_8859_1) + gps))
        write(seg(0xFE, gps))
        write(seg(0xDB, ByteArray(65) { 1 }))
        write(seg(0xC0, byteArrayOf(8, 0, 16, 0, 16, 1, 1, 0x11, 0)))
        write(seg(0xDA, byteArrayOf(1, 1, 0, 0, 63, 0)))
        write(byteArrayOf(0x12, 0x34, 0xFF.toByte(), 0x00, 0x56))
        write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        // multi-picture extra after EOI, with its own EXIF
        write(byteArrayOf(0xFF.toByte(), 0xD8.toByte())); write(seg(0xE1, "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + gps))
    }.toByteArray()

    private fun chunk(type: String, data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        val n = data.size; write(n shr 24); write(n shr 16 and 0xFF); write(n shr 8 and 0xFF); write(n and 0xFF)
        write(type.toByteArray(Charsets.ISO_8859_1)); write(data); write(ByteArray(4))
    }.toByteArray()

    private fun pngWithExif(): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        write(chunk("IHDR", byteArrayOf(0, 0, 0, 16, 0, 0, 0, 16, 8, 2, 0, 0, 0)))
        write(chunk("eXIf", gps)); write(chunk("tEXt", gps))
        write(chunk("IDAT", ByteArray(20) { 7 })); write(chunk("IEND", ByteArray(0)))
    }.toByteArray()

    private fun webpWithExif(): ByteArray {
        val body = "WEBP".toByteArray(Charsets.ISO_8859_1) + "VP8X".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(10, 0, 0, 0, 8, 0, 0, 0, 0, 0, 15, 0, 0, 15) +
            "EXIF".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(gps.size.toByte(), 0, 0, 0) + gps
        val n = body.size
        return "RIFF".toByteArray(Charsets.ISO_8859_1) + byteArrayOf((n and 0xFF).toByte(), (n shr 8).toByte(), 0, 0) + body
    }

    private fun send(name: String, mime: String, bytes: ByteArray): AttachedImages.Prepared {
        val ws = Files.createTempDirectory("hf126d-ws").toFile()
        val f = File(ws, "attachments/$name").apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        val att = ChatAttachment(displayName = name, relativePath = "attachments/$name", mimeType = mime, sizeBytes = f.length())
        return AttachedImages.forTurn(ws, listOf(att), Files.createTempDirectory("hf126d-cache").toFile())
    }

    private fun ByteArray.has(needle: ByteArray): Boolean = (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }

    @Test
    fun aJpegThatCannotBeShrunkIsSentWithoutItsExif() {
        val p = send("photo.jpg", "image/jpeg", cameraJpeg())
        assertEquals("the photo still reaches the model, cleaned", 1, p.paths.size)
        val sent = File(p.paths.single()).readBytes()
        assertFalse("GPS left in the sent JPEG", sent.has(gps))
        assertFalse("EXIF block left in the sent JPEG", sent.has("Exif".toByteArray()))
        assertTrue("image data kept", sent.has(byteArrayOf(0x12, 0x34, 0xFF.toByte(), 0x00, 0x56)))
        assertEquals(0xD9.toByte(), sent.last())
    }

    @Test
    fun aPngIsSentWithoutItsMetadataChunks() {
        val p = send("shot.png", "image/png", pngWithExif())
        assertEquals(1, p.paths.size)
        val sent = File(p.paths.single()).readBytes()
        assertFalse(sent.has(gps))
        assertTrue(sent.has("IDAT".toByteArray()) && sent.has("IEND".toByteArray()))
    }

    @Test
    fun aWebpIsNeverSentRawItIsNamed() {
        val p = send("cam.webp", "image/webp", webpWithExif())
        assertTrue("no raw WebP with EXIF may be sent", p.paths.none { File(it).readBytes().has(gps) })
        assertEquals(listOf("cam.webp"), p.skipped)
        assertTrue(AttachedImages.note(p.skipped)!!.contains("cam.webp"))
    }
}
