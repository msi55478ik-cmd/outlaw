package com.jarves.mh.harness

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextCompactionTest {
    private fun chat(turns: Int, charsPerAnswer: Int = 100): List<CompactionTurn> = buildList {
        add(CompactionTurn(fromUser = false, text = "Salut", system = true))
        repeat(turns) { i ->
            add(CompactionTurn(fromUser = true, text = "demande $i"))
            add(CompactionTurn(fromUser = false, text = "x".repeat(charsPerAnswer)))
        }
    }

    @Test fun shortChatNeverSuggests() {
        val m = CompactionAdvisor.measure(chat(3, charsPerAnswer = 100_000))
        assertEquals(3, m.turns)
        assertFalse(CompactionAdvisor.shouldSuggest(m, contextTokens = 500_000, snoozedAtTurns = null))
    }

    @Test fun turnCountOrSizeDecideWithoutTokens() {
        assertFalse(CompactionAdvisor.shouldSuggest(CompactionAdvisor.measure(chat(15)), null, null))
        assertTrue(CompactionAdvisor.shouldSuggest(CompactionAdvisor.measure(chat(16)), null, null))
        assertTrue(CompactionAdvisor.shouldSuggest(CompactionAdvisor.measure(chat(5, charsPerAnswer = 10_000)), null, null))
    }

    @Test fun toolOutputCountsTowardSize() {
        val turns = chat(4) + CompactionTurn(fromUser = false, text = "ok", extraChars = 50_000)
        assertTrue(CompactionAdvisor.shouldSuggest(CompactionAdvisor.measure(turns), null, null))
    }

    @Test fun agyTokenCountWinsWhenKnown() {
        val long = CompactionAdvisor.measure(chat(30))
        assertFalse(CompactionAdvisor.shouldSuggest(long, contextTokens = 40_000, snoozedAtTurns = null))
        val short = CompactionAdvisor.measure(chat(5))
        assertTrue(CompactionAdvisor.shouldSuggest(short, contextTokens = 130_000, snoozedAtTurns = null))
    }

    @Test fun measureRestartsAfterTheLastSummary() {
        val turns = chat(20) + CompactionTurn(false, "## Objectif", summary = true) + chat(2).drop(1)
        assertEquals(2, CompactionAdvisor.measure(turns).turns)
        assertFalse(CompactionAdvisor.shouldSuggest(CompactionAdvisor.measure(turns), null, null))
    }

    @Test fun snoozeWaitsEightTurns() {
        val m = CompactionAdvisor.measure(chat(20))
        assertFalse(CompactionAdvisor.shouldSuggest(m, null, snoozedAtTurns = 16))
        assertTrue(CompactionAdvisor.shouldSuggest(m, null, snoozedAtTurns = 12))
    }

    @Test fun preambleCarriesSummaryAndLaterTurnsOnly() {
        val turns = listOf(
            CompactionTurn(true, "ancienne demande secrète"),
            CompactionTurn(false, "ancienne réponse"),
            CompactionTurn(false, "## Objectif\nUne page contact.", summary = true),
            CompactionTurn(true, "ajoute un  footer"),
            CompactionTurn(false, "c'est fait"),
            CompactionTurn(false, "diff", system = true),
        )
        val p = ContextCompaction.preamble(turns)!!
        assertTrue(p.startsWith("<conversation_summary>"))
        assertTrue(p.contains("## Objectif\nUne page contact."))
        assertTrue(p.contains("User: ajoute un footer"))
        assertTrue(p.contains("Assistant: c'est fait"))
        assertFalse(p.contains("secrète"))
        assertFalse(p.contains("diff"))
    }

    @Test fun preambleRightAfterSummaryHasNoSinceBlock() {
        val p = ContextCompaction.preamble(listOf(CompactionTurn(true, "a"), CompactionTurn(false, "S", summary = true)))!!
        assertTrue(p.endsWith("</conversation_summary>"))
        assertFalse(p.contains("<since_summary>"))
    }

    @Test fun noSummaryNoPreamble() {
        assertNull(ContextCompaction.preamble(chat(3)))
    }

    @Test fun preambleDropsOldestTurnsBeyondBudget() {
        val turns = listOf(CompactionTurn(false, "S", summary = true)) + (1..40).map { CompactionTurn(it % 2 == 1, "tour $it " + "y".repeat(300)) }
        val p = ContextCompaction.preamble(turns, maxTotal = 2_000)!!
        assertTrue(p.contains("older turns omitted"))
        assertTrue(p.contains("tour 40"))
        assertFalse(p.contains("tour 1 "))
    }

    @Test fun undoOnlyUntilTheNextPersonTurn() {
        val base = listOf(CompactionTurn(true, "a"), CompactionTurn(false, "S", summary = true))
        assertTrue(ContextCompaction.canUndo(base))
        assertTrue(ContextCompaction.canUndo(base + CompactionTurn(true, "auto-fix", system = true)))
        assertFalse(ContextCompaction.canUndo(base + CompactionTurn(true, "suite")))
        assertFalse(ContextCompaction.canUndo(listOf(CompactionTurn(true, "a"))))
    }

    @Test fun promptFollowsLocale() {
        val fr = ContextCompaction.prompt(french = true)
        assertTrue(fr.contains("## Objectif") && fr.contains("## À faire") && fr.contains("Ne modifie aucun fichier"))
        val en = ContextCompaction.prompt(french = false, transcript = "<earlier_conversation>x</earlier_conversation>")
        assertTrue(en.startsWith("<earlier_conversation>"))
        assertTrue(en.contains("## Goal") && en.contains("## Open TODOs"))
    }

    @Test fun cleanSummaryDropsPrefaceAndCaps() {
        assertEquals("## Objectif\nX", ContextCompaction.cleanSummary("Voici le résumé :\n\n## Objectif\nX\n"))
        assertNull(ContextCompaction.cleanSummary("   "))
        assertEquals(ContextCompaction.MAX_SUMMARY_CHARS, ContextCompaction.cleanSummary("a".repeat(20_000))!!.length)
    }

    @Test fun summaryJsonRoundTrip() {
        val s = ContextSummary("conv-1", 12, 42L)
        assertEquals(s, ContextSummary.fromJson(JSONObject(s.toJson().toString())))
        val none = ContextSummary(null, 3, 1L)
        assertNotNull(ContextSummary.fromJson(none.toJson()))
        assertNull(ContextSummary.fromJson(JSONObject(none.toJson().toString())).previousConversationId)
    }
}
