package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FL5: the journal keeps Google's verification link; effort variants from `agy models` (phone list). */
class Fl5RuntimeTest {
    private val phoneModels = listOf(
        "claude-sonnet-5-5-low", "claude-sonnet-5-5-medium", "claude-sonnet-5-5-high",
        "gemini-3-6-pro-low", "gemini-3-6-pro-high", "gemini-3-6-flash",
    )

    private fun effortArg(command: List<String>): String? = command.indexOf("--effort").takeIf { it >= 0 }?.let { command[it + 1] }
    private fun modelArg(command: List<String>): String? = command.indexOf("--model").takeIf { it >= 0 }?.let { command[it + 1] }

    @Test fun journalKeepsTheVerificationLinkWhole() {
        val link = "https://accounts.google.com/signin/continue?sarp=1&scc=1&plt=AKgnsbt"
        val out = redactDiagnostic("task failed: Please verify your account in your browser to continue: $link")
        assertTrue(out, out.endsWith(link))
    }

    @Test fun journalStillHidesOAuthAndOtherQueries() {
        val oauth = redactDiagnostic("open https://accounts.google.com/o/oauth2/auth?client_id=x&state=y&code_challenge=z")
        assertTrue(oauth, oauth.contains("/o/oauth2/auth?…"))
        assertEquals("https://example.com/cb?…", redactDiagnostic("https://example.com/cb?code=4/abcdefghijklmnop"))
        assertEquals("https://accounts.google.com/x?…", redactDiagnostic("https://accounts.google.com/x?access_token=secretvalue"))
        assertEquals("https://www.googleapis.com/v1?…", redactDiagnostic("https://www.googleapis.com/v1?key=abc"))
        assertTrue(redactDiagnostic("token=abcdef").contains("token=…"))
        val keep = "https://support.google.com/accounts/answer/40039?hl=fr&co=GENIE"
        assertEquals("open $keep now", redactDiagnostic("open $keep now"))
    }

    @Test fun suffixedVariantIsSentWholeAndNeverWithEffort() {
        for (stored in listOf("low", "medium", "high", "xhigh", "max", "")) {
            val command = antigravityCommand("claude-sonnet-5-5-low", stored, null)
            assertEquals("claude-sonnet-5-5-low", modelArg(command))
            assertNull("agy: --model X conflicts with --effort", effortArg(command))
        }
    }

    @Test fun defaultModelStillGetsEffortFlag() {
        assertEquals("high", effortArg(antigravityCommand("", "high", null)))
        assertNull(modelArg(antigravityCommand("", "high", null)))
    }

    @Test fun effortChipPicksTheSiblingVariant() {
        assertEquals("claude-sonnet-5-5-high", AgyEffort.variantFor("claude-sonnet-5-5-low", "high", phoneModels))
        // The bare id next to its variants: the chip moves to the variant (before: nothing happened).
        assertEquals("claude-sonnet-5-5-medium", AgyEffort.variantFor("claude-sonnet-5-5", "medium", phoneModels + "claude-sonnet-5-5"))
        assertNull(AgyEffort.variantFor("gemini-3-6-pro-low", "medium", phoneModels))
        assertNull(AgyEffort.variantFor("gemini-3-6-flash", "high", phoneModels))
        assertEquals("claude-sonnet-5-5-high", AgyEffort.variantFor("claude-sonnet-5-5-low", "high", emptyList()))
        assertNull(AgyEffort.variantFor("claude-sonnet-5-5", "high", emptyList()))
        assertNull(AgyEffort.variantFor("", "high", phoneModels))
    }

    @Test fun modelGoneFromTheListStaysInItsFamily() {
        assertEquals("claude-sonnet-5-5-high", AgyEffort.familyVariant("claude-sonnet-5-5", "high", phoneModels))
        assertEquals("claude-sonnet-5-5-medium", AgyEffort.familyVariant("claude-sonnet-5-5", "", phoneModels))
        assertEquals("gemini-3-6-pro-low", AgyEffort.familyVariant("gemini-3-6-pro-medium", "xhigh", phoneModels))
        assertNull(AgyEffort.familyVariant("claude-opus-5", "high", phoneModels))
        assertFalse(AgyEffort.familyVariant("gemini-3-6", "low", phoneModels) == "gemini-3-6-pro-low")
    }

    /** Guest's real `agy models` list (phone log, 2026-10-14 19:26Z). */
    private val guestModels = listOf(
        "gemini-3.8-flash-high", "gemini-3.8-flash-medium", "gemini-3.8-flash-low",
        "claude-opus-5-5-low", "claude-opus-5-5-medium", "claude-opus-5-5-high",
        "claude-sonnet-5-5-low", "claude-sonnet-5-5-medium", "claude-sonnet-5-5-high", "gpt-oss-120b-medium",
    )

    @Test fun accountCheckUsesTheCheapestListedModel() {
        assertEquals("gemini-3.8-flash-low", AgyEffort.cheapestModel(guestModels))
        assertEquals("claude-sonnet-5-5-low", AgyEffort.cheapestModel(listOf("claude-sonnet-5-5-high", "claude-sonnet-5-5-low")))
        assertNull(AgyEffort.cheapestModel(emptyList()))
        val command = antigravityCommand("gemini-3.8-flash-low", "", null)
        assertEquals("gemini-3.8-flash-low", modelArg(command))
        assertNull(effortArg(command))
    }

    @Test fun guestListParsesWithEveryIdAndItsLadder() {
        val raw = "Fetching available models...\n" + guestModels.joinToString("\n") { "$it\tLabel" }
        assertEquals(guestModels, AntigravityModelParser.parse(raw))
        assertEquals("claude-sonnet-5-5-medium", AgyEffort.variantFor("claude-sonnet-5-5-low", "medium", guestModels))
        assertEquals("gemini-3.8-flash-high", AgyEffort.variantFor("gemini-3.8-flash-low", "high", guestModels))
        assertNull(AgyEffort.variantFor("gpt-oss-120b-medium", "high", guestModels))
    }

    @Test fun effectiveEffortComesFromTheChosenVariant() {
        assertEquals("low", AgyEffort.effective("claude-sonnet-5-5-low", "high"))
        assertNull(AgyEffort.effective("gemini-3-6-flash", "high"))
        assertEquals("medium", AgyEffort.effective("", "medium"))
    }
}
