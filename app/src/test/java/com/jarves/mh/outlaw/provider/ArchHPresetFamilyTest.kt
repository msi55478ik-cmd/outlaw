package com.jarves.mh.outlaw.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ARCH-H item 21 (LT-4): Éco / Normal / Max pick the vendor's current model ids. The ids below are the ones the live
 * model lists returned in LIVE_TEST (version-numbered: gemini-3.8-flash, claude-opus-5-5, gpt-5.1-codex). Before the fix
 * « gemini-3-flash » never matched « gemini-3.8-flash » and Éco/Max silently kept the chosen model; a bare prefix also
 * picked flash-lite / -image / -tts for « flash » and gpt-5-mini for « gpt-5 ». Runs the real Presets.choose and
 * Presets.routerOptions.
 */
class ArchHPresetFamilyTest {
    private val gemini = listOf(
        "gemini-2.5-flash", "gemini-2.5-flash-image", "gemini-2.5-flash-preview-tts", "gemini-2.5-pro",
        "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.8-pro-preview", "gemini-embedding-001", "gemini-4-argon",
    )

    @Test
    fun versionNumberedGeminiIdsArePickedPerTierAndRouterUsesThem() {
        assertEquals("gemini-3.5-flash-lite", Presets.choose(ProviderId.GEMINI, ModelTier.CHEAP, gemini))
        assertEquals("gemini-3.8-flash", Presets.choose(ProviderId.GEMINI, ModelTier.DEFAULT, gemini))
        assertEquals("gemini-3.8-pro-preview", Presets.choose(ProviderId.GEMINI, ModelTier.STRONG, gemini))
        val head = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "g")
        val eco = Presets.routerOptions(Presets.ECO, listOf(head), mapOf(head to gemini))
        assertEquals("gemini-3.5-flash-lite", eco.chain.first().model)
        val max = Presets.routerOptions(Presets.MAX, listOf(head), mapOf(head to gemini))
        assertEquals("gemini-3.8-pro-preview", max.chain.first().model)
        // A flash pattern never takes an image, tts or lite model, and an unknown codename is not guessed.
        val noPlainFlash = listOf("gemini-3.8-flash-image", "gemini-3.8-flash-preview-tts", "gemini-4-argon")
        assertNull(Presets.choose(ProviderId.GEMINI, ModelTier.DEFAULT, noPlainFlash))
        // A stable id beats its own preview at the same version; a date never outranks a version.
        assertEquals("gemini-3.8-flash", Presets.choose(ProviderId.GEMINI, ModelTier.DEFAULT, listOf("gemini-3.8-flash-preview-09-2026", "gemini-3.8-flash")))
        assertEquals("gemini-3.8-flash", Presets.choose(ProviderId.GEMINI, ModelTier.DEFAULT, listOf("gemini-2.5-flash-preview-20261001", "gemini-3.8-flash")))
    }

    @Test
    fun claudeAndGptPickTheNewestOfTheRightFamily() {
        val claude = listOf("claude-haiku-4-5-20251001", "claude-sonnet-4-5", "claude-opus-4-1-20250805", "claude-opus-5-5", "claude-opus-5")
        assertEquals("claude-opus-5-5", Presets.choose(ProviderId.ANTHROPIC, ModelTier.STRONG, claude))
        assertEquals("claude-haiku-4-5-20251001", Presets.choose(ProviderId.ANTHROPIC, ModelTier.CHEAP, claude))
        val gpt = listOf("gpt-4.1", "gpt-5", "gpt-5-mini", "gpt-5-nano", "gpt-5.1-codex", "gpt-5.1-codex-mini", "gpt-5.1")
        assertEquals("gpt-5.1-codex", Presets.choose(ProviderId.OPENAI, ModelTier.DEFAULT, gpt))
        assertEquals("gpt-5-mini", Presets.choose(ProviderId.OPENAI, ModelTier.CHEAP, gpt))
        // « gpt-5 » as a family is gpt-5 / gpt-5.1 / dated snapshots, never gpt-5-mini.
        assertEquals("gpt-5.1", Presets.choose(ProviderId.OPENAI, ModelTier.DEFAULT, listOf("gpt-5-mini", "gpt-5", "gpt-5.1", "gpt-5-2025-08-07")))
    }
}
