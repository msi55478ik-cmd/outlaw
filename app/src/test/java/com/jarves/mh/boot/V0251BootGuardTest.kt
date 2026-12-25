package com.jarves.mh.boot

import com.jarves.mh.outlaw.devtools.CrashLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** 0.2.5.1 (Guest 7 nov. 16:04, itel P55+: the app closed after its splash, every launch): the launch can always recover. */
class V0251BootGuardTest {
    private val tmp: File = Files.createTempDirectory("v0251boot").toFile()
    private val dir = File(tmp, BootGuard.DIR)

    @After fun tearDown() {
        tmp.deleteRecursively()
        BootGuard.safeMode = false
        BootGuard.current = null
    }

    @Test fun aFirstLaunchIsANormalLaunch() {
        val l = BootGuard.begin(dir, "0.2.5.1", 1_000L) { error("no previous launch to read") }
        assertEquals(0, l.strikes)
        assertFalse(l.recovery)
        assertFalse(BootGuard.safeMode)
        assertTrue(File(dir, BootGuard.LAUNCHING).isFile)
    }

    @Test fun aLaunchAfterOneThatCrashedOpensTheRecoveryScreenWithItsReport() {
        BootGuard.begin(dir, "0.2.5.1", 1_000L) { null }
        // the process died: no stable()
        var asked: Long? = null
        val l = BootGuard.begin(dir, "0.2.5.1", 9_000L) { since -> asked = since; "FATAL EXCEPTION: main\njava.lang.IllegalStateException" }
        assertEquals(1_000L, asked)
        assertEquals(1, l.strikes)
        assertTrue(l.recovery)
        assertTrue(BootGuard.safeMode)
        assertTrue(l.report!!.startsWith("FATAL EXCEPTION"))
    }

    @Test fun oneUnfinishedLaunchWithoutACrashIsNotRecoveryButTwoAre() {
        BootGuard.begin(dir, "v", 1L) { null }
        val second = BootGuard.begin(dir, "v", 2L) { null }
        assertFalse(second.recovery)
        val third = BootGuard.begin(dir, "v", 3L) { null }
        assertEquals(2, third.strikes)
        assertTrue(third.recovery)
    }

    @Test fun aLaunchThatGotGoingClearsTheStrikes() {
        BootGuard.begin(dir, "v", 1L) { null }
        BootGuard.begin(dir, "v", 2L) { "crash" }
        BootGuard.stable(dir)
        val next = BootGuard.begin(dir, "v", 3L) { error("not read after a good launch") }
        assertEquals(0, next.strikes)
        assertFalse(next.recovery)
    }

    @Test fun aBrokenBootFolderIsANormalLaunch() {
        dir.mkdirs()
        File(dir, BootGuard.STRIKES).writeText("not a number")
        File(dir, BootGuard.LAUNCHING).writeText("garbage")
        val l = BootGuard.begin(dir, "v", 5L) { throw IllegalStateException("reading the report failed") }
        assertEquals(1, l.strikes)
        assertNull(l.report)
        // the boot folder is a file: nothing can be written, the launch goes on
        val other = File(tmp, "blocked").apply { writeText("x") }
        val l2 = BootGuard.begin(File(other, "boot"), "v", 6L) { null }
        assertEquals(0, l2.strikes)
        assertFalse(l2.recovery)
    }

    @Test fun theReportIsBounded() {
        BootGuard.begin(dir, "v", 1L) { null }
        val l = BootGuard.begin(dir, "v", 2L) { "x".repeat(50_000) }
        assertEquals(BootGuard.REPORT_MAX_CHARS, l.report!!.length)
    }

    @Test fun anUnreadableFileIsMovedAsideAndTheDefaultIsUsed() {
        val f = File(tmp, "scopes.json").apply { writeText("{not json") }
        val v = BootSafe.read(f, emptyMap<String, String>()) { org.json.JSONObject(it.readText()); mapOf("a" to "b") }
        assertEquals(emptyMap<String, String>(), v)
        assertFalse(f.exists())
        val aside = tmp.listFiles()!!.single { it.name.startsWith("scopes.json.unreadable-") }
        assertEquals("{not json", aside.readText())
    }

    @Test fun atMostThreeUnreadableCopiesAreKept() {
        val f = File(tmp, "days.tsv")
        for (i in 1..5) {
            f.writeText("bad $i")
            assertNotNull(BootSafe.moveAside(f, now = i.toLong()))
        }
        val kept = tmp.listFiles()!!.filter { it.name.startsWith("days.tsv.unreadable-") }.map { it.readText() }.sorted()
        assertEquals(listOf("bad 3", "bad 4", "bad 5"), kept)
    }

    @Test fun aFailedStepNeverEscapes() {
        var seen: String? = null
        BootSafe.step("herdr", { name, _ -> seen = name }) { throw IllegalStateException("startForeground not allowed") }
        assertEquals("herdr", seen)
    }

    @Test fun aBackgroundCrashWhileTheAppOpensIsRecordedAndSpared() {
        val crashDir = File(tmp, "crash")
        var delegated = 0
        val h = CrashLog.Handler(crashDir, "0.2.5.1") { _, _ -> delegated++ }
        h.spareBackgroundUntil = System.currentTimeMillis() + 60_000
        val t = Thread({ }, "outlaw-optional-start")
        h.uncaughtException(t, IllegalStateException("Herdr could not start"))
        assertEquals(0, delegated)
        assertEquals(1, h.spared)
        val written = CrashLog.recent(crashDir, 1).single().readText()
        assertTrue(written, written.contains("thread=background") && written.contains("IllegalStateException"))
        // after the window, a crash closes the app as before
        h.spareBackgroundUntil = 0
        h.uncaughtException(t, IllegalStateException("later"))
        assertEquals(1, delegated)
    }

    @Test fun theReportOfTheLastLaunchIsTheCrashFileWrittenSinceIt() {
        val crashDir = File(tmp, "crash")
        CrashLog.write(crashDir, "old crash", 1_000L)!!.setLastModified(1_000L)
        assertNull(CrashLog.reportSince(null, crashDir, 50_000L))
        CrashLog.write(crashDir, "the launch crash", 60_000L)!!.setLastModified(60_000L)
        assertEquals("the launch crash", CrashLog.reportSince(null, crashDir, 50_000L))
    }
}
