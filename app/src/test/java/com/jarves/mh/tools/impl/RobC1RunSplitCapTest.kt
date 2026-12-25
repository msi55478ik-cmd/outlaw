package com.jarves.mh.tools.impl

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C1: runSplit's guest temp files are capped (ulimit -f), so a huge `git diff` cannot fill the phone or the heap. */
class RobC1RunSplitCapTest {
    private val tmp: File = Files.createTempDirectory("c1split").toFile()
    private val exec = HostLinuxExec(File(tmp, "home").apply { mkdirs() })
    private val dir = ExecDir(tmp, tmp.absolutePath)

    @After fun done() { tmp.deleteRecursively() }

    @Test fun aHugeStdoutIsCutAtTheGuestCapAndReportedAsAFailure() = runBlocking {
        val r = exec.runSplit(listOf("sh", "-c", "head -c 20000000 /dev/zero | tr '\\0' a"), dir)
        assertTrue("stdout ${r.output.length} chars", r.output.length <= 8 * 1024 * 1024)
        assertFalse(r.ok)
    }

    /** Code critic r1 M1: the cap is on the temp files only, never on what the command itself writes (git checkout). */
    @Test fun aBigFileTheCommandWritesIsNeverCut() = runBlocking {
        val r = exec.runSplit(listOf("sh", "-c", "head -c 20000000 /dev/zero > big.bin && echo done"), dir)
        assertEquals(0, r.exitCode)
        assertFalse(r.outputTooLong)
        assertEquals("done\n", r.output)
        assertEquals(20_000_000L, File(tmp, "big.bin").length())
    }

    /** Code critic r1 S1: a huge stderr keeps only its end and never swallows stdout (the marker is read first). */
    @Test fun aHugeStderrKeepsItsEndAndStdoutStaysApart() = runBlocking {
        val r = exec.runSplit(listOf("sh", "-c", "head -c 3000000 /dev/zero | tr '\\0' e >&2; printf fin >&2; printf out"), dir)
        assertEquals("out", r.output)
        assertTrue("stderr ${r.stderr.length} chars", r.stderr.length <= 65_536)
        assertTrue(r.stderr.endsWith("fin"))
        assertEquals(0, r.exitCode)
    }

    @Test fun aNormalCommandIsUnchanged() = runBlocking {
        val r = exec.runSplit(listOf("sh", "-c", "printf out; printf err >&2; exit 3"), dir)
        assertEquals("out", r.output)
        assertEquals("err", r.stderr)
        assertEquals(3, r.exitCode)
    }
}
