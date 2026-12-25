package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AntigravityModelParserTest {
    @Test
    fun signedOutOutputIsReportedAsSignInRequired() {
        val out = "Fetching available models...\nError: Please sign in to view available models. Launch the CLI without arguments to sign in.\n"
        assertThrows(AntigravityModelParser.SignInRequiredException::class.java) { AntigravityModelParser.parse(out) }
    }

    @Test
    fun plainListAfterHeader() {
        val out = "Fetching available models...\nAvailable models:\n  gemini-3.6-flash-high\n  gemini-3.1-pro-low\n  claude-sonnet-4-6\n"
        assertEquals(listOf("gemini-3.6-flash-high", "gemini-3.1-pro-low", "claude-sonnet-4-6"), AntigravityModelParser.parse(out))
    }

    @Test
    fun bulletsMarkersAndDisplayNames() {
        val out = listOf(
            "Available models:",
            "* gemini-3.8-flash-high (current)",
            "- Gemini 3.6 Flash (Medium)   gemini-3.6-flash-medium",
            "\u2022 gpt-oss-120b-medium - GPT OSS 120B",
            "\u001B[32m> claude-opus-4-6-thinking\u001B[0m",
        ).joinToString("\n")
        assertEquals(
            listOf("gemini-3.8-flash-high", "gemini-3.6-flash-medium", "gpt-oss-120b-medium", "claude-opus-4-6-thinking"),
            AntigravityModelParser.parse(out),
        )
    }

    @Test
    fun sameLineCommaList() {
        val out = "Error: unknown model foo; available models: gemini-3.6-flash-high, gemini-3.1-pro-high"
        assertEquals(listOf("gemini-3.6-flash-high", "gemini-3.1-pro-high"), AntigravityModelParser.parse(out))
    }

    @Test
    fun noHeaderSkipsProseWords() {
        val out = "Fetching available models...\ngemini-3.6-flash-low\nDone.\n"
        assertEquals(listOf("gemini-3.6-flash-low"), AntigravityModelParser.parse(out))
    }
}
