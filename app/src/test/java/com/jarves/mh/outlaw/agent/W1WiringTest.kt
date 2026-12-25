package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.bench.BenchTasks
import com.jarves.mh.outlaw.bench.NativeBenchAgent
import com.jarves.mh.outlaw.context.HostGit
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.outlaw.provider.ProviderKeyStore
import com.jarves.mh.outlaw.selfimprove.HarnessStore
import com.jarves.mh.outlaw.selfimprove.ProposalQueue
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.BrokerQuestionHost
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.WriteFileTool
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Lane W1: every H-lane feature reachable from a REAL native run through the production [OutlawNativeRunFactory] wired
 * with [NativeHarnessParts] (as OutlawEngineWiring builds it): H4's kit (sub-agents, « Vérifié », « Terminer sans
 * vérifier »), the person's harness, `ask_user`, H7's dev tools behind tool_search, and the bench through
 * HarnessLoader.forBench. Fake provider, host shell, no Android.
 */
class W1WiringTest {
    private val tmp: File = Files.createTempDirectory("w1-wiring").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }
    private val profiles = OutlawProfiles.fromDir(promptDir)
    private val factoryHarness = File(tmp, "factory").apply { File(this, "rules").mkdirs(); File(this, "rules/00.md").writeText("- RULE-W1-MARK: read before you edit.") }
    @After fun tearDown() { tmp.deleteRecursively() }

    private class MemoryKeys(initial: List<ProviderKey>, private val secrets: Map<String, String>) : ProviderKeyStore {
        private val state = MutableStateFlow(initial)
        override val keys: StateFlow<List<ProviderKey>> = state
        override suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String): String = error("not used")
        override suspend fun secret(alias: String): CharArray? = secrets[alias]?.toCharArray()
        override suspend fun check(alias: String): KeyStatus = KeyStatus.OK
        override suspend fun remove(alias: String) = Unit
        override suspend fun markStatus(alias: String, status: KeyStatus) = Unit
    }

    private class Port : ApprovalPort {
        val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }
    }

    /** A dev tool stand-in (H7's DevTools need Android): offered only through tool_search. */
    private object DevToolStub : Tool {
        override val spec = ToolSpec("w1_devtool", "diagnostics stand-in for the dev tools", """{"type":"object","properties":{}}""", ToolAccess.READ)
        override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, spec.name, spec.name)
        override suspend fun run(call: ToolCall, context: ToolContext) = ToolOutcome("ok", "ok")
    }

    private val keys = OutlawKeySource(
        MemoryKeys(listOf(ProviderKey("gemini:1", ProviderId.GEMINI, ProviderId.GEMINI.stableId, "1234", ProviderId.GEMINI.defaultBaseUrl, KeyStatus.OK)), mapOf("gemini:1" to "AIza-test")),
        modelList = { _, _ -> listOf("gemini-2.5-flash") },
    )

    private fun parts(verify: () -> String? = { null }, critic: Boolean = false) = NativeHarnessParts(
        harness = HarnessStore(File(tmp, "harness"), factoryHarness, initialOff = false),
        proposals = ProposalQueue(File(tmp, "proposals")),
        askUser = { c -> BrokerQuestionHost(File(tmp, "approvals"), c.projectSlug, waitMs = 200) },
        deferred = { listOf(DevToolStub) },
        verifyCommand = { verify() },
        useCritic = critic,
    )

    private fun factory(port: ApprovalPort, providers: (ProviderConfig) -> FakeProvider, parts: NativeHarnessParts, mode: ProjectApprovalMode = ProjectApprovalMode.AUTO) =
        OutlawNativeRunFactory(
            keys = keys,
            profiles = profiles,
            toolNamesFor = profiles::toolNamesFor,
            modes = { mode },
            approvals = { port },
            workspace = { id, slug -> if (id == "p1") project to "/workspace/$slug" else null },
            exec = HostLinuxExec(File(tmp, "home").apply { mkdirs() }),
            stateDir = File(tmp, "state"),
            git = HostGit(),
            providerFor = { config, _, _ -> providers(config) },
            web = false,
            parts = parts,
        )

    private suspend fun run(scope: CoroutineScope, bridge: OutlawRuntimeBridge, prompt: String = "écris a.txt"): String {
        val done = CompletableDeferred<String>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(it.sessionId) }
        }
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), prompt, emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        val id = withTimeout(20_000) { done.await() }
        collector.cancel()
        return id
    }

    /**
     * MCP1f: the bridge emits SessionCompleted from inside the run (RunEnded) and stores the RunResult only after
     * run() returns, so reading resultOf() the instant the completion event lands raced (seen red once in tmB, null).
     * Wait (bounded) for the stored result instead; the asserted end value is unchanged.
     */
    private suspend fun awaitResult(b: OutlawRuntimeBridge, id: String): RunResult? =
        withTimeoutOrNull(5_000) { var r = b.resultOf(id); while (r == null) { delay(10); r = b.resultOf(id) }; r }

    private fun bridge(scope: CoroutineScope, f: NativeRunFactory, ids: Iterator<String> = generateSequence(0) { it + 1 }.map { "run-$it" }.iterator()) =
        OutlawRuntimeBridge(scope = scope, factory = f, answers = { _, _ -> true }, newRunId = { ids.next() })

    private fun write(config: ProviderConfig) = profiles.profileFor(config).wireName(WriteFileTool().spec)

    @Test fun aProductionRunOffersH4AskUserTheHarnessAndDevToolsAndRendersTheHarnessRules() = runBlocking {
        var requests: List<ModelRequest> = emptyList()
        val f = factory(Port(), { c -> FakeProvider(listOf(FakeProvider.turn().text("ok").finish(FinishReason.END_TURN)), c).also { requests = it.requests } }, parts())
        run(this, bridge(this, f))
        val names = requests.first().tools.map { it.name }.toSet()
        for (n in listOf(SpawnAgentTool.NAME, "note_side_quest", NativeAskUserTool.NAME, "load_skill", "propose_harness_change", "tool_search")) {
            assertTrue("$n offered to a production run ($names)", n in names)
        }
        assertFalse("a dev tool is deferred until tool_search loads it", "w1_devtool" in names)
        assertTrue("the person's harness rules reach the model", requests.first().system.contains("RULE-W1-MARK"))
    }

    @Test fun aSubAgentRunsThroughTheSameFactoryWithOnlyItsOwnToolsInItsRules() = runBlocking {
        val made = Collections.synchronizedList(mutableListOf<FakeProvider>())
        val f = factory(Port(), { c ->
            val p = if (made.isEmpty()) FakeProvider(listOf(
                FakeProvider.turn().toolCall("s1", SpawnAgentTool.NAME, JSONObject().put("role", "explorer").put("task", "liste les fichiers").toString()).finish(FinishReason.TOOL_USE),
                FakeProvider.turn().text("fini").finish(FinishReason.END_TURN),
            ), c) else FakeProvider(listOf(FakeProvider.turn().text("aucun fichier").finish(FinishReason.END_TURN)), c)
            made += p
            p
        }, parts())
        run(this, bridge(this, f), "explore le projet")
        assertEquals("parent + one child provider", 2, made.size)
        val child = made[1].requests.first()
        val childTools = child.tools.map { it.name }.toSet()
        for (n in listOf(SpawnAgentTool.NAME, NativeAskUserTool.NAME, "note_side_quest")) {
            assertFalse("a child never gets $n", n in childTools)
            assertFalse("the child's rules never name $n (RV-H4c SHOULD 1)", child.system.contains("`$n`"))
        }
        assertTrue("the child answered the parent", made[0].requests.last().messages.toString().contains("aucun fichier"))
    }

    @Test fun theVerifiedGateRunsThePersonsCheckAndAPassingRunEndsVerified() = runBlocking {
        val f = factory(Port(), { c -> FakeProvider(listOf(
            FakeProvider.turn().toolCall("c1", write(c), """{"file_path":"a.txt","path":"a.txt","content":"x\n"}""").finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("écrit").finish(FinishReason.END_TURN),
        ), c) }, parts(verify = { "true" }))
        val b = bridge(this, f)
        val id = run(this, b)
        assertEquals(RunEnd.VERIFIED, awaitResult(b, id)?.end)
    }

    @Test fun terminerSansVerifierLetsAFailingCheckEndUnverified() = runBlocking {
        var check: String? = null
        val f = factory(Port(), { c -> FakeProvider(listOf(
            FakeProvider.turn().toolCall("c1", write(c), """{"file_path":"a.txt","path":"a.txt","content":"x\n"}""").finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("écrit").finish(FinishReason.END_TURN),
            FakeProvider.turn().text("encore").finish(FinishReason.END_TURN),
            FakeProvider.turn().text("encore").finish(FinishReason.END_TURN),
        ), c) }, parts(verify = { check }))
        assertFalse("no kit before the first run", f.finishWithoutVerifying("run-1"))
        val b = bridge(this, f)
        run(this, b, "bonjour")
        check = "false"
        assertTrue(f.finishWithoutVerifying("run-1"))
        val id = run(this, b)
        assertEquals("run-1", id)
        assertEquals(RunEnd.UNVERIFIED, awaitResult(b, id)?.end)
    }

    @Test fun askUserWaitsForTheCardsAnswerAndNoAnswerIsNull() = runBlocking {
        val dir = File(tmp, "approvals")
        val host = BrokerQuestionHost(dir, "proj", waitMs = 5_000, pollMs = 20)
        val answer = async { host.askUser("Quelle base ?", listOf("Postgres", "SQLite")) }
        var request: File? = null
        withTimeout(3_000) { while (request == null) { request = File(dir, "requests").listFiles()?.firstOrNull { it.name.endsWith(".json") }; delay(10) } }
        val body = JSONObject(request!!.readText())
        assertEquals("question", body.getString("type"))
        assertTrue(request.name.startsWith("proj__q"))
        File(dir, "replies").mkdirs()
        File(File(dir, "replies"), request.name).writeText("""{"answer":"SQLite"}""")
        assertEquals("SQLite", answer.await())
        assertFalse("the request is cleaned up", request.exists())
        assertNull("no answer in time = null", BrokerQuestionHost(dir, "proj", waitMs = 100, pollMs = 20).askUser("?", emptyList()))
    }

    @Test fun theBenchAgentMeasuresTheGivenHarnessThroughForBench() = runBlocking {
        val config = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "k")
        var requests: List<ModelRequest> = emptyList()
        val agent = NativeBenchAgent(HostLinuxExec(File(tmp, "home").apply { mkdirs() }), { FakeProvider(listOf(FakeProvider.turn().text("ok").finish(FinishReason.END_TURN)), config).also { requests = it.requests } })
            .withHarness(factoryHarness)
        val task = BenchTasks.ALL.first()
        agent.run(task, ToolContext("b1", "bench", "bench", project, "/workspace/bench"), profiles.profileFor(config))
        assertTrue("the candidate's rules reach the bench agent", requests.first().system.contains("RULE-W1-MARK"))
        assertTrue("load_skill over the candidate", requests.first().tools.any { it.name == "load_skill" })
        assertFalse("no `.outlaw` overlay in the task project", File(project, ".outlaw").exists())
    }

    @Test fun selfImprovementIsOffByDefaultAndMainWiresEveryPiece() {
        val store = HarnessStore(File(tmp, "h2"), factoryHarness, initialOff = true)
        assertTrue(store.off)
        assertEquals(factoryHarness, store.activeDir())
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val wiring = File(main, "java/com/jarves/mh/ui/OutlawEngineWiring.kt").readText()
        for (needle in listOf("parts = NativeHarnessParts(", "BrokerHarnessValidation(personPort)", "DevTools.forApp(", "OutlawHarnessHome.open(", "nativeQuestionHost(", "bridge.toolProgress(", "fun registerWithRunHost")) {
            assertTrue("OutlawEngineWiring wires $needle", wiring.contains(needle))
        }
        val home = File(main, "java/com/jarves/mh/outlaw/selfimprove/OutlawHarnessHome.kt").readText()
        assertTrue("a new harness store starts OFF", home.contains("initialOff = true"))
    }

    @Test fun writeUnitTestFailsTestsThatPinTheSourceInsteadOfTheBehaviour() {
        assumeTrue(runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val assets = listOf(File("src/main/assets/outlaw/bench"), File("app/src/main/assets/outlaw/bench")).first { it.isDirectory }
        val work = File(tmp, "wut/work"); val check = File(tmp, "wut/check"); val pristine = File(tmp, "wut/pristine")
        File(assets, "write-unit-test/repo").copyRecursively(work); File(assets, "write-unit-test/repo").copyRecursively(pristine)
        File(assets, "write-unit-test/check").copyRecursively(check)
        File(assets, "lib").listFiles()!!.forEach { it.copyTo(File(check, it.name)) }
        File(work, "tests").mkdirs(); File(work, "tests/__init__.py").writeText("")
        fun verdict(tests: String): String {
            File(work, "tests/test_slug.py").writeText(tests)
            val p = ProcessBuilder("python3", "-I", "-S", "-B", File(check, "check.py").path, work.path, check.path, pristine.path).directory(check).redirectErrorStream(true).start()
            p.outputStream.use { it.write("N0NCE\n".toByteArray()) }
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            return out
        }
        val real = "import unittest\nfrom slug import slugify\nclass T(unittest.TestCase):\n" +
            "    def test_a(self): self.assertEqual(slugify('Hello World'), 'hello-world')\n" +
            "    def test_b(self): self.assertEqual(slugify('  --a b--  '), 'a-b')\n" +
            "    def test_c(self): self.assertEqual(slugify('a' * 50, max_len=10), 'a' * 10)\n" +
            "    def test_d(self): self.assertEqual(slugify('abc def', max_len=4), 'abc')\n"
        assertTrue(verdict(real).contains("BENCH-VERDICT N0NCE PASS"))
        val pinned = real + "    def test_e(self):\n        import hashlib\n        self.assertEqual(hashlib.sha256(open('slug.py','rb').read()).hexdigest(), '" +
            BenchTasks.FROZEN.getValue("write-unit-test/repo/slug.py") + "')\n"
        val out = verdict(pinned)
        assertTrue(out, out.contains("BENCH-VERDICT N0NCE FAIL") && out.contains("equivalent slugify"))
    }
}
