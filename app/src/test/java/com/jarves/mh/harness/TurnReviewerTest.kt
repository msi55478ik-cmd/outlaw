package com.jarves.mh.harness

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnReviewerTest {
    @Test fun strictFormatParses() {
        val r = TurnReviewer.parse(
            """
            VERDICT: FIX
            FINDINGS:
            - [high] src/app.ts:42 — `user` peut être null ici, ajoute une garde.
            - [low] README.md:3 — coquille.
            """.trimIndent(),
        )
        assertEquals(ReviewVerdict.FIX, r.verdict)
        assertEquals(2, r.findings.size)
        assertEquals("src/app.ts", r.findings[0].file)
        assertEquals(42, r.findings[0].line)
        assertEquals("high", r.findings[0].severity)
        assertEquals("`user` peut être null ici, ajoute une garde.", r.findings[0].text)
        assertEquals("README.md:3", r.findings[1].location)
    }

    @Test fun okWithNoFindings() {
        val r = TurnReviewer.parse("VERDICT: OK\nFINDINGS: none")
        assertEquals(ReviewVerdict.OK, r.verdict)
        assertTrue(r.findings.isEmpty())
        assertFalse(r.unstructured)
    }

    @Test fun tolerantToMarkdownAndFrenchVerdict() {
        val r = TurnReviewer.parse(
            """
            Voici ma relecture.

            **Verdict :** À corriger

            **Findings**
            1. `lib/db.kt` L120: la transaction n'est jamais fermée
            2. (moyenne) le test ne couvre pas le cas vide
            * Medium: index.html:9 - balise non fermée
            """.trimIndent(),
        )
        assertEquals(ReviewVerdict.FIX, r.verdict)
        assertEquals(3, r.findings.size)
        assertEquals("lib/db.kt", r.findings[0].file)
        assertEquals(120, r.findings[0].line)
        assertEquals("la transaction n'est jamais fermée", r.findings[0].text)
        assertEquals(null, r.findings[1].file)
        assertEquals("index.html", r.findings[2].file)
        assertEquals("medium", r.findings[2].severity)
    }

    @Test fun findingsWithoutVerdictMeanFix() {
        val r = TurnReviewer.parse("FINDINGS:\n- src/a.py:1 — off by one")
        assertEquals(ReviewVerdict.FIX, r.verdict)
        assertEquals(TurnReviewer.parse("FINDINGS:\n").verdict, ReviewVerdict.OK)
    }

    @Test fun freeTextFallsBackToRaw() {
        val text = "Le code me semble correct dans l'ensemble.\n- j'aime bien le nommage\n- rien à signaler"
        val r = TurnReviewer.parse(text)
        assertTrue(r.unstructured)
        assertEquals(text, r.raw)
    }

    @Test fun lgtmIsOk() {
        assertEquals(ReviewVerdict.OK, TurnReviewer.parse("Verdict - LGTM").verdict)
    }

    @Test fun findingsAreCapped() {
        val r = TurnReviewer.parse("VERDICT: FIX\nFINDINGS:\n" + (1..50).joinToString("\n") { "- a.kt:$it — x" })
        assertEquals(TurnReviewer.MAX_FINDINGS, r.findings.size)
    }

    @Test fun unifiedDiffKeepsSmallDiffWhole() {
        val d = TurnReviewer.unifiedDiff(listOf(ReviewFileDiff("a.kt", listOf("@@ -1,1 +1,1 @@", "-x", "+y"))))
        assertEquals("--- a/a.kt\n+++ b/a.kt\n@@ -1,1 +1,1 @@\n-x\n+y", d.text)
        assertFalse(d.truncated)
    }

    @Test fun unifiedDiffCapsFilesAndTotal() {
        val big = ReviewFileDiff("gen.js", (1..1_000).map { "+line $it" })
        val d = TurnReviewer.unifiedDiff(listOf(big, ReviewFileDiff("b.png", emptyList(), binary = true)))
        assertTrue(d.truncated)
        assertTrue(d.text.contains("+line 400\n… 600 more diff lines"))
        assertFalse(d.text.contains("+line 401\n"))
        assertTrue(d.text.contains("Binary file changed"))

        val many = (1..20).map { i -> ReviewFileDiff("f$i.kt", (1..300).map { "+" + "z".repeat(20) }) }
        val cut = TurnReviewer.unifiedDiff(many, maxChars = 20_000)
        assertTrue(cut.text.length <= 20_000 + 400)
        assertTrue(cut.omittedFiles.isNotEmpty())
        assertTrue(cut.text.contains("not shown (too large): f"))
    }

    @Test fun unifiedDiffNeverEmptyForOneHugeFile() {
        val d = TurnReviewer.unifiedDiff(listOf(ReviewFileDiff("huge.kt", (1..300).map { "+" + "q".repeat(200) })), maxChars = 5_000)
        assertTrue(d.text.startsWith("--- a/huge.kt"))
        assertTrue(d.truncated)
    }

    @Test fun promptCarriesDiffRequestAndLanguage() {
        val diff = TurnReviewer.unifiedDiff(listOf(ReviewFileDiff("a.kt", listOf("+y"))))
        val fr = TurnReviewer.prompt(diff, "Ajoute un bouton", french = true)
        assertTrue(fr.contains("```diff\n--- a/a.kt\n+++ b/a.kt\n+y\n```"))
        assertTrue(fr.contains("\"Ajoute un bouton\""))
        assertTrue(fr.contains("VERDICT: OK"))
        assertTrue(fr.contains("in French"))
        assertTrue(TurnReviewer.prompt(diff, null, french = false).contains("in English"))
    }

    @Test fun fixPromptListsFindings() {
        val r = TurnReviewer.parse("VERDICT: FIX\nFINDINGS:\n- [high] src/app.ts:42 — garde null")
        assertEquals("Corrige ces points relevés par la relecture :\n- src/app.ts:42 — garde null", TurnReviewer.fixPrompt(r, french = true))
        val raw = TurnReviewer.parse("hmm, pas sûr")
        assertTrue(TurnReviewer.fixPrompt(raw, french = false).endsWith("hmm, pas sûr"))
    }

    @Test fun reviewJsonRoundTrip() {
        val r = TurnReviewer.parse("VERDICT: FIX\nFINDINGS:\n- [high] src/app.ts:42 — x", nowMillis = 5L, truncated = true)
        assertEquals(r, TurnReview.fromJson(JSONObject(r.toJson().toString())))
    }
}
