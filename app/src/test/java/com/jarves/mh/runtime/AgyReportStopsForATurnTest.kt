package com.jarves.mh.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.ui.agy.AgyReportCache
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic R3 S1: an agy /usage report still running when the next turn starts is stopped by the bridge, so only one agy
 * process is alive; a report stopped that way is not kept as a failure. The real bridge, with a real child process
 * (a long `sleep`) standing for `agy --print /usage` and counted. Robolectric: the turn's own agy is not installed, so
 * the turn is announced and ends right after; nothing else may be alive once it has started.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AgyReportStopsForATurnTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val bridge = AntigravityRuntimeBridge(context, { "gemini-3-pro" }, { "high" }, { null }, { _, _ -> })
    private val reports = Collections.synchronizedList(mutableListOf<Process>())

    @Before fun setUp() {
        TelemetryHub.clear()
        bridge.reportLauncher = { _, _, _ -> ProcessBuilder("sleep", "60").start().also { reports += it } }
    }

    @After fun tearDown() {
        reports.forEach { runCatching { it.destroyForcibly() } }
        TelemetryHub.clear()
    }

    private fun alive() = reports.count { it.isAlive }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!cond() && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue(what, cond())
    }

    private fun startTurn() = runBlocking {
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), "salut", emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
    }

    @Test fun aTurnStopsTheRunningReportSoOnlyOneAgyIsAlive() = runBlocking {
        val report = async(Dispatchers.IO) { runCatching { bridge.slashReport("usage") } }
        waitFor("the report's agy started") { alive() == 1 }
        startTurn()
        assertEquals("no report agy is alive once the turn started", 0, alive())
        val outcome = report.await()
        assertTrue("the report says it was stopped for a turn: $outcome", outcome.exceptionOrNull() is AgyReportPreempted)
    }

    @Test fun aReportStoppedForATurnIsNotCachedAsFailed() = runBlocking {
        val cache = AgyReportCache { 1_000_000L }
        val tap = async(Dispatchers.IO) {
            cache.refresh("usage", "a@x", bridge::turnLive) { AgySlash.reportRows(bridge.slashReport("usage")) }
        }
        waitFor("the report's agy started") { alive() == 1 }
        startTurn()
        assertNull("stopped, not an answer", tap.await())
        assertNull("nothing is kept: no « failed » for 20 s", cache.shown("usage", "a@x"))
        assertEquals(1, reports.size)
    }
}
