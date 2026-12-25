package com.jarves.mh.v2arch.telemetry

import com.jarves.mh.v2arch.coordinator.CoordinatorEvent
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import com.jarves.mh.v2arch.coordinator.TurnUsage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Critic round 2 MUST 1, through the real [TelemetryHub]: a turn that did not report must not pass the older % on. Only a
 * run's OWN agy report may seed the next run; a seed that was carried into a run (and not confirmed by a report there)
 * stops with that run, so the turn after shows no % (just the glyph), never a frozen number.
 */
class AgyPillCarryTest {
    private val model = "gemini-3-pro"
    private val chat = "p/c1"
    private lateinit var seeds: AgyContextSeeds

    @Before fun setUp() { TelemetryHub.clear(); seeds = AgyContextSeeds() }
    @After fun tearDown() = TelemetryHub.clear()

    /** What the bridge and the coordinator do at a run's start: the bridge's word on resuming, then the seeded start. */
    private fun startRun(id: String, resumes: Boolean = true) {
        TelemetryHub.agyRunStarting(id, resumes)
        TelemetryHub.turnStarting(id, model, TelemetryHub.agyContextSeed(seeds, chat, id))
    }

    private fun pill() = TelemetryPill.of(TelemetryHub.current.value?.takeIf { it.running })

    private fun reportingRun(id: String, tokens: Long, resumes: Boolean = true) {
        startRun(id, resumes)
        TelemetryHub.reportContext(id, tokens)
        TelemetryHub.onEvent(CoordinatorEvent.Done(id, TurnUsage()))
    }

    /** The ways an agy run ends without a report of its own: agentic result (num_turns > 1), stopped, failed, no usage. */
    private val silentEnds: List<Pair<String, (String) -> Unit>> = listOf(
        "multi-call result, Done" to { id -> TelemetryHub.onEvent(CoordinatorEvent.Done(id, TurnUsage())) },
        "stopped" to { id -> TelemetryHub.onEvent(CoordinatorEvent.Error(id, "Stopped by user")) },
        "failed" to { id -> TelemetryHub.onEvent(CoordinatorEvent.Error(id, "agy exited 1")) },
        "no usage, some text" to { id -> TelemetryHub.onEvent(CoordinatorEvent.Stream(id, "ok")); TelemetryHub.onEvent(CoordinatorEvent.Done(id, TurnUsage())) },
    )

    @Test fun aReportCarriesToTheNextRunOfTheSameConversation() {
        reportingRun("run1", 300_000, resumes = false)
        startRun("run2")
        assertEquals(28, pill().percent) // 300,000 / 1,048,576
        assertTrue(pill().visible)
    }

    @Test fun aRunThatDidNotReportPassesNothingOn() {
        for ((how, end) in silentEnds) {
            setUp()
            reportingRun("a-$how", 300_000, resumes = false)
            startRun("b-$how")
            end("b-$how")
            startRun("c-$how")
            val p = pill()
            assertNull("$how: no carried %", p.percent)
            assertNull("$how: no carried ring", p.fraction)
            assertFalse("$how: only the glyph", p.visible)
            assertNull("$how: the snapshot holds no context", TelemetryHub.current.value?.contextTokens)
        }
    }

    @Test fun theChainNeverRestartsFromAnOlderReport() {
        reportingRun("r1", 300_000, resumes = false)
        startRun("r2"); TelemetryHub.onEvent(CoordinatorEvent.Done("r2", TurnUsage()))
        startRun("r3"); TelemetryHub.onEvent(CoordinatorEvent.Done("r3", TurnUsage()))
        startRun("r4")
        assertNull(pill().percent)
        // and a fresh report in r4 is shown, then carried to r5
        TelemetryHub.reportContext("r4", 524_288)
        assertEquals(50, pill().percent)
        TelemetryHub.onEvent(CoordinatorEvent.Done("r4", TurnUsage()))
        startRun("r5")
        assertEquals(50, pill().percent)
    }

    @Test fun noWordFromTheBridgeMeansNoSeed() {
        reportingRun("n1", 300_000, resumes = false)
        TelemetryHub.turnStarting("n2", model, TelemetryHub.agyContextSeed(seeds, chat, "n2"))
        assertNull(pill().percent)
    }

    @Test fun theSnapshotTellsAReportFromACarriedSeed() {
        reportingRun("s1", 300_000, resumes = false)
        assertEquals(300_000L, TelemetryHub.bySession.value["s1"]?.reportedContextTokens)
        startRun("s2")
        assertEquals(300_000L, TelemetryHub.bySession.value["s2"]?.contextTokens)
        assertNull("a seed is not a report", TelemetryHub.bySession.value["s2"]?.reportedContextTokens)
    }
}
