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
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.outlaw.provider.ProviderKeyStore
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.HostProcessLauncher
import com.jarves.mh.outlaw.tool.ProcessLedger
import com.jarves.mh.outlaw.tool.ProcessTree
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.fs.WriteFileTool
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
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane H1b: the production [OutlawNativeRunFactory] end to end through [OutlawRuntimeBridge] with the fake provider —
 * the stored key (Gemini first), the real h3 tools behind the « Demander » port, h5's checkpoints and context engine,
 * the shipped model profiles; and the typed failures (no key, no broker). No network, no Android.
 */
class OutlawNativeRunFactoryTest {
    private val tmp: File = Files.createTempDirectory("h1b-factory").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }
    private val profiles = OutlawProfiles.fromDir(promptDir)
    @After fun tearDown() { tmp.deleteRecursively() }

    private class MemoryKeys(initial: List<ProviderKey>, private val secrets: Map<String, String>) : ProviderKeyStore {
        private val state = MutableStateFlow(initial)
        override val keys: StateFlow<List<ProviderKey>> = state
        val read = mutableListOf<String>()
        override suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String): String = error("not used")
        override suspend fun secret(alias: String): CharArray? { read += alias; return secrets[alias]?.toCharArray() }
        override suspend fun check(alias: String): KeyStatus = KeyStatus.OK
        override suspend fun remove(alias: String) = Unit
        override suspend fun markStatus(alias: String, status: KeyStatus) = Unit
    }

    private fun key(provider: ProviderId, alias: String, status: KeyStatus = KeyStatus.OK) =
        ProviderKey(alias, provider, provider.stableId, "1234", provider.defaultBaseUrl, status)

    private class Port(private val allow: Boolean) : ApprovalPort {
        val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict {
            asks += ask
            return if (allow) ApprovalVerdict.Allowed(AllowSource.CARD_TAP) else ApprovalVerdict.Refused(com.jarves.mh.outlaw.tool.RefusalReason.DENIED, "")
        }
    }

    private fun factory(
        keys: OutlawKeySource,
        port: ApprovalPort?,
        provider: (ProviderConfig) -> FakeProvider,
        mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        seen: MutableList<ProviderConfig> = mutableListOf(),
        ledger: ProcessLedger? = null,
    ) = OutlawNativeRunFactory(
        keys = keys,
        profiles = profiles,
        toolNamesFor = profiles::toolNamesFor,
        modes = { mode },
        approvals = { port },
        workspace = { id, slug -> if (id == "p1") project to "/workspace/$slug" else null },
        exec = HostLinuxExec(File(tmp, "home").apply { mkdirs() }),
        ledger = ledger,
        stateDir = File(tmp, "state"),
        git = HostGit(),
        providerFor = { config, _, _ -> seen += config; provider(config) },
        web = false,
    )

    private suspend fun runThrough(scope: CoroutineScope, f: NativeRunFactory, prompt: String = "écris a.txt"): Pair<OutlawRuntimeBridge, List<RuntimeEvent>> {
        val bridge = OutlawRuntimeBridge(scope = scope, factory = f, answers = { _, _ -> true }, newRunId = { "run-1" })
        val got = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { got += it; if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(Unit) }
        }
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), prompt, emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        withTimeout(10_000) { done.await() }
        collector.cancel()
        return bridge to got.toList()
    }

    @Test fun aRealRunUsesTheStoredGeminiKeyTheRealToolsTheBrokerPortAndACheckpoint() = runBlocking {
        val store = MemoryKeys(listOf(key(ProviderId.DEEPSEEK, "deepseek:1"), key(ProviderId.GEMINI, "gemini:1")), mapOf("gemini:1" to "AIza-test"))
        val keys = OutlawKeySource(store, modelList = { k, _ -> if (k.provider == ProviderId.GEMINI) listOf("gemini-2.5-pro", "gemini-2.5-flash") else null })
        val port = Port(allow = true)
        val seen = mutableListOf<ProviderConfig>()
        var requests: List<ModelRequest> = emptyList()
        val f = factory(keys, port, { config ->
            val wire = profiles.profileFor(config).wireName(WriteFileTool().spec)
            FakeProvider(listOf(
                FakeProvider.turn().toolCall("c1", wire, """{"file_path":"a.txt","path":"a.txt","content":"bonjour\n"}""").finish(FinishReason.TOOL_USE),
                FakeProvider.turn().text("C'est écrit.").finish(FinishReason.END_TURN),
            ), config).also { requests = it.requests }
        }, seen = seen)
        val (_, events) = runThrough(this, f)

        assertEquals("Gemini first, its own key alias", ProviderId.GEMINI, seen.single().id)
        assertEquals("gemini:1", seen.single().keyAlias)
        assertEquals("the default model is chosen from the key's own list", "gemini-2.5-flash", seen.single().model)
        assertEquals("the write asked the person once", 1, port.asks.size)
        assertEquals("bonjour\n", File(project, "a.txt").readText())
        assertTrue("checkpoint taken before the write (h5 shadow store)", File(tmp, "state/shadow").walkTopDown().any { it.isFile })
        assertTrue(events.first() is RuntimeEvent.SessionStarted)
        assertTrue(events.last() is RuntimeEvent.SessionCompleted)
        assertTrue("h5's project context reached the model", requests.first().system.contains("proj"))
        assertTrue("the person's own repo is never touched by checkpoints", !File(project, ".git").exists())
    }

    @Test fun noStoredKeyIsTheTypedKeyFailureAndTheSharedGeminiKeyIsUsedWhenItIsTheOnlyOne() = runBlocking {
        // H1b4: no key at all is « Aucune clé » (only refused keys say « Clé refusée », see H1b4FixesTest)
        val none = OutlawKeySource(MemoryKeys(emptyList(), emptyMap()))
        assertFalse(none.hasAnyKey())
        assertNull(none.resolve())
        val (_, events) = runThrough(this, factory(none, Port(true), { error("no provider without a key") }))
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.AUTH, failed.kind)
        assertTrue(failed.reason.contains("clé"))
        val invalidOnly = OutlawKeySource(MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:bad", KeyStatus.INVALID)), emptyMap()))
        assertFalse(invalidOnly.hasAnyKey())
        assertNull(invalidOnly.resolve())

        val shared = OutlawKeySource(MemoryKeys(emptyList(), emptyMap()), sharedGeminiKey = { "AIza-agy" })
        val r = shared.resolve()!!
        assertEquals(ProviderId.GEMINI, r.config.id)
        assertEquals("AIza-agy", String(shared.secret(r.config.keyAlias)!!))
    }

    @Test fun withoutTheApprovalBrokerNoNativeRunStarts() = runBlocking {
        val keys = OutlawKeySource(MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1")), mapOf("gemini:1" to "k")))
        val (_, events) = runThrough(this, factory(keys, port = null, provider = { error("must not start") }))
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertTrue(failed.reason.contains("approbations"))
        assertTrue(events.none { it is RuntimeEvent.AssistantDelta })
    }

    @Test fun aRefusedWriteThroughTheFactoryNeverTouchesTheProject() = runBlocking {
        val keys = OutlawKeySource(MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1")), mapOf("gemini:1" to "k")))
        val port = Port(allow = false)
        val f = factory(keys, port, { config ->
            val wire = profiles.profileFor(config).wireName(WriteFileTool().spec)
            FakeProvider(listOf(
                FakeProvider.turn().toolCall("c1", wire, """{"file_path":"a.txt","path":"a.txt","content":"x"}""").finish(FinishReason.TOOL_USE),
                FakeProvider.turn().text("Refusé, je m'arrête.").finish(FinishReason.END_TURN),
            ), config)
        })
        runThrough(this, f)
        assertEquals(1, port.asks.size)
        assertFalse(File(project, "a.txt").exists())
    }

    @Test fun aBackgroundJobTheRunStartedIsStoppedWhenTheRunEnds() = runBlocking {
        // H1b2 (IH's nit): `shell background:true` jobs never outlive their run — the run's end stops them and their children.
        val store = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1")), mapOf("gemini:1" to "AIza-test"))
        val keys = OutlawKeySource(store, modelList = { _, _ -> listOf("gemini-2.5-flash") })
        val launched = Collections.synchronizedList(mutableListOf<Process>())
        val host = HostProcessLauncher()
        val ledger = ProcessLedger({ argv, cwd, env, log -> host.launch(argv, cwd, env, log).also { launched += it } }, File(tmp, "logs"))
        val port = Port(allow = true)
        try {
            val f = factory(keys, port, { config ->
                val wire = profiles.profileFor(config).wireName(ShellTool(HostLinuxExec(File(tmp, "home"))).spec)
                FakeProvider(listOf(
                    FakeProvider.turn().toolCall("c1", wire, """{"command":"echo up; sleep 30","background":true}""").finish(FinishReason.TOOL_USE),
                    FakeProvider.turn().text("Serveur lancé.").finish(FinishReason.END_TURN),
                ), config)
            }, ledger = ledger)
            val (_, events) = runThrough(this, f, prompt = "lance le serveur")
            assertTrue(events.last() is RuntimeEvent.SessionCompleted)
            assertEquals("the background start asked the person once (« Demander »)", 1, port.asks.size)
            assertEquals("the run really started one background job", 1, launched.size)
            // the bridge reports the end before the loop's own `finally` returns: give the stop (TERM, 2 s grace) its time
            assertTrue("the job was stopped when the run ended", launched.single().waitFor(8, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("pid known, so its children were in the kill list", ProcessTree.pidOf(launched.single()) != null)
            repeat(40) { if (ledger.list().isEmpty()) return@repeat; Thread.sleep(50) }
            assertTrue("stopped entries are forgotten", ledger.list().isEmpty())
        } finally {
            ledger.stopAll()
            launched.forEach { it.destroyForcibly() }
        }
    }
}
