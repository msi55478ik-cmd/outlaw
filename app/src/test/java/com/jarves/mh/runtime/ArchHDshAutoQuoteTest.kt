package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H item 13 (RV-126 b4): the English source message of the Auto-only refusal quotes the mode name like the
 * resource does (\"Auto\"), and the enum still round-trips from its own message (the reducer matches the constant).
 */
class ArchHDshAutoQuoteTest {
    @Test
    fun theAutoOnlyMessageQuotesTheModeAndStillRoundTrips() {
        assertTrue(DshFailure.AUTO_ONLY.message, DshFailure.AUTO_ONLY.message.contains("\"Auto\""))
        assertEquals(DshFailure.AUTO_ONLY, DshFailure.fromMessage(DshFailure.AUTO_ONLY.message))
    }
}
