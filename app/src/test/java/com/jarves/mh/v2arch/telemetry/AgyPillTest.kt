package com.jarves.mh.v2arch.telemetry

import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.v2arch.coordinator.CoordinatorEvent
import com.jarves.mh.v2arch.coordinator.EngineAdapter
import com.jarves.mh.v2arch.coordinator.EngineCoordinator
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Antigravity side of the honest pill: agy's own context report, the chat's last report, the window table. */
class AgyPillTest {
    @After fun tearDown() = TelemetryHub.clear()

    @Test fun beforeAgyReportsThePillIsHidden() {
        TelemetryHub.turnStarting("run1", "gemini-3-pro")
        TelemetryHub.onEvent(CoordinatorEvent.Stream("run1", "x".repeat(4_000)))
        val pill = TelemetryPill.of(TelemetryHub.current.value)
        assertNull(pill.percent)
        assertNull(pill.tokensPerSecond)
        assertFalse(pill.visible)
        assertFalse(TelemetryPill.of(null).visible)
    }

    @Test fun agyContextReportGivesItsPercent() {
        TelemetryHub.turnStarting("run1", "gemini-3-pro")
        TelemetryHub.reportContext("run1", 104_858)
        val pill = TelemetryPill.of(TelemetryHub.current.value)
        assertEquals(10, pill.percent)
        assertFalse(pill.belowOne)
        assertNull("agy's report times no stream: no rate", pill.tokensPerSecond)
        assertTrue(pill.visible)
    }

    @Test fun theChatsLastAgyReportSeedsTheNextTurn() {
        TelemetryHub.turnStarting("run2", "gemini-3-flash-high", contextSeed = 524_288)
        assertEquals(50, TelemetryPill.of(TelemetryHub.current.value).percent)
    }

    @Test fun theCoordinatorSeedsFromTheChat() {
        val c = EngineCoordinator(EngineAdapter.forEngine(com.jarves.mh.model.AgentKind.ANTIGRAVITY), publish = {}, modelOf = { "gemini-3-pro" }, contextSeedOf = { 209_716 })
        c.accept(RuntimeEvent.SessionStarted("run3"))
        assertEquals(20, TelemetryPill.of(TelemetryHub.current.value).percent)
    }

    @Test fun aTinyRealReportReadsBelowOneNotZero() {
        TelemetryHub.turnStarting("run1", "gemini-3-pro")
        TelemetryHub.reportContext("run1", 4_000)
        val pill = TelemetryPill.of(TelemetryHub.current.value)
        assertEquals(0, pill.percent)
        assertTrue(pill.belowOne)
    }

    @Test fun unknownModelWindowShowsNoPercentEvenWithAReport() {
        TelemetryHub.turnStarting("run1", "")
        TelemetryHub.reportContext("run1", 50_000)
        assertNull(TelemetryPill.of(TelemetryHub.current.value).percent)
        TelemetryHub.turnStarting("run4", "some-new-model")
        TelemetryHub.reportContext("run4", 50_000)
        assertNull(TelemetryPill.of(TelemetryHub.current.value).percent)
    }

    @Test fun documentedWindows() {
        assertEquals(1_048_576L, ContextWindows.forModel("gemini-3.6-flash-high"))
        assertEquals(200_000L, ContextWindows.forModel("claude-sonnet-5-5-low"))
        assertNull(ContextWindows.forModel(""))
        assertNull(ContextWindows.forModel("mystery-model"))
    }
}
