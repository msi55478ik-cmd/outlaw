package com.jarves.mh.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * ARCH-H RV-127 S1: a silent warm agy (stdin kept open, no answer) is remembered per installed agy version across app
 * starts, so the 30 s fallback is not paid again on every app start. Real [AgyWarmPool] + real fake-CLI processes,
 * real SharedPreferences (Robolectric), and the real bridge wiring (its pool reads the bridge's own prefs file and
 * the installed agy version marker). Each new pool below stands for a new app start.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArchHAgyWarmVerdictTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = Files.createTempDirectory("archhverdict").toFile()
    private val started = mutableListOf<Process>()

    @After
    fun tearDown() {
        started.forEach { runCatching { it.destroyForcibly() } }
        dir.deleteRecursively()
    }

    private val answersOnlyOnce = "IFS= read -r line; echo '{\"type\":\"result\",\"status\":\"SUCCESS\"}'; while IFS= read -r line; do :; done"
    private val neverAnswers = "while IFS= read -r line; do :; done"
    private val answersEveryLine = "while IFS= read -r line; do echo '{\"type\":\"result\",\"status\":\"SUCCESS\"}'; done"

    /** One app start's warm 2nd message against [script]; returns whether agy answered on the open stdin. */
    private fun warmSecondMessage(pool: AgyWarmPool, script: String): Boolean {
        val out = File(dir, "out-${System.nanoTime()}.jsonl")
        val p = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).redirectOutput(out).start().also { started += it }
        p.outputStream.write("{\"event\":\"user\"}\n".toByteArray()); p.outputStream.flush()
        val deadline = System.currentTimeMillis() + 5_000
        while (out.length() == 0L && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("fake agy answered turn 1", out.length() > 0)
        val key = AgyWarmPool.key("p1", "gemini-3-pro", "high", "AUTO", emptyMap())
        pool.park(AgyWarmSession(key, p, out, out.length(), "conv-1"))
        val taken = pool.take(key, "conv-1")
        assertNotNull(taken)
        val answered = pool.sendToWarm(taken!!, "{\"event\":\"user\"}\n".toByteArray()) { false }
        if (answered) { pool.markWorks(); pool.park(taken) }
        pool.shutdown()
        return answered
    }

    private class MemoryVerdicts : AgyWarmVerdicts {
        var version: String? = null
        var strikes = 0
        override fun isUnsupported(agyVersion: String) = version == agyVersion && strikes >= AgyWarmVerdicts.STRIKES_TO_DISABLE
        override fun strike(agyVersion: String) { strikes = if (version == agyVersion) strikes + 1 else 1; version = agyVersion }
        override fun works(agyVersion: String) { version = null; strikes = 0 }
    }

    private fun newRun(store: AgyWarmVerdicts, version: () -> String) =
        AgyWarmPool(60_000, 600).also { it.rememberVerdicts(store, version) }

    @Test
    fun twoSilentAppStartsTurnWarmOffForThatAgyVersionOnlyAndANewVersionIsTriedAgain() {
        val prefs = context.getSharedPreferences("archh-verdict-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        val store = PrefsAgyWarmVerdicts(prefs)
        var installed = "1.10.0"
        val run1 = newRun(store) { installed }
        assertFalse(run1.warmUnsupported)
        assertFalse(warmSecondMessage(run1, answersOnlyOnce))
        assertTrue("this app run falls back at once", run1.warmUnsupported)
        // App start 2: one silence may have been a slow network, so warm is tried again; a 2nd silent start remembers it.
        val run2 = newRun(store) { installed }
        assertFalse("one silence is not a verdict", run2.warmUnsupported)
        assertFalse(warmSecondMessage(run2, answersOnlyOnce))
        val run3 = newRun(store) { installed }
        assertTrue("remembered across app starts for agy 1.10.0", run3.warmUnsupported)
        // The verdict survives a fresh SharedPreferences reader (as after a process restart).
        assertTrue(newRun(PrefsAgyWarmVerdicts(context.getSharedPreferences("archh-verdict-test", Context.MODE_PRIVATE))) { installed }.warmUnsupported)
        installed = "1.11.0"
        assertFalse("a new agy version is tried warm again", newRun(store) { installed }.warmUnsupported)
        // No version known (agy not installed yet): nothing is stored, the in-run rule still applies.
        val blank = newRun(store) { "" }
        assertFalse(warmSecondMessage(blank, answersOnlyOnce))
        assertTrue(blank.warmUnsupported)
        assertFalse(newRun(store) { "" }.warmUnsupported)
    }

    @Test
    fun aWarmTurnThatWorksClearsTheSilenceCount() {
        val store = MemoryVerdicts()
        val run1 = newRun(store) { "1.10.0" }
        assertFalse(warmSecondMessage(run1, answersOnlyOnce))
        assertEquals(1, store.strikes)
        val run2 = newRun(store) { "1.10.0" }
        assertTrue(warmSecondMessage(run2, answersEveryLine))
        assertEquals("a working warm turn clears the count", 0, store.strikes)
        assertFalse(warmSecondMessage(newRun(store) { "1.10.0" }, answersOnlyOnce))
        assertFalse("1 strike again, not 2", newRun(store) { "1.10.0" }.warmUnsupported)
        // A stop during the wait is not a silence: no strike. The fake agy here never answers (an answering one would
        // make sendToWarm return true before the stop flag is ever read, which is not the case under test).
        val run4 = newRun(store) { "1.10.0" }
        val before = store.strikes
        val out = File(dir, "stop.jsonl")
        val p = ProcessBuilder("sh", "-c", neverAnswers).redirectErrorStream(true).redirectOutput(out).start().also { started += it }
        val s = AgyWarmSession("k", p, out, 0, null)
        assertFalse(run4.sendToWarm(s, "{\"event\":\"user\"}\n".toByteArray()) { true })
        assertEquals(before, store.strikes)
    }

    @Test
    fun theBridgeKeepsTheVerdictInItsOwnPrefsForTheInstalledAgyVersion() {
        context.getSharedPreferences(PrefsAgyWarmVerdicts.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        fun bridge() = AntigravityRuntimeBridge(context, { "gemini-3-pro" }, { "high" }, { null }, { _, _ -> })
        fun poolOf(b: AntigravityRuntimeBridge): AgyWarmPool =
            AntigravityRuntimeBridge::class.java.getDeclaredField("warmPool").apply { isAccessible = true }.get(b) as AgyWarmPool
        val b1 = bridge()
        val installer = AntigravityRuntimeBridge::class.java.getDeclaredField("installer").apply { isAccessible = true }.get(b1)
        val marker = installer.javaClass.getDeclaredField("agyMarker").apply { isAccessible = true }.get(installer) as File
        marker.parentFile?.mkdirs()
        marker.writeText("1.10.0\n")
        try {
            poolOf(b1).markUnsupported()
            assertTrue(poolOf(b1).warmUnsupported)
            assertFalse("app start 2: tried again", poolOf(bridge()).warmUnsupported)
            poolOf(bridge()).markUnsupported()
            assertTrue("app start 3: remembered for the installed agy", poolOf(bridge()).warmUnsupported)
            marker.writeText("1.11.0\n")
            assertFalse("agy updated: tried warm again", poolOf(bridge()).warmUnsupported)
        } finally {
            marker.delete()
        }
    }
}
