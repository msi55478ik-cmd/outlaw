package com.jarves.mh.ui.v2arch

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class TelemetryFormatTest {
    @Test fun ratesAndTokensFollowTheLocale() {
        assertEquals("0", TelemetryFormat.rate(0.0, Locale.FRENCH))
        assertEquals("6,2", TelemetryFormat.rate(6.24, Locale.FRENCH))
        assertEquals("38", TelemetryFormat.rate(38.4, Locale.US))
        assertEquals("840", TelemetryFormat.tokens(840, Locale.FRENCH))
        assertEquals("12,3k", TelemetryFormat.tokens(12_300, Locale.FRENCH))
        assertEquals("12k", TelemetryFormat.tokens(12_000, Locale.US))
        assertEquals("1.05M", TelemetryFormat.tokens(1_048_576, Locale.US))
    }
}
