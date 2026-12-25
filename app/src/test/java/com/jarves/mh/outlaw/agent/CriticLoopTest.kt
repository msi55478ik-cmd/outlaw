package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.context.CheckpointRef
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.RecordingCheckpointer
import com.jarves.mh.outlaw.testing.ScriptedVerifiedGate
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import java.util.Collections
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Critic + fact-checked findings + the critic-aware « Vérifié » gate + stop suiveur. Fake providers only. */
class CriticLoopTest {
    private class Fixture(scripts: Map<SubAgentKind, List<List<com.jarves.mh.outlaw.core.ModelEvent>>>, criticProvider: ProviderConfig? = null) {
        val port = H4Port()
        val children = H4.Children(port, scripts = scripts)
        val hub = SubAgentHub()
        val runner = OutlawSubAgentRunner(children, toolsOf = { hub[it.runId]!!.tools })
        val critic = CriticLoop(runner, criticProvider)
        val events: MutableList<EngineEvent> = Collections.synchronizedList(mutableListOf())
        val input = H4.input(prompt = "Ajoute la validation")
        init { hub.register(input, H4.registry(FakeTool("read_file", ToolAccess.READ)), { events += it }) }
    }

    private val diff = DiffSource { _, _ -> "--- a/A.kt\n+++ b/A.kt\n+fun f(x: String?) = x!!.length" }

    @Test fun findVerifyDedupeDropsRefutedFindingsAndMergesDuplicates() = runBlocking {
        val f = Fixture(mapOf(
            SubAgentKind.CRITIC to listOf(H4.say(
                "FINDING|high|A.kt:1|x!! crashes when x is null\nFINDING|high|A.kt:2|x!! crashes when x is null here\n" +
                    "FINDING|medium|B.kt:9|unused import\nSCORE|4",
            )),
            SubAgentKind.FACT_CHECKER to listOf(H4.say("CLAIM|CONFIRMED|a|A.kt:1 `x!!`\nCLAIM|PLAUSIBLE|b|same\nCLAIM|REFUTED|c|B.kt has no import")),
        ), criticProvider = ProviderConfig(ProviderId.ANTHROPIC, "claude", "k2"))
        val r = f.critic.review(f.input, diff.diff(f.input.context, emptyList()), f.hub[f.input.runId]!!.emit)
        assertTrue(r.usable)
        assertEquals(4, r.score)
        assertEquals(1, r.refuted)
        assertEquals("duplicates merged, refuted dropped", 1, r.findings.size)
        assertEquals("A.kt:1", r.findings.single().where)
        assertTrue(r.findings.single().blocking)
        assertEquals("the critic ran on the second provider, the fact-checker on the parent's", listOf(ProviderId.ANTHROPIC, ProviderId.GEMINI), f.children.configs.map { it.id })
        assertTrue(f.events.all { it is EngineEvent.SubAgent })
    }

    @Test fun anUnusableCriticApprovesNothing() = runBlocking {
        val f = Fixture(mapOf(SubAgentKind.CRITIC to listOf(H4.say("Ça a l'air bien !"))))
        val r = f.critic.review(f.input, "diff", {})
        assertFalse(r.usable)
        val f2 = Fixture(mapOf(SubAgentKind.CRITIC to listOf(H4.say("SCORE|10"))))
        val g2 = CriticVerifiedGate(ScriptedVerifiedGate(VerifyVerdict.NoCheck), f2.critic, f2.hub, RunEvidence(), diff)
        assertEquals("no check = never VERIFIED, whatever the critic says", VerifyVerdict.NoCheck, g2.verify(f2.input.context))
    }

    @Test fun blockingFindingsSendTheAgentBackAndAGoodScorePasses() = runBlocking {
        val f = Fixture(mapOf(
            SubAgentKind.CRITIC to listOf(H4.say("FINDING|high|A.kt:1|crash on null\nSCORE|5"), H4.say("SCORE|9")),
            SubAgentKind.FACT_CHECKER to listOf(H4.say("CLAIM|CONFIRMED|a|`x!!`")),
        ))
        val passed = VerifyVerdict.Passed("make test", "exit 0")
        val g = CriticVerifiedGate(ScriptedVerifiedGate(passed), f.critic, f.hub, RunEvidence(), diff)
        val first = g.verify(f.input.context)
        assertTrue(first is VerifyVerdict.Failed)
        assertEquals("critique", (first as VerifyVerdict.Failed).command)
        assertTrue(first.output.contains("crash on null"))
        assertEquals(passed, g.verify(f.input.context))
        assertTrue(f.events.filterIsInstance<EngineEvent.Note>().any { it.title == "Critique" && it.detail.startsWith("Note 9/10") })
    }

    @Test fun aFailingCheckIsReturnedAsIsWithoutSpendingACritic() = runBlocking {
        val f = Fixture(emptyMap())
        val failed = VerifyVerdict.Failed("make test", "exit 1")
        assertEquals(failed, CriticVerifiedGate(ScriptedVerifiedGate(failed), f.critic, f.hub, RunEvidence(), diff).verify(f.input.context))
        assertTrue(f.children.tools.isEmpty())
    }

    @Test fun parsingAndDedupe() {
        assertEquals(7, CriticParsing.score("blah\n- SCORE|7"))
        assertNull(CriticParsing.score("no score"))
        assertEquals(10, CriticParsing.score("SCORE|12"))
        val d = CriticParsing.dedupe(listOf(
            CriticFinding("low", "a.kt:10", "missing null check on user input"),
            CriticFinding("high", "a.kt:12", "missing null check on the user input"),
            CriticFinding("high", "b.kt:12", "missing null check on the user input"),
        ))
        assertEquals(listOf("a.kt:12" to "high", "b.kt:12" to "high"), d.map { it.where to it.severity })
    }

    @Test fun trailingStopKeepsTheBestPointAndStopsAfterTwoDrops() = runBlocking {
        val cps = RecordingCheckpointer()
        val controls = RunControls()
        val control = controls.open("run-1")
        val notes = mutableListOf<String>()
        val t = TrailingStop(cps, controls, notify = { _, title, d -> notes += "$title: $d" })
        val ctx: ToolContext = H4.ctx()
        assertFalse(t.record(ctx, 6))
        assertFalse(t.record(ctx, 8))
        assertFalse(t.record(ctx, 5))
        assertFalse(t.record(ctx, 8))
        assertFalse(t.record(ctx, 7))
        assertTrue(t.record(ctx, 0))
        assertTrue(control.stopRequested)
        assertEquals(8, t.best("run-1")!!.score)
        assertEquals(CheckpointRef("cp2", "Meilleur point (note 8/10)", 2), t.best("run-1")!!.checkpoint)
        assertTrue(notes.single().startsWith(TrailingStop.TITLE))
        assertEquals(emptyList<String>(), t.restoreBest(ctx))
    }
}
