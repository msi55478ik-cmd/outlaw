package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.context.HostGit
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.OutlawTierRouting
import com.jarves.mh.outlaw.provider.Presets
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.outlaw.provider.ProviderKeyStore
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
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
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * F8 (beta 4): « Éco / Normal / Max » changes the key and the model a native Outlaw run really takes. Éco = the
 * cheapest working model, Normal = the first working key and its everyday model (unchanged), Max = the strongest
 * working model, judged by the vendors' list prices ([com.jarves.mh.outlaw.provider.CostTable]). A level a key
 * cannot serve falls back to what that key has, and the value says which model was taken.
 * Red on 7e937c75: OutlawTierRouting, OutlawTierState and OutlawKeySource's tier did not exist.
 */
class F8TierRoutingTest {
    private val tmp: File = Files.createTempDirectory("f8tier").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }
    private val profiles = OutlawProfiles.fromDir(promptDir)
    @After fun tearDown() { tmp.deleteRecursively() }

    private class MemoryKeys(initial: List<ProviderKey>) : ProviderKeyStore {
        private val state = MutableStateFlow(initial)
        override val keys: StateFlow<List<ProviderKey>> = state
        override suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String): String = error("not used")
        override suspend fun secret(alias: String): CharArray? = "k".toCharArray()
        override suspend fun check(alias: String): KeyStatus = KeyStatus.OK
        override suspend fun remove(alias: String) = Unit
        override suspend fun markStatus(alias: String, status: KeyStatus) = Unit
    }

    private fun key(provider: ProviderId, alias: String, status: KeyStatus = KeyStatus.OK) =
        ProviderKey(alias, provider, provider.stableId, "1234", provider.defaultBaseUrl, status, null)

    /** The ids each vendor's models list answers (the shapes the live lists return). */
    private val lists: Map<ProviderId, List<String>> = mapOf(
        ProviderId.GEMINI to listOf("gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.5-flash-lite", "text-embedding-004"),
        ProviderId.ANTHROPIC to listOf("claude-haiku-4-5-20251001", "claude-sonnet-4-5-20250929", "claude-opus-4-1-20250805"),
        ProviderId.DEEPSEEK to listOf("deepseek-chat", "deepseek-reasoner"),
    )

    private val listCalls = Collections.synchronizedList(mutableListOf<String>())

    private fun source(
        keys: List<ProviderKey>,
        tier: String,
        shared: String? = null,
        unreadable: Boolean = false,
        used: MutableList<Pair<String, ResolvedKey>> = mutableListOf(),
    ) = OutlawKeySource(
        MemoryKeys(keys),
        sharedGeminiKey = { shared },
        modelList = { k, _ -> listCalls += k.alias; if (unreadable) null else lists[k.provider] },
        tier = { Presets.byId(tier) },
        onResolved = { p, r -> used += p.id to r },
    )

    private fun pick(keys: List<ProviderKey>, tier: String, shared: String? = null, unreadable: Boolean = false): Pair<String, String>? =
        runBlocking { source(keys, tier, shared, unreadable).resolve()?.config?.let { it.keyAlias to it.model } }

    private val gemini = key(ProviderId.GEMINI, "gemini:1")
    private val claude = key(ProviderId.ANTHROPIC, "anthropic:1")
    private val deepseek = key(ProviderId.DEEPSEEK, "deepseek:1")

    @Test fun ecoTakesTheCheapestWorkingModel() {
        assertEquals("gemini:1" to "gemini-2.5-flash-lite", pick(listOf(claude, gemini), "eco"))
        // DeepSeek's chat model costs less than Claude's cheapest one.
        assertEquals("deepseek:1" to "deepseek-chat", pick(listOf(claude, deepseek), "eco"))
    }

    @Test fun normalIsTheFirstWorkingKeyAndItsEverydayModelAsBefore() {
        assertEquals("gemini:1" to "gemini-2.5-flash", pick(listOf(claude, gemini), "normal"))
        assertEquals("only the first key's list is read in Normal", listOf("gemini:1"), listCalls.toList())
    }

    @Test fun maxTakesTheStrongestWorkingModel() {
        assertEquals("anthropic:1" to "claude-opus-4-1-20250805", pick(listOf(gemini, claude, deepseek), "max"))
        assertEquals("gemini:1" to "gemini-2.5-pro", pick(listOf(gemini, deepseek), "max"))
    }

    @Test fun aLevelAKeyCannotServeFallsBackToWhatItHas() {
        // Only DeepSeek: Max is its reasoner, Éco its chat model; nothing is invented.
        assertEquals("deepseek:1" to "deepseek-reasoner", pick(listOf(deepseek), "max"))
        assertEquals("deepseek:1" to "deepseek-chat", pick(listOf(deepseek), "eco"))
        // The list could not be read (4G down): the vendor's default model, the same as Normal.
        assertEquals("gemini:1" to OutlawKeySource.DEFAULT_MODELS.getValue(ProviderId.GEMINI), pick(listOf(gemini), "max", unreadable = true))
    }

    @Test fun aKeyThatDoesNotWorkIsNeverTakenForAStrongerModel() {
        val down = claude.copy(status = KeyStatus.UNREACHABLE)
        assertEquals("gemini:1" to "gemini-2.5-pro", pick(listOf(gemini, down), "max"))
        val dead = claude.copy(status = KeyStatus.INVALID)
        assertEquals("gemini:1" to "gemini-2.5-flash-lite", pick(listOf(gemini, dead), "eco"))
    }

    @Test fun antigravitysSharedGeminiKeyFollowsTheLevel() {
        val alias = OutlawKeySource.SHARED_GEMINI_ALIAS
        assertEquals(alias to "gemini-2.5-flash-lite", pick(emptyList(), "eco", shared = "AIza-x"))
        assertEquals(alias to "gemini-2.5-flash", pick(emptyList(), "normal", shared = "AIza-x"))
        assertEquals(alias to "gemini-2.5-pro", pick(emptyList(), "max", shared = "AIza-x"))
        assertNull(pick(emptyList(), "max"))
    }

    /** Critic SHOULD-5: the shared key carries no vault status, so a quota-spent model is remembered here instead. */
    @Test fun aQuotaSpentSharedModelIsNotTakenAgainUntilItsQuotaCanHaveReset() = runBlocking {
        var now = 1_000L
        fun shared(tier: String) = OutlawKeySource(
            MemoryKeys(emptyList()), sharedGeminiKey = { "AIza-x" }, modelList = { _, _ -> null }, clock = { now }, tier = { Presets.byId(tier) },
        )
        val max = shared("max")
        val alias = OutlawKeySource.SHARED_GEMINI_ALIAS
        assertEquals("gemini-2.5-pro", max.resolve()?.config?.model)
        max.markRefused(alias, ProviderErrorKind.QUOTA)
        assertEquals("Max falls back while pro's quota is spent", "gemini-2.5-flash", max.resolve()?.config?.model)
        max.markRefused(alias, ProviderErrorKind.QUOTA)
        assertEquals("gemini-2.5-flash-lite", max.resolve()?.config?.model)
        max.markRefused(alias, ProviderErrorKind.AUTH)
        assertEquals("an AUTH refusal marks no model", "gemini-2.5-flash-lite", max.resolve()?.config?.model)
        now += OutlawKeySource.QUOTA_RETRY_MS
        assertEquals("tried again once a quota can have reset", "gemini-2.5-pro", max.resolve()?.config?.model)
    }

    @Test fun whatWasReallyTakenIsReportedForThePicker() = runBlocking {
        val used = mutableListOf<Pair<String, ResolvedKey>>()
        source(listOf(gemini, claude), "max", used = used).resolve()
        assertEquals("max", used.single().first)
        assertEquals("claude-opus-4-1-20250805", used.single().second.config.model)
        assertEquals("Max · claude-opus-4-1-20250805", OutlawTierRouting.value("Max", "claude-opus-4-1-20250805"))
        assertEquals("Max", OutlawTierRouting.value("Max", null))
    }

    @Test fun theLevelIsKeptAcrossRestartsAndAnUnknownOneIsNormal() {
        val saved = mutableMapOf<String, String>()
        val prefs = object : OutlawTierState.Prefs {
            override fun read(): String? = saved["tier"]
            override fun write(id: String) { saved["tier"] = id }
        }
        val state = OutlawTierState()
        state.load(prefs)
        assertEquals(Presets.NORMAL, state.tier.value)
        state.set(prefs, Presets.MAX)
        assertEquals("max", saved["tier"])
        val restarted = OutlawTierState().also { it.load(prefs) }
        assertEquals(Presets.MAX, restarted.tier.value)
        saved["tier"] = "turbo"
        assertEquals(Presets.NORMAL, OutlawTierState().also { it.load(prefs) }.tier.value)
    }

    @Test fun thePickerShowsTheModelOnlyWhileItsKeyIsStillThere() {
        val state = OutlawTierState()
        state.record(Presets.MAX, ResolvedKey(ProviderConfig(ProviderId.ANTHROPIC, "claude-opus-4-1", "anthropic:1"), "Claude"))
        assertEquals("claude-opus-4-1", state.modelFor(Presets.MAX, setOf("anthropic:1")))
        assertNull("the key was removed: no stale model", state.modelFor(Presets.MAX, setOf("gemini:1")))
        assertNull("nothing taken yet in Éco", state.modelFor(Presets.ECO, setOf("anthropic:1")))
    }

    // ── The run itself: the model the provider is called with is the level's. ──

    private class Port : ApprovalPort {
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict = ApprovalVerdict.Allowed(AllowSource.CARD_TAP)
    }

    private fun factory(keys: OutlawKeySource, seen: MutableList<ProviderConfig>) = OutlawNativeRunFactory(
        keys = keys,
        profiles = profiles,
        toolNamesFor = profiles::toolNamesFor,
        modes = { ProjectApprovalMode.DEMANDER },
        approvals = { Port() },
        workspace = { id, slug -> if (id == "p1") project to "/workspace/$slug" else null },
        exec = HostLinuxExec(File(tmp, "home").apply { mkdirs() }),
        stateDir = File(tmp, "state"),
        git = HostGit(),
        providerFor = { config, _, _ ->
            seen += config
            FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(ProviderErrorKind.QUOTA, "quota"))), config)
        },
        web = false,
    )

    private suspend fun runOnce(scope: CoroutineScope, f: NativeRunFactory) {
        val bridge = OutlawRuntimeBridge(scope = scope, factory = f, answers = { _, _ -> true }, newRunId = { "run-1" })
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(Unit) }
        }
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), "salut", emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        withTimeout(10_000) { done.await() }
        collector.cancel()
    }

    @Test fun aRunInMaxCallsTheStrongModelAndInEcoTheCheapOne() = runBlocking {
        val seenMax = mutableListOf<ProviderConfig>()
        runOnce(this, factory(source(listOf(gemini, claude), "max"), seenMax))
        assertEquals("anthropic:1", seenMax.first().keyAlias)
        assertEquals("claude-opus-4-1-20250805", seenMax.first().model)
        val seenEco = mutableListOf<ProviderConfig>()
        runOnce(this, factory(source(listOf(claude, gemini), "eco"), seenEco))
        assertEquals("gemini:1", seenEco.first().keyAlias)
        assertEquals("gemini-2.5-flash-lite", seenEco.first().model)
    }
}
