package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.ToolDialect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenEstimateTest {
    @Test
    fun latinAndCjkUseTheirOwnRatios() {
        val t = TokenEstimate()
        assertEquals(10, t.rawTokens("a".repeat(36)))
        assertEquals(10, t.rawTokens("漢".repeat(15)))
        assertEquals(0, t.rawTokens(""))
        // Mixed text adds both classes.
        assertEquals(20, t.rawTokens("a".repeat(36) + "字".repeat(15)))
    }

    @Test
    fun messagesCountCallsOpaqueBlocksAndImages() {
        val t = TokenEstimate()
        val plain = t.rawTokens(ModelMessage.Assistant("hello"))
        val withCall = t.rawTokens(ModelMessage.Assistant("hello", listOf(ToolCall("c1", "read_file", "{\"path\":\"a.kt\"}"))))
        val withOpaque = t.rawTokens(ModelMessage.Assistant("hello", opaque = listOf(OpaqueBlock(ToolDialect.ANTHROPIC_MESSAGES, "thinking", "x".repeat(400)))))
        val withImage = t.rawTokens(ModelMessage.User("look", listOf("/tmp/shot.png")))
        assertTrue(withCall > plain)
        assertEquals(plain + 100, withOpaque)
        assertTrue(withImage >= TokenEstimate.IMAGE_TOKENS)
    }

    @Test
    fun calibrationConvergesOnTheProviderReport() {
        val t = TokenEstimate()
        val key = TokenEstimate.keyFor(ToolDialect.GEMINI_FUNCTIONS)!!
        repeat(20) { t.calibrate(key, rawEstimate = 1_000, reportedInputTokens = 1_300) }
        assertEquals(1.3, t.factor(key), 0.01)
        assertEquals(1_300, t.estimate("a".repeat(3_600), key))
        // Other dialects are unaffected; the snapshot round-trips.
        assertEquals(1.0, t.factor("OPENAI_RESPONSES"), 0.0)
        assertEquals(t.factor(key), TokenEstimate(t.snapshot()).factor(key), 0.0)
        // Absurd reports are clamped.
        repeat(50) { t.calibrate(key, 1_000, 100_000) }
        assertEquals(TokenEstimate.MAX_FACTOR, t.factor(key), 0.001)
    }

    @Test
    fun overflowRaisesTheFactorButNeverLowersIt() {
        val t = TokenEstimate()
        t.raiseAfterOverflow("k", rawEstimate = 1_000, atLeastTokens = 1_500)
        assertEquals(1.5, t.factor("k"), 0.0001)
        t.raiseAfterOverflow("k", rawEstimate = 1_000, atLeastTokens = 1_100)
        assertEquals(1.5, t.factor("k"), 0.0001)
    }
}
