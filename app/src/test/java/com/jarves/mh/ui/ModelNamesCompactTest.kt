package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Minor 7: the pill's compact model name. */
class ModelNamesCompactTest {
    @Test fun dropsTheVendorAndKeepsTheVersion() {
        assertEquals("Sonnet 4.6", ModelNames.compact("Claude Sonnet 4.6"))
        assertEquals("Opus 4.6 Thinking", ModelNames.compact(ModelNames.parse("claude-opus-4-6-thinking").label))
        assertEquals("Flash 3.6", ModelNames.compact(ModelNames.parse("gemini-3.6-flash-high").label))
        assertEquals("OSS 120B", ModelNames.compact(ModelNames.parse("gpt-oss-120b-medium").label))
        assertEquals("Kimi K2", ModelNames.compact("Kimi K2"))
        assertEquals("Défaut", ModelNames.compact("Défaut"))
    }
}
