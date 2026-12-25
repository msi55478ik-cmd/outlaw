package com.jarves.mh.outlaw.tool

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v23-int (F7 v4 full verify, RobC1LedgerCapTest): readTail read the log's length, then readFully that many bytes; when the
 * cap watcher cut the log in between (setLength), readFully hit the end and threw EOFException out of output(). Red on
 * the old readTail: with a thread cutting and regrowing the file, an EOFException comes within a few hundred reads.
 * After the fix a log that shrinks or disappears mid-read gives what is there, never an exception.
 */
class V23IntReadTailRaceTest {
    @Test fun aLogCutWhileItIsReadNeverThrows() {
        val f = File.createTempFile("v23int-tail", ".log")
        val big = ByteArray(512 * 1024) { 'a'.code.toByte() }
        f.writeBytes(big)
        val stop = AtomicBoolean(false)
        val cutter = Thread {
            while (!stop.get()) {
                runCatching { RandomAccessFile(f, "rw").use { it.setLength(16) } }
                runCatching { RandomAccessFile(f, "rw").use { it.seek(0); it.write(big) } }
            }
        }.apply { isDaemon = true; start() }
        var failures = 0
        var first: Throwable? = null
        try {
            val until = System.currentTimeMillis() + 3_000
            var reads = 0
            while (System.currentTimeMillis() < until || reads < 500) {
                try {
                    val text = ProcessLedger.readTail(f, 256 * 1024)
                    assertTrue("at most the tail asked for: ${text.length}", text.length <= 256 * 1024)
                } catch (t: Throwable) {
                    failures++
                    if (first == null) first = t
                }
                reads++
            }
        } finally {
            stop.set(true)
            cutter.join(2_000)
            f.delete()
        }
        assertEquals("readTail threw while the log was cut: $first", 0, failures)
    }

    @Test fun aMissingLogReadsEmpty() {
        val f = File.createTempFile("v23int-tail", ".log")
        f.delete()
        assertEquals("", ProcessLedger.readTail(f, 1024))
    }
}
