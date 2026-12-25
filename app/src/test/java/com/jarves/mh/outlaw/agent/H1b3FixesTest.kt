package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.context.HostGit
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.outlaw.provider.ProviderKeyStore
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.ClearedPerCall
import com.jarves.mh.outlaw.tool.EscalationGate
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.fs.ReadFileTool
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane H1b3 (RV-H1b): the key the « Outlaw » engine picks is a WORKING one first (MUST 1), a provider refusal is
 * remembered on the key (SHOULD 5), the in-tool re-ask is skipped only for the exact call the loop cleared (SHOULD 1),
 * and « Vaccins » get the scrubbed error and never write into the project in Plan (SHOULD 4).
 */
class H1b3FixesTest {
    private val tmp: File = Files.createTempDirectory("h1b3").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }
    private val profiles = OutlawProfiles.fromDir(promptDir)
    private val ctx = ToolContext("run-1", "p1", "proj", project, "/workspace/proj")
    @After fun tearDown() { tmp.deleteRecursively() }

    private class MemoryKeys(
        initial: List<ProviderKey>,
        private val secrets: Map<String, String> = emptyMap(),
        /** What a fresh models-list check answers (H1b4: an AUTH is confirmed by it before INVALID is written). */
        private val checkResult: KeyStatus = KeyStatus.OK,
    ) : ProviderKeyStore {
        private val state = MutableStateFlow(initial)
        override val keys: StateFlow<List<ProviderKey>> = state
        val marks = Collections.synchronizedList(mutableListOf<Pair<String, KeyStatus>>())
        val checks = Collections.synchronizedList(mutableListOf<String>())
        override suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String): String = error("not used")
        override suspend fun secret(alias: String): CharArray? = (secrets[alias] ?: "k").toCharArray()
        override suspend fun check(alias: String): KeyStatus {
            checks += alias
            state.value = state.value.map { if (it.alias == alias) it.copy(status = checkResult, checkedAtMillis = 1_000L) else it }
            return checkResult
        }
        override suspend fun remove(alias: String) = Unit
        override suspend fun markStatus(alias: String, status: KeyStatus) {
            marks += alias to status
            state.value = state.value.map { if (it.alias == alias) it.copy(status = status, checkedAtMillis = 1_000L) else it }
        }
    }

    private fun key(provider: ProviderId, alias: String, status: KeyStatus, checkedAt: Long? = null) =
        ProviderKey(alias, provider, provider.stableId, "1234", provider.defaultBaseUrl, status, checkedAt)

    private class Port(private val allow: Boolean) : ApprovalPort {
        val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict {
            asks += ask
            return if (allow) ApprovalVerdict.Allowed(AllowSource.CARD_TAP) else ApprovalVerdict.Refused(RefusalReason.DENIED, "non")
        }
    }

    private fun factory(
        keys: OutlawKeySource,
        provider: (ProviderConfig) -> FakeProvider,
        mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        seen: MutableList<ProviderConfig> = mutableListOf(),
    ) = OutlawNativeRunFactory(
        keys = keys,
        profiles = profiles,
        toolNamesFor = profiles::toolNamesFor,
        modes = { mode },
        approvals = { Port(allow = true) },
        workspace = { id, slug -> if (id == "p1") project to "/workspace/$slug" else null },
        exec = HostLinuxExec(File(tmp, "home").apply { mkdirs() }),
        stateDir = File(tmp, "state"),
        git = HostGit(),
        providerFor = { config, _, _ -> seen += config; provider(config) },
        web = false,
    )

    private suspend fun runThrough(scope: CoroutineScope, f: NativeRunFactory, prompt: String = "salut"): List<RuntimeEvent> {
        val bridge = OutlawRuntimeBridge(scope = scope, factory = f, answers = { _, _ -> true }, newRunId = { "run-1" })
        val got = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { got += it; if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(Unit) }
        }
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), prompt, emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        withTimeout(10_000) { done.await() }
        collector.cancel()
        return got.toList()
    }

    // MUST 1 — the three cases the review names.
    @Test fun anExhaustedGeminiKeyNeverBeatsAWorkingKeyOfAnotherVendor() = runBlocking {
        val exhausted = OutlawKeySource(MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA), key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.OK))))
        assertEquals("Gemini NO_QUOTA + DeepSeek OK → DeepSeek", "deepseek:1", exhausted.resolve()!!.config.keyAlias)

        val bothOk = OutlawKeySource(MemoryKeys(listOf(key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.OK), key(ProviderId.GEMINI, "gemini:1", KeyStatus.OK))))
        assertEquals("both OK → Gemini first", "gemini:1", bothOk.resolve()!!.config.keyAlias)

        val onlyExhausted = OutlawKeySource(MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA))))
        assertTrue("an exhausted key is still a key", onlyExhausted.hasAnyKey())
        assertEquals("only Gemini NO_QUOTA → still Gemini", "gemini:1", onlyExhausted.resolve()!!.config.keyAlias)
    }

    @Test fun keysRankByStatusClassThenVendorAndInvalidNever() = runBlocking {
        fun pick(vararg k: ProviderKey) = runBlocking { OutlawKeySource(MemoryKeys(k.toList()), clock = { 100_000_000L }).resolve()?.config?.keyAlias }
        assertEquals("UNCHECKED beats UNREACHABLE", "anthropic:1",
            pick(key(ProviderId.GEMINI, "gemini:1", KeyStatus.UNREACHABLE), key(ProviderId.ANTHROPIC, "anthropic:1", KeyStatus.UNCHECKED)))
        assertEquals("UNREACHABLE beats NO_QUOTA", "openai:1",
            pick(key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA, checkedAt = 99_000_000L), key(ProviderId.OPENAI, "openai:1", KeyStatus.UNREACHABLE)))
        assertEquals("OK beats UNCHECKED whatever the vendor", "openrouter:1",
            pick(key(ProviderId.GEMINI, "gemini:1", KeyStatus.UNCHECKED), key(ProviderId.OPENROUTER, "openrouter:1", KeyStatus.OK)))
        assertNull("INVALID is never picked", pick(key(ProviderId.GEMINI, "gemini:1", KeyStatus.INVALID)))
        // A NO_QUOTA mark older than QUOTA_RETRY_MS is tried again like an unchecked key (free-tier quotas reset).
        val old = 100_000_000L - OutlawKeySource.QUOTA_RETRY_MS - 1
        assertEquals("an old quota mark ranks with UNCHECKED, Gemini first inside it", "gemini:1",
            pick(key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.UNCHECKED), key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA, checkedAt = old)))
        assertEquals("…but still after an OK key", "deepseek:1",
            pick(key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.OK), key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA, checkedAt = old)))
    }

    @Test fun onlyAnExhaustedGeminiKeyIsTheTypedQuotaFailureNotNoKey() = runBlocking {
        val store = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA)))
        val seen = mutableListOf<ProviderConfig>()
        val events = runThrough(this, factory(OutlawKeySource(store), { config ->
            FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.QUOTA, "quota"))), config)
        }, seen = seen))
        assertEquals("the run really went to the Gemini key", "gemini:1", seen.single().keyAlias)
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.QUOTA, failed.kind)
        assertFalse("not the « no key » card", failed.reason.contains("Aucune clé"))
    }

    // SHOULD 5 — what a real run learns about the key is kept on it.
    @Test fun aKeyTheProviderRefusesIsMarkedSoTheNextRunTakesAnother() = runBlocking {
        // H1b4 (RV-H1b2 MUST 1b): the AUTH is confirmed by a fresh check that rejects the key, then it is skipped.
        val store = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.OK), key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.OK)), checkResult = KeyStatus.INVALID)
        val keys = OutlawKeySource(store, confirmScope = this)
        val seen = mutableListOf<ProviderConfig>()
        val f = factory(keys, { config ->
            if (config.keyAlias == "gemini:1") FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.AUTH, "API key not valid"))), config)
            else FakeProvider(listOf(FakeProvider.turn().text("Bonjour.").finish(FinishReason.END_TURN)), config)
        }, seen = seen)
        val first = runThrough(this, f)
        assertEquals(StopReason.AUTH, (first.last() as RuntimeEvent.SessionFailed).kind)
        keys.awaitConfirmations()
        assertEquals("confirmed by one check of that key", listOf("gemini:1"), store.checks.toList())
        assertEquals(KeyStatus.INVALID, store.keys.value.first { it.alias == "gemini:1" }.status)
        val second = runThrough(this, f)
        assertTrue(second.last() is RuntimeEvent.SessionCompleted)
        assertEquals("the refused key is skipped on the next run", listOf("gemini:1", "deepseek:1"), seen.map { it.keyAlias })
        keys.awaitConfirmations()
        assertEquals("a run that worked checks and marks nothing", 1, store.checks.size)
        assertTrue(store.marks.isEmpty())
    }

    @Test fun aQuotaRefusalDemotesTheKeyBehindAWorkingOne() = runBlocking {
        val store = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.OK), key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.OK)))
        val keys = OutlawKeySource(store, clock = { 2_000L })
        runThrough(this, factory(keys, { config -> FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.QUOTA, "429 quota"))), config) }))
        assertEquals(listOf("gemini:1" to KeyStatus.NO_QUOTA), store.marks.toList())
        assertEquals("deepseek:1", keys.resolve()!!.config.keyAlias)
        // network / server failures say nothing about the key
        keys.markRefused("deepseek:1", ProviderErrorKind.NETWORK)
        keys.markRefused(OutlawKeySource.SHARED_GEMINI_ALIAS, ProviderErrorKind.AUTH)
        assertEquals(1, store.marks.size)
    }

    // SHOULD 1 — only the exact call the loop cleared skips the Auto NETWORK re-ask.
    @Test fun aNestedShellCallInsideAnotherToolsRunIsStillReAskedInAuto() = runBlocking {
        val port = Port(allow = false)
        // The re-ask is what this test pins; B2's « no new card after Refuser in this run » latch is pinned on its own
        // (V022B2CardLifecycleTest), so this gate does not latch: every check below must reach the card again.
        val gate = EscalationGate(ToolGate(port, 5_000, latchRefusals = false)) { ProjectApprovalMode.AUTO }
        val shell = ShellTool(HostLinuxExec(File(tmp, "home").apply { mkdirs() }))
        val outer = ToolCall("c1", "run_checks", """{"x":1}""")
        val curl = ToolCall("c1-inner", "shell", """{"command":"curl -s https://example.com"}""")

        val nested = withContext(ClearedPerCall(outer)) { gate.check(shell, curl, ctx, ToolAccess.NETWORK) }
        assertNotNull("a call the loop did not clear is refused without a yes", nested)
        assertEquals("…after its own card", 1, port.asks.size)

        val sameIdOtherArgs = withContext(ClearedPerCall(curl.copy(argumentsJson = """{"command":"echo"}"""))) { gate.check(shell, curl, ctx, ToolAccess.NETWORK) }
        assertNotNull("same id with other arguments is another call", sameIdOtherArgs)
        assertEquals(2, port.asks.size)

        val cleared = withContext(ClearedPerCall(curl)) { gate.check(shell, curl, ctx, ToolAccess.NETWORK) }
        assertNull("the very call the loop cleared is not asked twice", cleared)
        assertEquals(2, port.asks.size)

        val outside = gate.check(shell, curl, ctx, ToolAccess.NETWORK)
        assertNotNull("outside the loop the re-ask stays", outside)
        assertEquals(3, port.asks.size)
    }

    // SHOULD 4 — the vaccin hook gets the scrubbed error.
    @Test fun theVaccinHookGetsTheScrubbedError() = runBlocking {
        val secretError = "error: GET https://api.example.com/v1/x?key=AIzaSyA-very-secret-123 failed: api_key=sk-live-SECRET42"
        val failing = FakeTool("read_file", ToolAccess.READ) { ToolOutcome(secretError, "Échec", isError = true) }
        val heard = Collections.synchronizedList(mutableListOf<String>())
        val loop = OutlawAgentLoop(
            FakeProvider(listOf(
                FakeProvider.turn().toolCall("c1", "read_file", """{"path":"a"}""").finish(FinishReason.TOOL_USE),
                FakeProvider.turn().text("fini").finish(FinishReason.END_TURN),
            )),
            ToolRegistry(listOf(failing)), ToolGate(Port(true), 5_000), { ProjectApprovalMode.DEMANDER }, PassthroughContext(),
            retry = RetryPolicy(maxAttempts = 2, jitterRatio = 0.0),
            options = LoopOptions(sleep = {}, onToolError = { _, _, error -> heard += error; null }),
        )
        loop.run(RunInput("run-1", ctx, ProjectApprovalMode.DEMANDER, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "k"), "lis a")) {}
        val got = heard.single()
        assertFalse(got, got.contains("AIzaSyA-very-secret-123"))
        assertFalse(got, got.contains("SECRET42"))
        assertEquals(ErrorText.scrub(secretError), got)
    }

    // SHOULD 4 — never `.outlaw/vaccins.md` in Plan; the same errors in « Demander » do write it (the control).
    @Test fun vaccinsNeverWriteIntoTheProjectInPlan() = runBlocking {
        for (mode in listOf(ProjectApprovalMode.PLAN, ProjectApprovalMode.DEMANDER)) {
            File(project, ".outlaw").deleteRecursively()
            File(tmp, "state").deleteRecursively()
            val keys = OutlawKeySource(MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.OK))))
            val events = runThrough(this, factory(keys, { config ->
                val wire = profiles.profileFor(config).wireName(ReadFileTool().spec)
                FakeProvider(listOf(
                    FakeProvider.turn().toolCall("c1", wire, """{"file_path":"src/Absent.kt","path":"src/Absent.kt"}""").finish(FinishReason.TOOL_USE),
                    FakeProvider.turn().toolCall("c2", wire, """{"file_path":"src/Absent.kt","path":"src/Absent.kt","offset":1}""").finish(FinishReason.TOOL_USE),
                    FakeProvider.turn().text("absent").finish(FinishReason.END_TURN),
                ), config)
            }, mode = mode), prompt = "lis src/Absent.kt")
            assertTrue("$mode: ${events.last()}", events.last() is RuntimeEvent.SessionCompleted)
            val written = File(project, ".outlaw/vaccins.md").exists()
            if (mode == ProjectApprovalMode.PLAN) assertFalse("Plan never writes into the project", written)
            else assertTrue("« Demander » learns the vaccin (control)", written)
        }
    }
}
