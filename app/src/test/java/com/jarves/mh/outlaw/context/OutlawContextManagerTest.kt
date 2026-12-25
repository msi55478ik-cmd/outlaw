package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OutlawContextManagerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val budget = ContextBudget(windowTokens = 10_000, reserveTokens = 2_000)

    private fun ctx(runId: String = "run-1"): ToolContext = ContextTestSupport.ctx(tmp.root, runId)

    /** A request, then [rounds] assistant turns each with [callsPerRound] read calls and outputs of [outputChars]. */
    private fun transcript(rounds: Int, outputChars: Int, callsPerRound: Int = 1, from: Int = 1): List<ModelMessage> {
        val out = ArrayList<ModelMessage>()
        if (from == 1) out += ModelMessage.User("Fix the crash in the login screen")
        for (i in from until from + rounds) {
            val calls = (1..callsPerRound).map { k -> ToolCall("c$i-$k", "read_file", "{\"path\":\"src/F$i-$k.kt\"}") }
            out += ModelMessage.Assistant(
                "step $i",
                calls,
                opaque = listOf(OpaqueBlock(ToolDialect.ANTHROPIC_MESSAGES, "thinking", "sig-$i-" + "s".repeat(40))),
            )
            calls.forEach { c -> out += ModelMessage.ToolReply(c.id, c.name, "line of $i\n" + "x".repeat(outputChars), isError = false) }
        }
        return out
    }

    private fun summaryProvider(vararg texts: String) = FakeProvider(texts.map { FakeProvider.turn().text(it, chunk = 50).finish(FinishReason.END_TURN) })

    private val memory = object : ProjectMemory {
        override suspend fun read(context: ToolContext) = "Use ./gradlew, never gradle."
        override suspend fun append(context: ToolContext, line: String) = Unit
    }

    /** Every tool reply answers a call of an assistant turn that is still in the list (the provider would 400 otherwise). */
    private fun assertNoOrphans(messages: List<ModelMessage>) {
        val calls = messages.filterIsInstance<ModelMessage.Assistant>().flatMap { a -> a.toolCalls.map { it.id } }.toSet()
        messages.filterIsInstance<ModelMessage.ToolReply>().forEach { assertTrue("orphan ${it.callId}", it.callId in calls) }
        assertFalse(messages.first() is ModelMessage.ToolReply)
    }

    @Test
    fun underTheTriggerTheTranscriptGoesOutUntouched() = runBlocking {
        val m = OutlawContextManager(memory = memory)
        val t = transcript(3, 360)
        val p = m.prepare(ctx(), t, budget)
        assertEquals(t, p.messages)
        assertFalse(p.compacted)
        assertTrue(p.system.startsWith("# Project memory (OUTLAW.md)\nUse ./gradlew"))
        assertTrue(p.estimatedTokens in 1..(budget.usableTokens * 0.85).toInt())
    }

    @Test
    fun budgetMath() {
        assertEquals(8_000, budget.usableTokens)
        val small = contextBudgetFor(windowTokens = 32_000, maxOutputTokens = 2_000)
        assertEquals(3_200, small.reserveTokens)
        val big = contextBudgetFor(windowTokens = 1_000_000, maxOutputTokens = 8_192)
        assertEquals(16_000, big.reserveTokens)
        assertEquals(984_000, big.usableTokens)
        assertEquals(64_000, contextBudgetFor(128_000, 64_000).reserveTokens)
    }

    @Test
    fun oldToolOutputsAreElidedFirstWithoutAModelCall() = runBlocking {
        val spilled = ArrayList<String>()
        val m = OutlawContextManager(spill = { _, callId, _ -> spilled += callId; "/spill/$callId.txt" })
        val t = transcript(10, 3_600)
        val p = m.prepare(ctx(), t, budget)
        val r = m.report("run-1")!!
        assertFalse(p.compacted)
        assertFalse(r.summarized)
        assertTrue(r.elidedToolReplies in 1..7)
        assertTrue(p.estimatedTokens <= (budget.usableTokens * 0.85).toInt())
        val replies = p.messages.filterIsInstance<ModelMessage.ToolReply>()
        val original = t.filterIsInstance<ModelMessage.ToolReply>()
        // The last three outputs are kept whole; the oldest is elided with a pointer to the saved full text.
        assertEquals(original.takeLast(3), replies.takeLast(3))
        assertTrue(replies.first().content.contains("older tool output elided"))
        assertTrue(replies.first().content.contains("/spill/c1-1.txt"))
        assertTrue(replies.first().content.startsWith("line of 1"))
        assertEquals("c1-1", spilled.first())
        // Assistant turns (and their opaque blocks) are untouched; the stored transcript is not rewritten.
        assertEquals(t.filterIsInstance<ModelMessage.Assistant>(), p.messages.filterIsInstance<ModelMessage.Assistant>())
        assertEquals(transcript(10, 3_600), t)
    }

    @Test
    fun overTheBudgetOldTurnsAreSummarisedOnceAndTheTailKeptVerbatim() = runBlocking {
        val summarizer = summaryProvider("## Goal\nFix the login crash\n## Current state\nRead 28 files, cause not found yet.")
        val m = OutlawContextManager(memory = memory, summarizer = ProviderSummarizer(summarizer))
        val t = transcript(30, 3_600)
        val p = m.prepare(ctx(), t, budget)
        assertTrue(p.compacted)
        assertEquals(1, summarizer.requests.size)
        val first = p.messages.first() as ModelMessage.User
        assertTrue(first.text.startsWith(OutlawContextManager.SUMMARY_HEADER))
        assertTrue(first.text.contains("Fix the login crash"))
        // The tail is the newest messages exactly as stored, opaque thinking blocks byte for byte.
        val tail = p.messages.drop(1)
        assertEquals(t.takeLast(tail.size), tail)
        assertTrue(tail.first() is ModelMessage.Assistant)
        assertEquals("sig-30-" + "s".repeat(40), (tail[tail.size - 2] as ModelMessage.Assistant).opaque.single().payload)
        assertNoOrphans(p.messages)
        assertTrue(p.estimatedTokens <= budget.usableTokens)
        // The summary prompt carries the history with tool outputs clipped (1,250 chars), not the 3,600-char originals.
        val prompt = (summarizer.requests.single().messages.single() as ModelMessage.User).text
        assertTrue(prompt.contains("RESULT of read_file"))
        assertTrue(prompt.contains("## Open TODOs"))
        assertFalse(prompt.contains("x".repeat(1_300)))
        assertTrue(summarizer.requests.single().tools.isEmpty())

        // Next step: the summary is reused (no second call) and the prefix sent last step is unchanged → cache holds.
        val t2 = t + transcript(1, 100, from = 31)
        val p2 = m.prepare(ctx(), t2, budget)
        assertFalse(p2.compacted)
        assertEquals(1, summarizer.requests.size)
        assertEquals(p.messages, p2.messages.take(p.messages.size))
        assertEquals(p.system, p2.system)
        assertTrue(m.report("run-1")!!.prefixStable)
        assertEquals(t.size - tail.size, m.compactionOf("run-1")!!.foldedMessages)
    }

    @Test
    fun theCutNeverSeparatesAnAssistantTurnFromItsReplies() = runBlocking {
        val m = OutlawContextManager(summarizer = ProviderSummarizer(summaryProvider("## Goal\nx", "## Goal\ny")))
        val t = transcript(12, 4_000, callsPerRound = 3)
        val p = m.prepare(ctx(), t, budget)
        assertTrue(p.compacted)
        assertNoOrphans(p.messages)
        assertTrue(p.messages[1] is ModelMessage.Assistant)
    }

    @Test
    fun withoutAWorkingSummarizerTheDigestIsDeterministic() = runBlocking {
        val failing = FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.SERVER, "503"))))
        val m = OutlawContextManager(summarizer = ProviderSummarizer(failing))
        val t = transcript(30, 3_600)
        val p = m.prepare(ctx(), t, budget)
        val r = m.report("run-1")!!
        assertTrue(p.compacted)
        assertTrue(r.basicSummary)
        val first = (p.messages.first() as ModelMessage.User).text
        assertTrue(first.contains("made without a model call"))
        assertTrue(first.contains("Person: Fix the crash in the login screen"))
        assertTrue(first.contains("Called read_file"))
        // « Éco »: no summarizer call at all, same digest.
        val eco = OutlawContextManager(summarizer = ProviderSummarizer(FakeProvider(emptyList())), config = ContextConfig(llmSummary = false))
        val pe = eco.prepare(ctx("run-eco"), t, budget)
        assertEquals((pe.messages.first() as ModelMessage.User).text, first)
    }

    @Test
    fun contextTooLongCompactsOnAShrunkBudgetAndTheRetrySucceeds() = runBlocking {
        val estimator = TokenEstimate()
        val m = OutlawContextManager(
            summarizer = ProviderSummarizer(summaryProvider("## Goal\nFix the login crash")),
            estimator = estimator,
            estimateKey = "GEMINI_FUNCTIONS",
        )
        val provider = FakeProvider(
            listOf(
                FakeProvider.turn().fail(ProviderError(ProviderErrorKind.CONTEXT_TOO_LONG, "input too long")),
                FakeProvider.turn().text("Found it.").finish(FinishReason.END_TURN),
            ),
        )
        val t = transcript(6, 3_600)
        var prepared = m.prepare(ctx(), t, budget)
        assertFalse(prepared.compacted)
        var attempt = 0
        var finished: FinishReason? = null
        while (finished == null && attempt < 3) {
            var failure: ProviderError? = null
            provider.stream(ModelRequest("fake-model", prepared.system, prepared.messages, emptyList())).collect { e ->
                when (e) {
                    is ModelEvent.Finished -> finished = e.reason
                    is ModelEvent.Failed -> failure = e.error
                    else -> Unit
                }
            }
            if (failure?.kind == ProviderErrorKind.CONTEXT_TOO_LONG) {
                attempt++
                prepared = m.prepareAfterOverflow(ctx(), t, budget, attempt, rejected = prepared)
            }
        }
        assertEquals(FinishReason.END_TURN, finished)
        assertEquals(1, attempt)
        assertTrue(prepared.compacted)
        assertTrue(provider.requests[1].messages.size < provider.requests[0].messages.size)
        assertTrue(prepared.estimatedTokens <= (budget.usableTokens * 0.7).toInt() + 1)
        assertNoOrphans(prepared.messages)
        // The estimator learned it under-counted this dialect.
        assertTrue(estimator.factor("GEMINI_FUNCTIONS") > 1.0)
    }

    @Test
    fun theProjectContextIsFrozenPerRunSoThePrefixIsByteStable() = runBlocking {
        File(tmp.root, "OUTLAW.md").writeText("# Rules\nAnswer in French.\n")
        File(tmp.root, "src").mkdirs()
        File(tmp.root, "src/Main.kt").writeText("class Main\nfun main() {}\n")
        val m = OutlawContextManager(memory = OutlawMemoryFile(), map = ProjectMapBuilder(), vaccins = Vaccins())
        val t1 = transcript(1, 50)
        val a = m.prepare(ctx(), t1, budget)
        File(tmp.root, "OUTLAW.md").writeText("# Rules\nAnswer in English.\n")
        File(tmp.root, "src/Other.kt").writeText("object Other\n")
        val b = m.prepare(ctx(), t1 + transcript(2, 50, from = 2), budget)
        assertEquals(a.system, b.system)
        assertTrue(a.system.indexOf("# Project memory") < a.system.indexOf("# Project map"))
        assertTrue(a.system.contains("src/Main.kt: Main, main"))
        assertTrue(m.report("run-1")!!.prefixStable)
        // A new run reads the files again.
        val c = m.prepare(ctx("run-2"), t1, budget)
        assertNotEquals(a.system, c.system)
        assertTrue(c.system.contains("Answer in English."))
    }

    @Test
    fun calibrationFromUsageChangesTheEstimate() = runBlocking {
        val estimator = TokenEstimate()
        val m = OutlawContextManager(estimator = estimator, estimateKey = "ANTHROPIC_MESSAGES")
        val t = transcript(3, 3_600)
        val before = m.prepare(ctx(), t, budget).estimatedTokens
        m.onUsage("run-1", ModelEvent.Usage(inputTokens = (before * 1.4).toLong(), outputTokens = 10))
        val after = m.prepare(ctx(), t, budget).estimatedTokens
        assertTrue("$before → $after", after > before * 1.3)
    }

    /** RV-H5 MUST 1: a long request followed by enough rounds to fold it, then more rounds to compact a second time. */
    private val longRequest = "Refactor the login flow as follows. " + (1..60).joinToString(" ") { "Constraint $it: keep behaviour B$it intact." }

    private fun longRun(rounds: Int, from: Int = 1): List<ModelMessage> =
        (if (from == 1) listOf(ModelMessage.User(longRequest)) else emptyList()) + transcript(rounds, 3_600, from = from).drop(if (from == 1) 1 else 0)

    private fun assertRequestKept(p: PreparedContext) {
        val text = p.messages.filterIsInstance<ModelMessage.User>().joinToString("\n") { it.text }
        val flat = text.replace("\n> ", "\n")
        assertTrue("the full request must reach the model", flat.contains(longRequest))
    }

    @Test
    fun theRequestSurvivesTwoCompactionsWhenTheSummarizerFails() = runBlocking {
        assertTrue(longRequest.length > 2_000)
        val failing = FakeProvider(List(4) { FakeProvider.turn().fail(ProviderError(ProviderErrorKind.SERVER, "503")) })
        val m = OutlawContextManager(summarizer = ProviderSummarizer(failing))
        val t1 = longRun(30)
        val p1 = m.prepare(ctx(), t1, budget)
        assertTrue(p1.compacted)
        assertTrue(m.report("run-1")!!.basicSummary)
        val foldedFirst = m.compactionOf("run-1")!!.foldedMessages
        assertFalse("the request itself was folded", p1.messages.drop(1).any { it is ModelMessage.User })
        assertRequestKept(p1)
        val t2 = t1 + transcript(30, 3_600, from = 31)
        val p2 = m.prepare(ctx(), t2, budget)
        assertTrue(p2.compacted)
        assertTrue(m.compactionOf("run-1")!!.foldedMessages > foldedFirst)
        assertRequestKept(p2)
        assertNoOrphans(p2.messages)
    }

    @Test
    fun theRequestSurvivesTwoCompactionsInEco() = runBlocking {
        val m = OutlawContextManager(summarizer = ProviderSummarizer(FakeProvider(emptyList())), config = ContextConfig(llmSummary = false))
        val t1 = longRun(30)
        assertRequestKept(m.prepare(ctx(), t1, budget))
        val p2 = m.prepare(ctx(), t1 + transcript(30, 3_600, from = 31), budget)
        assertTrue(p2.compacted)
        assertRequestKept(p2)
    }

    @Test
    fun theRequestSurvivesTheModelSummaryAndIsNeverDroppedFromItsPrompt() = runBlocking {
        val summarizer = summaryProvider("## Goal\nRefactor login\n## Current state\nhalf done", "## Goal\nRefactor login\n## Current state\nalmost")
        val m = OutlawContextManager(summarizer = ProviderSummarizer(summarizer))
        val t1 = longRun(30)
        val p1 = m.prepare(ctx(), t1, budget)
        assertTrue(p1.compacted)
        assertFalse(m.report("run-1")!!.basicSummary)
        assertRequestKept(p1)
        // The history passed the summary input cap: old agent/tool lines were dropped, the person's line was not.
        val prompt = (summarizer.requests.first().messages.single() as ModelMessage.User).text
        assertTrue(prompt.contains("older agent/tool entries dropped"))
        assertTrue(prompt.contains("PERSON: " + longRequest))
        val p2 = m.prepare(ctx(), t1 + transcript(30, 3_600, from = 31), budget)
        assertTrue(p2.compacted)
        assertEquals(2, summarizer.requests.size)
        assertRequestKept(p2)
        assertTrue(p2.estimatedTokens <= budget.usableTokens)
        // A steering message folded later is pinned too, after the request.
        val steer = "Also: do not touch the signup screen."
        val t3 = t1 + transcript(30, 3_600, from = 31) + ModelMessage.User(steer) + transcript(30, 3_600, from = 61)
        val p3 = OutlawContextManager(config = ContextConfig(llmSummary = false)).prepare(ctx("run-3"), t3, budget)
        val first = (p3.messages.first() as ModelMessage.User).text
        val at = first.indexOf(OutlawContextManager.PINNED_HEADER)
        assertTrue(at > 0)
        val pinned = first.substring(at)
        assertTrue(pinned.contains(longRequest))
        assertTrue(pinned.indexOf(longRequest) < pinned.indexOf(steer))
    }
}
