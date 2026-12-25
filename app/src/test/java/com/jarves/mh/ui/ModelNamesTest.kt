package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelNamesTest {
    @Test
    fun `gemini ids split family and effort`() {
        val n = ModelNames.parse("gemini-3.6-flash-high")
        assertEquals("Gemini 3.6 Flash", n.label)
        assertEquals("gemini-3.6-flash", n.family)
        assertEquals("high", n.effort)
    }

    @Test
    fun `claude versions read as dotted numbers`() {
        assertEquals("Claude Sonnet 4.6", ModelNames.parse("claude-sonnet-4-6").label)
        assertEquals("Claude Sonnet 5.5", ModelNames.parse("claude-sonnet-5-5-low").label)
        assertEquals("low", ModelNames.parse("claude-sonnet-5-5-low").effort)
        assertEquals("Claude Opus 4.6 Thinking", ModelNames.parse("claude-opus-4-6-thinking").label)
    }

    @Test
    fun `acronyms and sizes are upper case`() {
        val n = ModelNames.parse("gpt-oss-120b-medium")
        assertEquals("GPT OSS 120B", n.label)
        assertEquals("medium", n.effort)
    }

    @Test
    fun `xhigh and max are efforts`() {
        assertEquals("xhigh", ModelNames.parse("gemini-4-argon-xhigh").effort)
        assertEquals("Gemini 4 Argon", ModelNames.parse("gemini-4-argon-max").label)
    }
}
