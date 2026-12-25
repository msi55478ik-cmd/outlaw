package com.jarves.mh.tools.impl

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C1: a command's output is read bounded (head + tail), capped on disk, and stopped past the cap. */
class RobC1ExecOutputTest {
    private val tmp: File = Files.createTempDirectory("c1out").toFile()

    @After fun done() { tmp.deleteRecursively() }

    @Test fun aSmallLogIsReadWhole() {
        val f = File(tmp, "a.log").apply { writeText("bonjour é\n") }
        val r = ExecOutput.read(f)
        assertEquals("bonjour é\n", r.text)
        assertFalse(r.clipped)
    }

    @Test fun aHugeLogIsReadAsHeadAndTailOnly() {
        val f = File(tmp, "big.log")
        f.outputStream().buffered().use { o ->
            o.write("DEBUT\n".toByteArray())
            repeat(10 * 1024) { o.write(ByteArray(1024) { 'x'.code.toByte() }) }
            o.write("\nFIN\n".toByteArray())
        }
        val r = ExecOutput.read(f, memoryCap = 64 * 1024, headBytes = 16 * 1024)
        assertTrue(r.clipped)
        assertTrue(r.text.startsWith("DEBUT"))
        assertTrue(r.text.endsWith("FIN\n"))
        assertTrue(r.text, r.text.contains("bytes omitted: output too long"))
        assertTrue("${r.text.length}", r.text.length < 64 * 1024 + 200)
        assertEquals(f.length() - 64 * 1024, r.omittedBytes)
    }

    @Test fun anAccentAtTheCutIsNeverBroken() {
        // « é » is 2 bytes; put one across the head boundary and one across the tail boundary.
        val f = File(tmp, "accent.log")
        val head = ByteArray(9) { 'a'.code.toByte() } + "é".toByteArray() // bytes 9..10 = é, head cut at 10
        val middle = ByteArray(100) { 'm'.code.toByte() }
        val tail = "é".toByteArray() + ByteArray(9) { 'z'.code.toByte() } // tail of 10 starts inside é
        f.writeBytes(head + middle + tail)
        val r = ExecOutput.read(f, memoryCap = 20, headBytes = 10)
        assertFalse(r.text, r.text.contains('\uFFFD'))
        assertTrue(r.text, r.text.startsWith("aaaaaaaaa\n") || r.text.startsWith("aaaaaaaaa"))
        assertTrue(r.text, r.text.endsWith("zzzzzzzzz"))
    }

    @Test fun theLiveTailKeepsAnAccentSplitAcrossTwoReads() {
        val f = File(tmp, "live.log")
        val got = StringBuilder()
        val t = ExecOutput.LiveTail(f) { got.append(it) }
        val e = "é".toByteArray()
        f.writeBytes(byteArrayOf('c'.code.toByte(), 'a'.code.toByte(), 'f'.code.toByte(), e[0]))
        t.pump()
        f.appendBytes(byteArrayOf(e[1], '!'.code.toByte()))
        t.pump()
        assertEquals("café!", got.toString())
    }

    @Test fun theLiveTailReadsAtMostOneChunkPerCall() {
        val f = File(tmp, "chunk.log")
        f.writeBytes(ByteArray(ExecOutput.CHUNK_BYTES * 2 + 5) { 'q'.code.toByte() })
        var biggest = 0
        val t = ExecOutput.LiveTail(f) { biggest = maxOf(biggest, it.length) }
        assertEquals(ExecOutput.CHUNK_BYTES, t.pump())
        assertTrue(biggest <= ExecOutput.CHUNK_BYTES)
    }

    @Test fun appendCappedStopsAtTheCapWithOneMarker() {
        val f = File(tmp, "ledger.log")
        var ok = true
        var calls = 0
        while (ok && calls < 1_000) { ok = ExecOutput.appendCapped(f, "0123456789", cap = 95); calls++ }
        assertFalse(ok)
        val text = f.readText()
        assertTrue(text, text.contains("output too long: log stopped"))
        val size = f.length()
        assertFalse(ExecOutput.appendCapped(f, "more", cap = 95))
        assertEquals(size, f.length())
    }

    @Test fun anEndlessCommandIsStoppedAtTheCapWithoutReadingItWhole() {
        val log = File(tmp, "yes.log")
        val p = ProcessBuilder("sh", "-c", "yes outlaw-c1").redirectErrorStream(true).redirectOutput(log).start()
        try {
            val w = ExecWatch(p, log, deadline = System.currentTimeMillis() + 60_000, pollMs = 20, cap = 4L * 1024 * 1024)
            var steps = 0
            while (!w.step(cancelled = false)) steps++
            assertTrue(w.tooLong)
            assertFalse(w.timedOut)
            assertTrue(p.waitFor(10, TimeUnit.SECONDS))
            val r = w.result()
            assertTrue(r.outputTooLong)
            assertTrue(r.truncated)
            assertFalse(r.ok)
            assertTrue(r.exitCode != 0)
            assertTrue("${r.output.length}", r.output.length <= ExecOutput.MEMORY_CAP_BYTES + 200)
            assertTrue(r.output.startsWith("outlaw-c1\n"))
        } finally {
            p.destroyForcibly()
        }
    }

    @Test fun aNormalCommandEndsWithItsWholeOutputAndExitCode() {
        val log = File(tmp, "ok.log")
        val p = ProcessBuilder("sh", "-c", "echo salut; exit 2").redirectErrorStream(true).redirectOutput(log).start()
        val w = ExecWatch(p, log, deadline = System.currentTimeMillis() + 30_000, pollMs = 20)
        while (!w.step(cancelled = false)) Thread.yield()
        val r = w.result()
        assertEquals("salut\n", r.output)
        assertEquals(2, r.exitCode)
        assertFalse(r.truncated)
        assertFalse(r.outputTooLong)
    }

    @Test fun theDeadlineStillStopsASilentCommand() {
        val log = File(tmp, "sleep.log")
        val p = ProcessBuilder("sh", "-c", "sleep 30").redirectOutput(log).start()
        try {
            val w = ExecWatch(p, log, deadline = System.currentTimeMillis() + 300, pollMs = 20)
            while (!w.step(cancelled = false)) Thread.yield()
            assertTrue(w.timedOut)
            assertFalse(w.tooLong)
            assertEquals(124, w.result().exitCode)
        } finally {
            p.destroyForcibly()
        }
    }
}
