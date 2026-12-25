package com.jarves.mh.outlaw.provider.codec

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ARCH-H (RV-126 #5): the real ImageSource.files trusts the bytes only; an unknown type is refused, not sent as .png says. */
class ArchHImageSniffOnlyTest {
    private val tmp: File = Files.createTempDirectory("archh-sniff").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    @Test fun aHeicSavedAsPngIsRefused() {
        val heic = byteArrayOf(0, 0, 0, 0x18) + "ftypheic".toByteArray() + ByteArray(64)
        val f = File(tmp, "mcp-1-0.png").apply { writeBytes(heic) }
        assertNull(ImageSource.files().load(f.absolutePath))
    }

    @Test fun anSvgSavedAsJpgIsRefused() {
        val f = File(tmp, "x.jpg").apply { writeText("<svg xmlns=\"http://www.w3.org/2000/svg\"/>") }
        assertNull(ImageSource.files().load(f.absolutePath))
    }

    @Test fun aRealPngIsStillSentAsPng() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) + ByteArray(32)
        val f = File(tmp, "y.bin").apply { writeBytes(png) }
        assertEquals("image/png", ImageSource.files().load(f.absolutePath)?.first)
    }
}
