package com.jarves.mh.outlaw

import com.jarves.mh.outlaw.run.FileRunJournal
import com.jarves.mh.outlaw.ux.SessionExport
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A13 (2.1 security audit, SHOULD): a session file is refused past 1 000 entries or 32 MiB in all (a zip bomb of many small names). */
class A13SessionImportBoundsTest {
    private val tmp: File = Files.createTempDirectory("a13").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private fun zip(entries: Int, size: Int): File {
        val z = File(tmp, "s-$entries-$size.outlaw-session")
        ZipOutputStream(z.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json")); zip.write("{\"format\":1,\"engine\":\"outlaw\",\"title\":\"t\"}".toByteArray()); zip.closeEntry()
            val chunk = ByteArray(size)
            repeat(entries) { i -> zip.putNextEntry(ZipEntry("run/f$i.txt")); zip.write(chunk); zip.closeEntry() }
        }
        return z
    }

    @Test fun tooManyEntries_refused() = assertNull(SessionExport.import(zip(5_000, 1), FileRunJournal(File(tmp, "j1")), "r1"))
    @Test fun tooManyBytesInAll_refused() = assertNull(SessionExport.import(zip(12, 7 * 1024 * 1024), FileRunJournal(File(tmp, "j2")), "r2"))
    @Test fun anOrdinarySession_stillImports() = assertNotNull(SessionExport.import(zip(20, 2_000), FileRunJournal(File(tmp, "j3")), "r3"))
}
