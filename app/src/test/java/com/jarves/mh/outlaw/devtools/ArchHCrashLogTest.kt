package com.jarves.mh.outlaw.devtools

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * G16: a real uncaught throwable on a real thread goes through the installed process handler, which writes a crash
 * file with the throwable classes and frames only (no message, no cause message, no suppressed message, no thread
 * name), then hands the throwable to the platform's previous handler. Installing twice does not wrap twice; only the
 * newest 5 files are kept. New API: red on b71660fc by construction (removed from the redarchh step).
 */
class ArchHCrashLogTest {
    private lateinit var dir: File
    private var saved: Thread.UncaughtExceptionHandler? = null

    @Before fun setUp() {
        saved = Thread.getDefaultUncaughtExceptionHandler()
        dir = Files.createTempDirectory("archh-crash").toFile()
    }

    @After fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(saved)
        dir.deleteRecursively()
    }

    private fun boom(): Nothing {
        val cause = IOException("open /sdcard/Projets/secret-plan.txt key=sk-ant-api03-CAUSESECRET")
        val e = IllegalStateException("PROMPT: écris-moi le mot de passe hunter2", cause)
        e.addSuppressed(RuntimeException("SUPPRESSED-PROMPT-TEXT"))
        throw e
    }

    @Test
    fun aRealCrashWritesClassesAndFramesButNoMessageThenReachesThePlatformHandler() {
        var seen: Throwable? = null
        val platform = Thread.UncaughtExceptionHandler { _, t -> seen = t }
        Thread.setDefaultUncaughtExceptionHandler(platform)
        CrashLog.install(dir, "1.2.8-test")

        val t = Thread({ boom() }, "worker PROMPT-IN-THREAD-NAME")
        t.start(); t.join(10_000)

        assertTrue("the platform handler still runs", seen is IllegalStateException)
        val files = dir.listFiles().orEmpty().filter { it.name.startsWith("crash-") }
        assertEquals(1, files.size)
        val log = files.single().readText()
        assertTrue(log, log.contains("java.lang.IllegalStateException"))
        assertTrue(log, log.contains("Caused by: java.io.IOException"))
        assertTrue(log, log.contains("Suppressed: java.lang.RuntimeException"))
        assertTrue(log, log.contains("\tat com.jarves.mh.outlaw.devtools.ArchHCrashLogTest.boom(ArchHCrashLogTest.kt:"))
        assertTrue(log, log.contains("1.2.8-test") && log.contains("thread=background"))
        for (leak in listOf("PROMPT", "hunter2", "mot de passe", "sk-ant", "CAUSESECRET", "secret-plan", "/sdcard", "SUPPRESSED", "THREAD-NAME")) {
            assertFalse("leaked <$leak>: $log", log.contains(leak))
        }
    }

    @Test
    fun installingTwiceRepointsInsteadOfWrappingAndOnlyTheNewestFiveAreKept() {
        var calls = 0
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> calls++ }
        val first = CrashLog.install(File(dir, "old"), "a")
        val second = CrashLog.install(dir, "b")
        assertSame(first, second)
        assertSame(second, Thread.getDefaultUncaughtExceptionHandler())
        repeat(7) { i ->
            second.uncaughtException(Thread.currentThread(), IllegalArgumentException("secret $i"))
        }
        assertEquals("the previous handler ran once per crash, not twice", 7, calls)
        val kept = dir.listFiles().orEmpty().filter { it.name.startsWith("crash-") }
        assertEquals(CrashLog.KEEP, kept.size)
        assertFalse(File(dir, "old").listFiles().orEmpty().isNotEmpty())
        kept.forEach { assertFalse(it.readText().contains("secret")) }
    }
}
