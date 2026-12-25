package com.jarves.mh.ui

import com.jarves.mh.harness.ReviewFinding
import com.jarves.mh.harness.ReviewVerdict
import com.jarves.mh.harness.TurnReview
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** R2-M4 copy-log text and minors 3/4 review flags. */
class CardLogTest {
    @Test fun cardLog_carriesFacts_andIsRedacted() {
        val log = cardLogText(
            "review",
            listOf("error" to "La relecture a échoué", "raw" to "POST https://x.googleapis.com/v1?key=AIzaSECRET token=abc123", "empty" to null),
            agentLog = "line1\nAuthorization: Bearer ya29.SECRETTOKEN\nlast line",
            version = "0.3.0",
        )
        assertTrue(log.startsWith("Outlaw 0.3.0 · review\n"))
        assertTrue(log.contains("error: La relecture a échoué"))
        assertFalse(log.contains("empty:"))
        assertFalse(log.contains("AIzaSECRET"))
        assertFalse(log.contains("abc123"))
        assertFalse(log.contains("SECRETTOKEN"))
        assertTrue(log.contains("last line"))
    }

    @Test fun partialOkReview_isNotGreen() {
        val r = TurnReview(ReviewVerdict.OK, emptyList(), raw = "OK", truncated = true)
        assertTrue(r.partialOk)
        assertFalse(r.worthSending)
        assertFalse(TurnReview(ReviewVerdict.OK, emptyList(), raw = "OK").partialOk)
    }

    @Test fun rawReview_thatSaysOk_offersNothingToSend() {
        assertTrue(TurnReview(ReviewVerdict.UNKNOWN, emptyList(), raw = "Rien à corriger, le code est propre.").rawSaysOk)
        assertFalse(TurnReview(ReviewVerdict.UNKNOWN, emptyList(), raw = "Rien à corriger, le code est propre.").worthSending)
        assertTrue(TurnReview(ReviewVerdict.UNKNOWN, emptyList(), raw = "LGTM").rawSaysOk)
        val notOk = TurnReview(ReviewVerdict.UNKNOWN, emptyList(), raw = "Il y a un bug dans cart.ts : le total ignore la remise.")
        assertFalse(notOk.rawSaysOk)
        assertTrue(notOk.worthSending)
        assertTrue(TurnReview(ReviewVerdict.FIX, listOf(ReviewFinding("a.kt", 3, "x")), raw = "").worthSending)
    }
}
