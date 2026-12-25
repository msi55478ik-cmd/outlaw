package com.jarves.mh.outlaw.agent

import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.outlaw.context.HostGit
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.FakeTransport
import com.jarves.mh.outlaw.provider.HttpModelProvider
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ModelProvider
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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane H1b4 (RV-H1b2): a run-time AUTH never bricks the person's key — no mark when the phone could not read its own
 * secret (MUST 1a), INVALID only when a fresh check confirms the provider rejects the key (MUST 1b), and refused keys
 * say « Clé refusée », not « Aucune clé » (MUST 1d). « Revérifier » (MUST 1c) is in OutlawKeysCardTest. SHOULD 1
 * (only a successful build is cached) and SHOULD 3 (a timeless NO_QUOTA decays) are here; SHOULD 2 is in
 * VaultProviderKeyStoreTest.
 */
class H1b4FixesTest {
    private val tmp: File = Files.createTempDirectory("h1b4").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }
    private val profiles = OutlawProfiles.fromDir(promptDir)
    @After fun tearDown() { tmp.deleteRecursively() }

    private class MemoryKeys(
        initial: List<ProviderKey>,
        /** null = the phone cannot read the secret (Keystore hiccup, device locked). */
        var secretValue: String? = "k",
        private val checkResult: KeyStatus = KeyStatus.OK,
    ) : ProviderKeyStore {
        private val state = MutableStateFlow(initial)
        override val keys: StateFlow<List<ProviderKey>> = state
        val marks = Collections.synchronizedList(mutableListOf<Pair<String, KeyStatus>>())
        val checks = Collections.synchronizedList(mutableListOf<String>())
        override suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String): String = error("not used")
        override suspend fun secret(alias: String): CharArray? = secretValue?.toCharArray()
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
        fun status(alias: String) = state.value.first { it.alias == alias }.status
    }

    private fun key(provider: ProviderId, alias: String, status: KeyStatus, checkedAt: Long? = null) =
        ProviderKey(alias, provider, provider.stableId, "1234", provider.defaultBaseUrl, status, checkedAt)

    private class Port : ApprovalPort {
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict = ApprovalVerdict.Allowed(AllowSource.CARD_TAP)
    }

    private fun factory(
        keys: OutlawKeySource,
        provider: (ProviderConfig, suspend (String) -> CharArray?, (String?) -> Map<String, String>) -> ModelProvider,
        seen: MutableList<ProviderConfig> = mutableListOf(),
    ) = OutlawNativeRunFactory(
        keys = keys,
        profiles = profiles,
        toolNamesFor = profiles::toolNamesFor,
        modes = { com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER },
        approvals = { Port() },
        workspace = { id, slug -> if (id == "p1") project to "/workspace/$slug" else null },
        exec = HostLinuxExec(File(tmp, "home").apply { mkdirs() }),
        stateDir = File(tmp, "state"),
        git = HostGit(),
        providerFor = { config, secret, names -> seen += config; provider(config, secret, names) },
        web = false,
    )

    private fun failing(kind: ProviderErrorKind, msg: String): (ProviderConfig, suspend (String) -> CharArray?, (String?) -> Map<String, String>) -> ModelProvider =
        { config, _, _ -> FakeProvider(listOf(FakeProvider.turn().fail(ProviderError(kind, msg))), config) }

    private suspend fun runThrough(scope: CoroutineScope, f: NativeRunFactory): List<RuntimeEvent> {
        val bridge = OutlawRuntimeBridge(scope = scope, factory = f, answers = { _, _ -> true }, newRunId = { "run-1" })
        val got = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { got += it; if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(Unit) }
        }
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), "salut", emptyList(), ProviderProfile(ProviderKind.ANTHROPIC))
        withTimeout(10_000) { done.await() }
        collector.cancel()
        return got.toList()
    }

    // MUST 1a — the secret could not be read on the phone: the run fails, the key is NOT marked, NOT even checked.
    @Test fun anUnreadableSecretFailsTheRunButNeverMarksTheKey() = runBlocking {
        val store = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.OK)), secretValue = null, checkResult = KeyStatus.INVALID)
        val keys = OutlawKeySource(store, confirmScope = this)
        // the real provider client: its local « aucune clé enregistrée » AUTH, no network (the transport answers nothing)
        val events = runThrough(this, factory(keys, { config, secret, names -> HttpModelProvider(config, secret, transport = FakeTransport(), toolNamesFor = names) }))
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals(StopReason.AUTH, failed.kind)
        keys.awaitConfirmations()
        assertTrue("no check", store.checks.isEmpty())
        assertTrue("no mark", store.marks.isEmpty())
        assertEquals("key status unchanged", KeyStatus.OK, store.status("gemini:1"))
        // even without the run's flag: a secret unreadable now is never confirmed into INVALID
        keys.markRefused("gemini:1", ProviderErrorKind.AUTH)
        keys.awaitConfirmations()
        assertTrue(store.checks.isEmpty())
        assertEquals(KeyStatus.OK, store.status("gemini:1"))
    }

    // MUST 1b — an AUTH whose fresh check says the key works (captive portal, region, …) leaves it OK and in use.
    @Test fun anAuthRefusalThatTheCheckDoesNotConfirmKeepsTheKey() = runBlocking {
        val store = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.OK)), checkResult = KeyStatus.OK)
        val keys = OutlawKeySource(store, confirmScope = this)
        val seen = mutableListOf<ProviderConfig>()
        val first = runThrough(this, factory(keys, failing(ProviderErrorKind.AUTH, "HTTP 401"), seen))
        assertEquals(StopReason.AUTH, (first.last() as RuntimeEvent.SessionFailed).kind)
        keys.awaitConfirmations()
        assertEquals("confirmed with one check of that key", listOf("gemini:1"), store.checks.toList())
        assertEquals(KeyStatus.OK, store.status("gemini:1"))
        assertTrue(store.marks.isEmpty())
        assertEquals("the key is still used", "gemini:1", keys.resolve()!!.config.keyAlias)

        // and a check that fails on the network never ends as INVALID either
        val offline = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:2", KeyStatus.OK)), checkResult = KeyStatus.UNREACHABLE)
        val k2 = OutlawKeySource(offline, confirmScope = this)
        runThrough(this, factory(k2, failing(ProviderErrorKind.AUTH, "HTTP 403")))
        k2.awaitConfirmations()
        assertEquals(KeyStatus.UNREACHABLE, offline.status("gemini:2"))
        assertEquals("an unreachable key is still tried", "gemini:2", k2.resolve()!!.config.keyAlias)
    }

    // MUST 1d — every key refused: the refused-key text with the keys action (AUTH), never « Aucune clé ».
    @Test fun whenEveryStoredKeyIsRefusedTheRunSaysSoNotNoKey() = runBlocking {
        val store = MemoryKeys(listOf(key(ProviderId.GEMINI, "gemini:1", KeyStatus.INVALID)))
        val keys = OutlawKeySource(store, confirmScope = this)
        assertTrue(keys.allRefused())
        val events = runThrough(this, factory(keys, { _, _, _ -> error("no run with a refused key") }))
        val failed = events.last() as RuntimeEvent.SessionFailed
        assertEquals("the card offers the keys action", StopReason.AUTH, failed.kind)
        assertEquals(OutlawEngineTexts().refusedKey, failed.reason)
        assertFalse(failed.reason.contains("Aucune clé"))
        assertTrue(failed.reason.contains("Clé refusée"))
        // no key at all still says « Aucune clé »; a shared Antigravity Gemini key means a run, not a refusal
        assertFalse(OutlawKeySource(MemoryKeys(emptyList())).allRefused())
        val shared = OutlawKeySource(store, sharedGeminiKey = { "AIza-agy" })
        assertFalse(shared.allRefused())
        assertNotNull(shared.resolve())
    }

    // SHOULD 3 — a NO_QUOTA mark with no time (legacy metadata) decays like any other.
    @Test fun aNoQuotaMarkWithoutATimeIsTreatedAsOld() = runBlocking {
        val keys = OutlawKeySource(
            MemoryKeys(listOf(key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.UNCHECKED), key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA, checkedAt = null))),
            clock = { 10_000L },
        )
        assertEquals("ranks with UNCHECKED keys, Gemini first inside the class", "gemini:1", keys.resolve()!!.config.keyAlias)
        val fresh = OutlawKeySource(
            MemoryKeys(listOf(key(ProviderId.DEEPSEEK, "deepseek:1", KeyStatus.UNCHECKED), key(ProviderId.GEMINI, "gemini:1", KeyStatus.NO_QUOTA, checkedAt = 9_000L))),
            clock = { 10_000L },
        )
        assertEquals("a fresh NO_QUOTA mark still ranks last", "deepseek:1", fresh.resolve()!!.config.keyAlias)
    }

    // SHOULD 1 — a failed build is tried again; a successful one is built once, even under concurrent callers.
    @Test fun onlyASuccessfulBuildIsKept() = runBlocking {
        val builds = AtomicInteger()
        val lazy = SuccessLazy(Dispatchers.IO) {
            if (builds.incrementAndGet() == 1) throw IllegalStateException("keystore hiccup")
            Any()
        }
        assertTrue(runCatching { lazy.get() }.exceptionOrNull() is IllegalStateException)
        val all = (1..8).map { async(Dispatchers.IO) { lazy.get() } }.awaitAll()
        assertEquals("one failed + one successful build", 2, builds.get())
        all.forEach { assertSame(all.first(), it) }
        assertSame(all.first(), lazy.get())
    }
}
