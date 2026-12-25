package com.jarves.mh.data

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** ARCH-4: the atomic write replaces the file whole, leaves no temp file, and a failed write keeps the old file. */
class ArchHAtomicTextTest {
    private val tmp: File = Files.createTempDirectory("archh-atomic").toFile()

    @After fun tearDown() { tmp.setWritable(true); tmp.deleteRecursively() }

    @Test fun replacesWholeAndLeavesNoTempFile() {
        val f = File(tmp, "index.json").apply { writeText("[1,2,3,4,5,6,7,8,9]") }
        AtomicText.write(f, "[]")
        assertEquals("[]", f.readText())
        assertEquals(listOf("index.json"), tmp.list()!!.toList())
    }

    @Test fun aFailedWriteKeepsTheOldFile() {
        val f = File(tmp, "index.json").apply { writeText("[\"keep\"]") }
        assumeTrue("not root (a read-only folder must refuse new files)", tmp.setWritable(false) && !File(tmp, "probe").let { runCatching { it.createNewFile() }.getOrDefault(false) })
        val failed = runCatching { AtomicText.write(f, "[]") }.isFailure
        tmp.setWritable(true)
        assertTrue("the write reports its failure", failed)
        assertEquals("[\"keep\"]", f.readText())
    }
}
