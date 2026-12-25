package com.jarves.mh.outlaw.selfimprove

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agent.H4
import com.jarves.mh.outlaw.agent.H4Kit
import com.jarves.mh.outlaw.agent.H4Port
import com.jarves.mh.outlaw.agent.LoopOptions
import com.jarves.mh.outlaw.agent.OutlawAgentLoop
import com.jarves.mh.outlaw.agent.RecordingExec
import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.tool.ToolGate
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Answers "SIGNED" only when the system prompt it is given carries [key] (a candidate rule). */
private class KeyedProvider(private val key: String) : ModelProvider {
    override val config = ProviderConfig(ProviderId.GEMINI, "fake-model", "fake-key")
    override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
        (if (request.system.contains(key)) H4.say("SIGNED") else H4.say("plain")).forEach { emit(it) }
    }
}

/**
 * A bench built the way BenchPort.score MUST build it (RV-H4 MUST 4): for each task, the agent's tools and context come
 * from [HarnessLoader.forBench] over the harnessDir it is asked to score. Pass = the task's "checker" (the answer is SIGNED).
 */
private class LoaderBench(private val root: File, private val key: String) : BenchPort {
    override suspend fun manifest() = BenchManifest("loader-bench", "h1", listOf("t1"), listOf("h1", "h2", "h3"))

    override suspend fun score(harnessDir: File, split: BenchSplit, maxTasks: Int): BenchScore {
        val ids = if (split == BenchSplit.HELD_OUT) listOf("h1", "h2", "h3") else listOf("t1")
        val per = ids.associateWith { id ->
            val project = File(root, "task-$id").apply { mkdirs() }
            val agent = HarnessLoader.forBench(H4.registry(FakeTool("read_file", ToolAccess.READ)), PassthroughContext(), harnessDir, RecordingExec())
            val loop = OutlawAgentLoop(
                KeyedProvider(key), agent.tools, ToolGate(H4Port(), 2_000), { ProjectApprovalMode.DEMANDER }, agent.context,
                retry = RetryPolicy(maxAttempts = 2, jitterRatio = 0.0), options = LoopOptions(sleep = {}),
            )
            val text = StringBuilder()
            loop.run(H4.input(H4.ctx(project, "bench-$id"))) { ev -> if (ev is EngineEvent.Text) text.append(ev.text) }
            text.contains("SIGNED")
        }
        return BenchScore("h1", split, per.count { it.value }, ids.size, 0, 0, per)
    }

    override fun isFrozen(path: File) = false
}

class H4cSelfImproveTest {
    private val dir: File = Files.createTempDirectory("h4cself").toFile()
    private val factory = File(dir, "factory").apply { File(this, "rules").mkdirs(); File(this, "rules/base.md").writeText("- lis avant d'écrire\n") }
    private val store = HarnessStore(File(dir, "harness"), factory)

    @After fun clean() { HarnessStore.deleteTree(dir) }

    @Test fun aCandidateRuleMovesTheHeldOutScoreWhenTheBenchLoadsItLikeProduction() = runBlocking {
        val key = "ALWAYS-SIGN-YOUR-ANSWER"
        val bench = LoaderBench(File(dir, "bench"), key)
        val live = bench.score(store.live, BenchSplit.HELD_OUT)
        assertEquals(0, live.passed)
        val sandbox = File(dir, "candidate").also { HarnessStore.copyTree(store.live, it) }
        File(sandbox, "rules/sign.md").writeText("- $key\n")
        assertEquals(3, bench.score(sandbox, BenchSplit.HELD_OUT).passed)
        // A vaccin and a skill are loaded the same way (every vaccins/*.md, the skills index).
        File(sandbox, "rules/sign.md").delete()
        File(sandbox, "vaccins").mkdirs()
        File(sandbox, "vaccins/sign.md").writeText("- $key\n")
        assertEquals(3, bench.score(sandbox, BenchSplit.HELD_OUT).passed)
        // End to end: the proposal is kept only because the score really rose.
        val kept = SelfImprover(store, bench, HarnessValidation { true }).evaluate(Proposal("p1", "Signer", mapOf("rules/sign.md" to "- $key\n")))
        assertTrue(kept.toString(), kept is SelfImprover.Outcome.Kept)
        val noop = SelfImprover(store, bench, HarnessValidation { true }).evaluate(Proposal("p2", "Rien", mapOf("rules/other.md" to "- autre chose\n")))
        assertTrue(noop.toString(), noop is SelfImprover.Outcome.NotBetter)
    }

    @Test fun productionRendersTheHarnessThroughTheSameLoader() = runBlocking {
        File(store.live, "rules/x.md").writeText("- règle x\n")
        val kit = H4Kit(RecordingExec(), ToolGate(H4Port(), 2_000), { ProjectApprovalMode.DEMANDER }, H4.Children(H4Port()), harness = store)
        val tools = kit.tools(H4.registry(FakeTool("read_file", ToolAccess.READ)))
        val inner = PassthroughContext(system = "# Projet")
        val prod = kit.context(inner, tools).prepare(H4.ctx(), emptyList(), ContextBudget(100_000)).system
        assertEquals(HarnessLoader.block(store.activeDir(), store.current, tools) + "\n\n# Projet", prod)
        assertTrue(prod.contains("règle x"))
        assertTrue("the harness tools come from the loader", tools[LoadSkillTool.NAME] != null)
    }

    @Test fun aRollbackDuringValiderIsNeverSilentlyUndone() = runBlocking {
        val bench = StubBenchPort(File(dir, "bench").apply { mkdirs() })
        val first = SelfImprover(store, bench, HarnessValidation { true }).evaluate(Proposal("a", "Kotlin 1", mapOf("rules/k1.md" to "- kotlin a\n")))
        assertTrue(first is SelfImprover.Outcome.Kept)
        // While the person looks at the second card, they tap « Annuler » on the first.
        val racing = SelfImprover(store, bench, HarnessValidation { assertTrue(store.undoLast()); true })
        val second = racing.evaluate(Proposal("b", "Kotlin 2", mapOf("rules/k2.md" to "- kotlin b\n- kotlin c\n")))
        assertTrue(second.toString(), second is SelfImprover.Outcome.Stale)
        assertTrue("the undo stands", !File(store.live, "rules/k1.md").exists())
        assertTrue("nothing was kept", !File(store.live, "rules/k2.md").exists())
        assertNull(store.commitIfCurrent(File(dir, "x").apply { mkdirs() }, HarnessStore.Version(0, null, 0, "improvement", "x"), expectedCurrent = 1))
    }

    @Test fun mainBuildsTheSelfImproverOnlyWithThePersonsBrokerValidation() {
        // RV-H4 SHOULD 2: nothing in main may hand SelfImprover a validation that is not a person's tap.
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val sources = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        for (f in sources) {
            val text = f.readText()
            assertTrue("${f.path} builds a HarnessValidation lambda", f.name == "SelfImprover.kt" || !Regex("""HarnessValidation\s*\{""").containsMatchIn(text))
            assertTrue("${f.path} implements HarnessValidation", f.name == "SelfImprover.kt" || !Regex(""":\s*HarnessValidation\b""").containsMatchIn(text))
            Regex("""\bSelfImprover\s*\(""").findAll(text).forEach { m ->
                if (f.name == "SelfImprover.kt" && text.lastIndexOf("class ", m.range.first).let { it >= 0 && text.substring(it, m.range.first).trim() == "class" }) return@forEach
                val args = text.substring(m.range.last, (m.range.last + 400).coerceAtMost(text.length))
                assertTrue("${f.path}: SelfImprover(...) without BrokerHarnessValidation", args.contains("BrokerHarnessValidation("))
            }
        }
    }
}
