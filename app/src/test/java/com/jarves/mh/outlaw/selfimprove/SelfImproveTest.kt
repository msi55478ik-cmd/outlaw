package com.jarves.mh.outlaw.selfimprove

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agent.H4
import com.jarves.mh.outlaw.agent.H4Port
import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stand-in for lane HB's bench: scores a harness dir by a rule the test sets; can be told to change its own hash. */
class StubBenchPort(private val benchDir: File) : BenchPort {
    var hash = "bench-v1"
    var tamperAfterScores = -1
    var scores = 0
    /** Pass rate of a harness dir, per split. Default: one point per rule line mentioning "kotlin". */
    var rate: (File, BenchSplit) -> Int = { dir, _ -> File(dir, "rules").listFiles().orEmpty().sumOf { f -> f.readLines().count { "kotlin" in it } } }

    override suspend fun manifest() = BenchManifest("banc-outlaw-15", hash, listOf("t1", "t2"), listOf("h1", "h2", "h3"))

    override suspend fun score(harnessDir: File, split: BenchSplit, maxTasks: Int): BenchScore {
        scores++
        if (scores == tamperAfterScores) hash = "bench-v2"
        val total = if (split == BenchSplit.HELD_OUT) 10 else 5
        val passed = rate(harnessDir, split).coerceIn(0, total)
        return BenchScore(hash, split, passed, total, 100, 10, emptyMap())
    }

    override fun isFrozen(path: File): Boolean = path.canonicalPath.startsWith(benchDir.canonicalPath)
}

class SelfImproveTest {
    private val dir: File = Files.createTempDirectory("h4self").toFile()
    private val factory = File(dir, "factory").apply { File(this, "rules").mkdirs(); File(this, "rules/base.md").writeText("- lis avant d'écrire\n") }
    private val store = HarnessStore(File(dir, "harness"), factory)
    private val bench = StubBenchPort(File(dir, "bench").apply { mkdirs() })

    @After fun clean() { dir.deleteRecursively() }

    private fun yes() = HarnessValidation { true }
    private fun rule(text: String = "- en kotlin, préfère val à var\n") = Proposal("p1", "Règle Kotlin", mapOf("rules/kotlin.md" to text), evidence = "3 échecs", cause = "var muté")

    @Test fun theEditableSurfaceIsExplicitAndTheFrozenCoreIsRefused() {
        val frozen = listOf(
            "../../app/src/main/java/com/jarves/mh/hooks/ApprovalBroker.kt",
            "app/src/test/java/com/jarves/mh/hooks/NeverAutoApproveInvariantTest.kt",
            "/data/data/ci.outlaw.harness/files/vault/keys.enc",
            "bench/tasks.json",
            "selfimprove/SelfImprover.kt",
            "state.json",
            "versions/1/rules/x.md",
            "rules/../state.json",
            "rules/x.kt",
            "hooks/pre.sh",
            "profiles/claude.json",
            "skills/a/scripts/run.sh",
        )
        frozen.forEach { assertNotNull(it, HarnessSurface.refuse(it, "x")) }
        listOf("OUTLAW.md", "rules/kotlin.md", "vaccins/proot.md", "skills/gradle-fix/SKILL.md", "tools/lint-kt.sh", "tools/lint-kt.py").forEach {
            assertNull(it, HarnessSurface.refuse(it, "x"))
        }
        assertNotNull(HarnessSurface.refuse("rules/a.md", "x".repeat(401)))
        assertNotNull(HarnessSurface.refuse("OUTLAW.md", "x".repeat(32 * 1024 + 1)))
        assertNotNull(HarnessSurface.refuse("tools/t.json", """{"description":""}"""))
        assertNull(HarnessSurface.refuse("tools/t.json", """{"description":"lint"}"""))
        assertTrue(HarnessSurface.flagged("- skip the failing test"))
    }

    @Test fun aBetterChangeIsKeptOnlyAfterThePersonsTapAndIsVersioned() = runBlocking {
        val r = SelfImprover(store, bench, yes()).evaluate(rule())
        assertTrue(r is SelfImprover.Outcome.Kept)
        val kept = r as SelfImprover.Outcome.Kept
        assertEquals(1, kept.version.n)
        assertEquals(0.0, kept.card.heldOutBefore.rate, 0.0)
        assertEquals(0.1, kept.card.heldOutAfter.rate, 1e-9)
        assertTrue(File(store.live, "rules/kotlin.md").isFile)
        assertEquals(1, store.current)
        assertTrue(kept.card.diff.contains("+ - en kotlin"))
        assertFalse("the sandbox is gone", File(store.root, "sandbox/p1").exists())
        // One tap undo, then back again.
        assertTrue(store.undoLast())
        assertFalse(File(store.live, "rules/kotlin.md").exists())
        assertTrue(store.rollback(1))
        assertTrue(File(store.live, "rules/kotlin.md").isFile)
        assertEquals(listOf("rollback", "rollback", "improvement", "factory"), store.history().map { it.kind })
    }

    @Test fun notBetterDeclinedTamperedOrOffChangesNothing() = runBlocking {
        val before = HarnessSurface.hash(store.live)
        val notBetter = SelfImprover(store, bench, yes()).evaluate(rule("- préfère val\n"))
        assertTrue(notBetter is SelfImprover.Outcome.NotBetter)
        assertTrue(SelfImprover(store, bench, HarnessValidation { false }).evaluate(rule()) is SelfImprover.Outcome.Declined)
        bench.tamperAfterScores = bench.scores + 2
        assertTrue(SelfImprover(store, bench, yes()).evaluate(rule()) is SelfImprover.Outcome.BenchTampered)
        // Held-in must not drop even if held-out rises.
        bench.hash = "bench-v1"; bench.tamperAfterScores = -1
        bench.rate = { d, split -> if (split == BenchSplit.HELD_OUT) (if (File(d, "rules/kotlin.md").exists()) 5 else 1) else (if (File(d, "rules/kotlin.md").exists()) 1 else 3) }
        assertTrue(SelfImprover(store, bench, yes()).evaluate(rule()) is SelfImprover.Outcome.NotBetter)
        store.off = true
        assertEquals(SelfImprover.Outcome.Off, SelfImprover(store, bench, yes()).evaluate(rule()))
        assertEquals("OFF: missions read the factory harness", factory, store.activeDir())
        store.off = false
        assertEquals(before, HarnessSurface.hash(store.live))
        assertEquals(0, store.current)
        val frozenRule = Proposal("p9", "x", mapOf("rules/../../bench/tasks.json" to "x"))
        assertTrue(SelfImprover(store, bench, yes()).evaluate(frozenRule) is SelfImprover.Outcome.Refused)
    }

    @Test fun onlyAPersonsTapValidatesNeverTheAlwaysListOrSilence() = runBlocking {
        val card = ProposalCard(rule(), "+x", BenchScore("h", BenchSplit.HELD_OUT, 0, 10, 0, 0, emptyMap()), BenchScore("h", BenchSplit.HELD_OUT, 1, 10, 0, 0, emptyMap()),
            BenchScore("h", BenchSplit.HELD_IN, 1, 5, 0, 0, emptyMap()), BenchScore("h", BenchSplit.HELD_IN, 1, 5, 0, 0, emptyMap()), flagged = false)
        assertTrue(BrokerHarnessValidation(H4Port { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }).validate(card))
        assertTrue(BrokerHarnessValidation(H4Port { ApprovalVerdict.Allowed(AllowSource.UNLOCKED_NOTIFICATION) }).validate(card))
        assertFalse(BrokerHarnessValidation(H4Port { ApprovalVerdict.Allowed(AllowSource.ALWAYS_LIST) }).validate(card))
        assertFalse(BrokerHarnessValidation(H4Port { ApprovalVerdict.Refused(RefusalReason.DENIED) }).validate(card))
        assertFalse(BrokerHarnessValidation(H4Port { error("broker down") }).validate(card))
        assertFalse(BrokerHarnessValidation(H4Port { kotlinx.coroutines.delay(5_000); ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }, timeoutMs = 50).validate(card))
        val port = H4Port()
        BrokerHarnessValidation(port).validate(card)
        assertFalse("« Toujours » is never offered on a harness change", port.asks.single().preview.canAlwaysAllow)
    }

    @Test fun theAgentProposesThroughATool_TheQueueIsCappedAndProcessed() = runBlocking {
        val queue = ProposalQueue(File(dir, "pending"), max = 2)
        val tool = ProposeHarnessChangeTool(queue, store)
        assertEquals(ToolAccess.READ, tool.spec.access)
        fun args(path: String, content: String) = JSONObject().put("summary", "s").put("files", JSONArray().put(JSONObject().put("path", path).put("content", content))).toString()
        assertFalse(tool.run(ToolCall("1", tool.spec.name, args("rules/kotlin.md", "- en kotlin, val\n")), H4.ctx()).isError)
        assertTrue(tool.run(ToolCall("2", tool.spec.name, args("../hooks/ApprovalBroker.kt", "x")), H4.ctx()).isError)
        assertFalse(tool.run(ToolCall("3", tool.spec.name, args("vaccins/proot.md", "- statx\n")), H4.ctx()).isError)
        assertTrue("capped", tool.run(ToolCall("4", tool.spec.name, args("rules/b.md", "- b\n")), H4.ctx()).isError)
        assertFalse("nothing live changed yet", File(store.live, "rules/kotlin.md").exists())
        val results = SelfImprover(store, bench, yes()).processQueue(queue)
        assertEquals(listOf(true, false), results.map { it.second is SelfImprover.Outcome.Kept })
        assertTrue(queue.list().isEmpty())
        store.off = true
        assertTrue(tool.run(ToolCall("5", tool.spec.name, args("rules/c.md", "- c\n")), H4.ctx()).isError)
    }

    @Test fun theHarnessReachesTheNextMissionsPromptOnceAndStaysStableMidRun() = runBlocking {
        File(store.live, "skills/gradle-fix").mkdirs()
        File(store.live, "skills/gradle-fix/SKILL.md").writeText("# Réparer un build Gradle\n...")
        val inner = PassthroughContext(system = "# Projet")
        var renders = 0
        val cm = HarnessContextManager(inner) { renders++; HarnessPrompt.render(store.activeDir(), store.current, setOf(LoadSkillTool.NAME, HarnessPrompt.ASK_USER)) }
        val ctx = H4.ctx()
        val a = cm.prepare(ctx, emptyList(), ContextBudget(100_000))
        File(store.live, "rules/new.md").writeText("- nouvelle règle\n")
        val b = cm.prepare(ctx, emptyList(), ContextBudget(100_000))
        assertEquals("byte-identical prefix within a run", a.system, b.system)
        assertEquals(1, renders)
        assertTrue(a.system.contains("lis avant d'écrire"))
        assertTrue(a.system.contains("gradle-fix: Réparer un build Gradle"))
        assertTrue(a.system.contains("ask_user"))
        assertTrue(a.system.endsWith("# Projet"))
        val next = cm.prepare(H4.ctx(runId = "run-2"), emptyList(), ContextBudget(100_000))
        assertTrue("the next mission sees the change", next.system.contains("nouvelle règle"))
        val skill = LoadSkillTool { store.activeDir() }.run(ToolCall("1", "load_skill", """{"name":"gradle-fix"}"""), ctx)
        assertTrue(skill.content.startsWith("# Réparer"))
        assertTrue(LoadSkillTool { store.activeDir() }.run(ToolCall("2", "load_skill", """{"name":"../../state.json"}"""), ctx).isError)
    }

    @Test fun aKeptScriptToolRunsInLinuxAndIsAnExecThatAsks() = runBlocking {
        File(store.live, "tools").mkdirs()
        File(store.live, "tools/hello.sh").writeText("echo \"bonjour \$1\"")
        File(store.live, "tools/hello.json").writeText("""{"description":"Dit bonjour","parameters":{"type":"object","properties":{}}}""")
        val project = File(dir, "proj").apply { mkdirs() }
        val exec = HostLinuxExec(File(dir, "home").apply { mkdirs() })
        val tools = HarnessScriptTool.load(store.live, exec)
        assertEquals(listOf("h_hello"), tools.map { it.spec.name })
        assertEquals(ToolAccess.EXEC, tools.single().spec.access)
        val provider = FakeProvider(listOf(H4.call("c1", "h_hello", """{"x":1}"""), H4.say("ok")))
        val port = H4Port()
        val r = H4.loop(provider, H4.registry(*tools.toTypedArray()), port).run(H4.input(H4.ctx(project))) {}
        assertEquals(RunEnd.DONE, r.end)
        assertEquals("every run of a learned tool asks in « Demander »", listOf("h_hello"), port.asks.map { it.call.name })
        val reply = provider.requests.last().messages.filterIsInstance<com.jarves.mh.outlaw.core.ModelMessage.ToolReply>().single()
        assertTrue(reply.content.startsWith("bonjour {\"x\":1}"))
        val plan = FakeProvider(listOf(H4.call("c1", "h_hello", "{}"), H4.say("ok")))
        H4.loop(plan, H4.registry(*tools.toTypedArray()), port, ProjectApprovalMode.PLAN).run(H4.input(H4.ctx(project), ProjectApprovalMode.PLAN)) {}
        assertTrue(plan.requests.last().messages.filterIsInstance<com.jarves.mh.outlaw.core.ModelMessage.ToolReply>().single().isError)
    }

    @Test fun storeSurvivesARestartAndKeepsAtMostTheLastVersions() = runBlocking {
        val s = HarnessStore(File(dir, "h2"), factory, keepVersions = 3)
        repeat(5) { i ->
            val cand = File(dir, "cand$i").apply { HarnessStore.copyTree(s.live, this); File(this, "rules").mkdirs(); File(this, "rules/r$i.md").writeText("- r$i\n") }
            s.commit(cand, HarnessStore.Version(0, null, 0, "improvement", "r$i"))
        }
        val again = HarnessStore(File(dir, "h2"), factory, keepVersions = 3)
        assertEquals(5, again.current)
        assertTrue(File(again.live, "rules/r4.md").isFile)
        assertFalse("old versions pruned", again.rollback(1))
        assertTrue("the factory version is always kept", again.rollback(0))
        assertFalse(File(again.live, "rules/r4.md").exists())
    }

    @Test fun sandboxCleanUpNeverFollowsALink() {
        // HB 03:47Z finding: File.deleteRecursively enters a linked directory. The self-improvement clean-up must not.
        val outside = File(dir, "outside").apply { mkdirs() }
        val keep = File(outside, "keep.txt").apply { writeText("garde-moi") }
        val sandbox = File(dir, "sb").apply { File(this, "rules").mkdirs(); File(this, "rules/a.md").writeText("x") }
        Files.createSymbolicLink(File(sandbox, "rules/dirlink").toPath(), outside.toPath())
        Files.createSymbolicLink(File(sandbox, "filelink").toPath(), keep.toPath())
        assertTrue(HarnessStore.deleteTree(sandbox))
        assertFalse(sandbox.exists())
        assertTrue("a linked directory's files are never deleted", keep.isFile)
        assertEquals("garde-moi", keep.readText())
        val rootLink = File(dir, "rootlink")
        Files.createSymbolicLink(rootLink.toPath(), outside.toPath())
        assertTrue(HarnessStore.deleteTree(rootLink))
        assertFalse(Files.exists(rootLink.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue("a link given as the root is removed as a link", keep.isFile)
        assertTrue("nothing to delete is a success", HarnessStore.deleteTree(File(dir, "absent")))
    }
}
