package com.jarves.mh.v2arch.telemetry

import com.jarves.mh.runtime.AntigravityEventParser
import com.jarves.mh.runtime.AntigravityParsedEvent
import com.jarves.mh.runtime.agyPillContextTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import com.jarves.mh.v2arch.coordinator.CoordinatorEvent
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import com.jarves.mh.v2arch.coordinator.TurnUsage
import org.junit.Test

/**
 * Critic round 1 on the pill (MUST 1, SHOULD 1, SHOULD 3): the next turn's % may start only from agy's own last report for
 * the SAME agy conversation (never after Retry / Edit / « Résumer et continuer », which start a new one; never from
 * another engine's count), and a result that spans several model calls is not taken as a context size.
 */
class AgyPillSeedTest {
    private val reports = HashMap<String, Long>()
    private val seeds = AgyContextSeeds()

    @Test fun theSameConversationCarriesAgysLastReport() {
        assertNull("first agy run of the chat", seeds.seedFor("p/c1", "run1", resumesConversation = false, contextOf = reports::get))
        reports["run1"] = 300_000
        assertEquals(300_000L, seeds.seedFor("p/c1", "run2", resumesConversation = true, contextOf = reports::get))
    }

    @Test fun retryEditOrSummaryStartANewConversationSoNoSeed() {
        seeds.seedFor("p/c1", "run1", resumesConversation = false, contextOf = reports::get)
        reports["run1"] = 900_000
        assertNull(seeds.seedFor("p/c1", "run2", resumesConversation = false, contextOf = reports::get))
        // and the turn after the new conversation's first run seeds from that run, not the old one
        reports["run2"] = 12_000
        assertEquals(12_000L, seeds.seedFor("p/c1", "run3", resumesConversation = true, contextOf = reports::get))
    }

    @Test fun anotherChatOrAChatThatNeverRanAgyHasNoSeed() {
        seeds.seedFor("p/c1", "run1", resumesConversation = false, contextOf = reports::get)
        reports["run1"] = 300_000
        assertNull(seeds.seedFor("p/c2", "run9", resumesConversation = true, contextOf = reports::get))
    }

    @Test fun aResultOverSeveralModelCallsIsNotAContextSize() {
        fun result(turns: String) = AntigravityEventParser.parse(
            """{"event":"result","result":{"conversation_id":"c","status":"SUCCESS","response":"ok",$turns"usage":{"input_tokens":40000,"output_tokens":10,"cache_read_tokens":2000}}}""",
        ) as AntigravityParsedEvent.Result
        assertEquals(42_000L, agyPillContextTokens(result(""""num_turns":1,""")))
        assertEquals(42_000L, agyPillContextTokens(result("")))
        assertNull(agyPillContextTokens(result(""""num_turns":3,""")))
    }

    /** Critic round 2 MUST 1 with the bridge's own filter: an agentic result (num_turns 3) reports nothing, so the next run has no %. */
    @Test fun anAgenticResultLeavesTheNextRunWithoutAPercent() {
        TelemetryHub.clear()
        fun result(turns: Int, input: Long) = AntigravityEventParser.parse(
            """{"event":"result","result":{"conversation_id":"c","status":"SUCCESS","response":"ok","num_turns":$turns,"usage":{"input_tokens":$input,"output_tokens":10}}}""",
        ) as AntigravityParsedEvent.Result
        fun run(id: String, resumes: Boolean, turns: Int, input: Long) {
            TelemetryHub.agyRunStarting(id, resumes)
            TelemetryHub.turnStarting(id, "gemini-3-pro", TelemetryHub.agyContextSeed(seeds, "p/c9", id))
            agyPillContextTokens(result(turns, input))?.let { TelemetryHub.reportContext(id, it) }
            TelemetryHub.onEvent(CoordinatorEvent.Done(id, TurnUsage()))
        }
        run("t1", resumes = false, turns = 1, input = 80_000)
        run("t2", resumes = true, turns = 3, input = 400_000)
        TelemetryHub.agyRunStarting("t3", true)
        TelemetryHub.turnStarting("t3", "gemini-3-pro", TelemetryHub.agyContextSeed(seeds, "p/c9", "t3"))
        assertNull(TelemetryPill.of(TelemetryHub.current.value).percent)
        TelemetryHub.clear()
    }
}
