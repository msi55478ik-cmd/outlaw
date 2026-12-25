package com.jarves.mh.outlaw.selfimprove

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F4 (audit B #18, #19, #41): « Tester & appliquer » on a Studio card scores that card only; the card shows a real diff
 * against the live harness; the approval card's words carry no emoji. Red on 7e937c75: the card's button called
 * testNow(), which scored every waiting proposal (here « a » was kept as version 1 when « b » was tapped).
 */
class StudioOneCardTest {
    private val dir: File = Files.createTempDirectory("f4studio").toFile()
    @After fun clean() { dir.deleteRecursively() }

    private fun controller(scope: kotlinx.coroutines.CoroutineScope): Triple<SelfImproveController, ProposalQueue, HarnessStore> {
        val store = HarnessStore(File(dir, "h"), File(dir, "factory").apply { mkdirs() })
        val queue = ProposalQueue(File(dir, "q"))
        val bench = StubBenchPort(File(dir, "bench").apply { mkdirs() })
        return Triple(SelfImproveController(store, queue, SelfImprover(store, bench, HarnessValidation { true }), scope), queue, store)
    }

    @Test fun testingOneCardLeavesTheOtherProposalsWaiting() = runBlocking {
        val (c, queue, store) = controller(this)
        queue.add(Proposal("a", "Règle A", mapOf("rules/a.md" to "- a\n"))).getOrThrow()
        queue.add(Proposal("b", "Règle B", mapOf("rules/b.md" to "- b\n"))).getOrThrow()
        c.refresh().join()
        c.test("b").join()
        assertEquals(listOf("a"), c.state.value.pending.map { it.id })
        assertFalse("the other card was not applied", File(store.live, "rules/a.md").exists())
        assertTrue(c.state.value.lastResults.single().startsWith("Règle B"))
    }

    @Test fun theCardShowsOnlyTheChangedLinesAgainstTheLiveHarness() = runBlocking {
        val (c, queue, store) = controller(this)
        queue.add(Proposal("a", "Règle", mapOf("rules/k.md" to (1..20).joinToString("\n") { "kotlin $it" }))).getOrThrow()
        c.refresh().join()
        c.test("a").join()
        assertTrue(File(store.live, "rules/k.md").isFile)
        val next = (1..20).joinToString("\n") { if (it == 10) "kotlin dix" else "kotlin $it" }
        queue.add(Proposal("b", "Retouche", mapOf("rules/k.md" to next, "rules/old.md" to null))).getOrThrow()
        c.refresh().join()
        val diffs = c.state.value.diffs.getValue("b")
        val k = diffs.first { it.path == "rules/k.md" }
        assertTrue(k.lines.toString(), k.lines.contains("-kotlin 10") && k.lines.contains("+kotlin dix"))
        assertFalse("unchanged lines far from the change are not shown", k.lines.contains(" kotlin 2"))
        assertTrue("far lines are folded", k.lines.first() == SelfImproveController.GAP && k.lines.last() == SelfImproveController.GAP)
        assertTrue(k.lines.size <= 8)
        assertTrue(diffs.first { it.path == "rules/old.md" }.removed)
    }

    @Test fun theApprovalHeadlineHasNoEmojiAndUsesTheAppsWords() {
        val prev = SelfImproveTexts.current
        try {
            SelfImproveTexts.current = SelfImproveTexts.Texts(bench = { a, b, _, _ -> "bench $a→$b" }, touchesTests = "touches tests", validate = { "OK $it" })
            val s = BenchScore("h", BenchSplit.HELD_OUT, 4, 10, 0, 0, emptyMap())
            val t = BenchScore("h", BenchSplit.HELD_OUT, 6, 10, 0, 0, emptyMap())
            val card = ProposalCard(Proposal("x", "Règle", mapOf("rules/x.md" to "x")), "+x", s, t, s, t, flagged = true)
            val h = card.headline()
            assertTrue(h, h.contains("touches tests") && h.contains("bench"))
            assertFalse(h, h.any { Character.getType(it) == Character.OTHER_SYMBOL.toInt() })
        } finally {
            SelfImproveTexts.current = prev
        }
    }

    /** Critic F4 S4: a tap never ends silently: switched off, or the proposal already gone, each leaves a line. */
    @Test fun aTapThatCannotRunSaysWhy() = runBlocking {
        val (c, queue, store) = controller(this)
        queue.add(Proposal("a", "Règle A", mapOf("rules/a.md" to "- a\n"))).getOrThrow()
        store.off = true
        c.refresh().join()
        c.test("a").join()
        assertEquals(listOf("Règle A : auto-amélioration coupée"), c.state.value.lastResults)
        assertEquals("switched off, the proposal keeps waiting", listOf("a"), c.state.value.pending.map { it.id })
        store.off = false
        c.test("gone").join()
        assertEquals(listOf("cette proposition n’attend plus"), c.state.value.lastResults)
    }
}
