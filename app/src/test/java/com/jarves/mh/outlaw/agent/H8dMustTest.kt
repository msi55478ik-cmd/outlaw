package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.harness.ContextSummary
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.context.HostGit
import com.jarves.mh.outlaw.context.OutlawContextManager
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.UsageTotals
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
import com.jarves.mh.outlaw.ux.BudgetCaps
import com.jarves.mh.outlaw.ux.BudgetGuard
import com.jarves.mh.outlaw.ux.OutlawUx
import com.jarves.mh.tools.impl.HostLinuxExec
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RV-H8b MUSTs through the production [OutlawNativeRunFactory] + [OutlawRuntimeBridge] (fake provider, no network):
 *  - MUST 2: a budget park (the person's own cap) never marks the person's healthy key NO_QUOTA, is never typed as the
 *    provider's QUOTA, keeps « Budget atteint · continuer ? » in its end, and « Continuer » resumes on the SAME key.
 *  - MUST 1: after /compact the next native turn starts at the chat's summary; the folded turns are not sent again.
 * Old-API only, so it also runs against f813f9d's main sources (where both fail).
 */
class H8dMustTest {
    private val tmp: File = Files.createTempDirectory("h8d").toFile()
    private val project: File = File(tmp, "proj").apply { mkdirs() }
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }
    private val profiles = OutlawProfiles.fromDir(promptDir)
    @After fun tearDown() { tmp.deleteRecursively() }

    /** A key store that really records what the app writes about a key (status + time), as the vault store does. */
    private class RecordingKeys(initial: List<ProviderKey>) : ProviderKeyStore {
        private val state = MutableStateFlow(initial)
        override val keys: StateFlow<List<ProviderKey>> = state
        val marks = Collections.synchronizedList(mutableListOf<Pair<String, KeyStatus>>())
        override suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String): String = error("not used")
        override suspend fun secret(alias: String): CharArray? = "secret-$alias".toCharArray()
        override suspend fun check(alias: String): KeyStatus = KeyStatus.OK
        override suspend fun remove(alias: String) = Unit
        override suspend fun markStatus(alias: String, status: KeyStatus) {
            marks += alias to status
            state.update { all -> all.map { if (it.alias == alias) it.copy(status = status, checkedAtMillis = System.currentTimeMillis()) else it } }
        }
    }

    private fun key(provider: ProviderId, alias: String) = ProviderKey(alias, provider, provider.stableId, "1234", provider.defaultBaseUrl, KeyStatus.OK)

    private object Allow : ApprovalPort {
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict = ApprovalVerdict.Allowed(AllowSource.CARD_TAP)
    }

    private fun factory(keys: OutlawKeySource, ux: OutlawUx?, seen: MutableList<ProviderConfig>, requests: MutableList<ModelRequest>) = OutlawNativeRunFactory(
        keys = keys,
        profiles = profiles,
        toolNamesFor = profiles::toolNamesFor,
        modes = { ProjectApprovalMode.DEMANDER },
        approvals = { Allow },
        workspace = { id, slug -> if (id == "p1") project to "/workspace/$slug" else null },
        exec = HostLinuxExec(File(tmp, "home").apply { mkdirs() }),
        stateDir = File(tmp, "state"),
        git = HostGit(),
        providerFor = { config, _, _ ->
            seen += config
            val p = FakeProvider(listOf(FakeProvider.turn().text("C'est fait.").finish(FinishReason.END_TURN)), config)
            object : com.jarves.mh.outlaw.provider.ModelProvider by p {
                override fun stream(request: ModelRequest) = p.stream(request).also { requests += request }
            }
        },
        web = false,
        ux = ux,
    )

    private suspend fun runThrough(scope: CoroutineScope, f: NativeRunFactory, prompt: String, history: List<ChatMessage> = emptyList()): List<RuntimeEvent> {
        val bridge = OutlawRuntimeBridge(scope = scope, factory = f, answers = { _, _ -> true })
        val got = Collections.synchronizedList(mutableListOf<RuntimeEvent>())
        val done = CompletableDeferred<Unit>()
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.events.collect { got += it; if (it is RuntimeEvent.SessionCompleted || it is RuntimeEvent.SessionFailed) done.complete(Unit) }
        }
        bridge.startSession("p1", "proj", ProjectKind.entries.first(), prompt, history, ProviderProfile(ProviderKind.ANTHROPIC))
        withTimeout(15_000) { done.await() }
        collector.cancel()
        return got.toList()
    }

    @Test fun aBudgetParkNeverMarksTheKeyAndContinueResumesOnTheSameKey() = runBlocking {
        val store = RecordingKeys(listOf(key(ProviderId.GEMINI, "gemini:1"), key(ProviderId.DEEPSEEK, "deepseek:1")))
        val keys = OutlawKeySource(store, modelList = { k, _ -> if (k.provider == ProviderId.GEMINI) listOf("gemini-2.5-flash") else listOf("deepseek-chat") })
        val guard = BudgetGuard(caps = { BudgetCaps(maxTokens = 1_000) })
        guard.record("p1", "gemini-2.5-flash", usage = UsageTotals(inputTokens = 1_500)) // the project is already over its cap
        val seen = mutableListOf<ProviderConfig>()
        val requests = mutableListOf<ModelRequest>()
        val f = factory(keys, OutlawUx(File(tmp, "ux"), budget = guard), seen, requests)

        val parked = runThrough(this, f, "écris a.txt").last() as RuntimeEvent.SessionFailed
        assertEquals("gemini:1", seen.single().keyAlias)
        assertTrue("the guard parks before any network call", requests.isEmpty())
        assertTrue("the person's healthy key is never marked by their own budget: ${store.marks}", store.marks.isEmpty())
        assertEquals(KeyStatus.OK, store.keys.value.first { it.alias == "gemini:1" }.status)
        assertTrue("the end keeps « Budget atteint · continuer ? »: ${parked.reason}", BudgetGuard.PARK_TEXT in parked.reason)
        assertNotEquals("never typed as the provider's quota", StopReason.QUOTA, parked.kind)

        guard.continueOnce("p1") // « Continuer »
        val resumed = runThrough(this, f, "Continue")
        assertTrue(resumed.last() is RuntimeEvent.SessionCompleted)
        assertEquals("« Continuer » resumes on the same key", "gemini:1", seen.last().keyAlias)
        assertTrue(store.marks.isEmpty())
    }

    @Test fun theNextNativeTurnStartsAtTheChatSummary() = runBlocking {
        val store = RecordingKeys(listOf(key(ProviderId.GEMINI, "gemini:1")))
        val keys = OutlawKeySource(store, modelList = { _, _ -> listOf("gemini-2.5-flash") })
        val seen = mutableListOf<ProviderConfig>()
        val requests = mutableListOf<ModelRequest>()
        val f = factory(keys, null, seen, requests)
        val history = listOf(
            ChatMessage(fromUser = true, text = "Crée la page panier avec trois colonnes"),
            ChatMessage(fromUser = false, text = "Voilà la page panier, trois colonnes."),
            ChatMessage(fromUser = false, text = "## Objectif\nPage panier faite (3 colonnes).", contextSummary = ContextSummary(null, 1, 7L)),
            ChatMessage(fromUser = true, text = "ajoute un bouton payer"),
        )
        val events = runThrough(this, f, "ajoute un bouton payer", history)
        assertTrue(events.last() is RuntimeEvent.SessionCompleted)
        val sent = requests.first().messages.joinToString("\n") { it.toString() }
        assertTrue("the summary leads the history: $sent", sent.contains(OutlawContextManager.SUMMARY_HEADER) && sent.contains("Page panier faite (3 colonnes)."))
        assertFalse("the folded turns are not sent again: $sent", sent.contains("Crée la page panier avec trois colonnes"))
        assertTrue(sent.contains("ajoute un bouton payer"))
    }
}
