package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.context.GitExec
import com.jarves.mh.outlaw.context.OutlawContextManager
import com.jarves.mh.outlaw.context.OutlawMemoryFile
import com.jarves.mh.outlaw.context.ProjectMapBuilder
import com.jarves.mh.outlaw.context.ProviderSummarizer
import com.jarves.mh.outlaw.context.ShadowGitCheckpointer
import com.jarves.mh.outlaw.context.TokenEstimate
import com.jarves.mh.outlaw.context.Vaccins
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.HttpModelProvider
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ModelListResult
import com.jarves.mh.outlaw.provider.ModelProfiles
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ModelTier
import com.jarves.mh.outlaw.provider.OutlawTierRouting
import com.jarves.mh.outlaw.provider.Preset
import com.jarves.mh.outlaw.provider.Presets
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.outlaw.provider.ProviderKeyStore
import com.jarves.mh.outlaw.provider.ProviderModels
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.DefaultTools
import com.jarves.mh.outlaw.tool.EscalationGate
import com.jarves.mh.outlaw.tool.ProcessLedger
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.OnDemandToolRegistry
import com.jarves.mh.outlaw.tool.RuleGuardedTool
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The key a native run uses: which vendor/endpoint/model, and how to read the secret for exactly one request. */
data class ResolvedKey(val config: ProviderConfig, val label: String)

/**
 * Which stored key the « Outlaw » engine uses (NATIVE_HARNESS §7.2, lane H1b): a working key first, Gemini first among equals:
 *  1. the « Clés & moteurs » store (H2 [ProviderKeyStore]): ranked by what the app knows of each key FIRST — OK, then
 *     UNCHECKED, then UNREACHABLE, then NO_QUOTA; INVALID never (RV-H1b MUST 1: an exhausted Gemini key never pins the
 *     run while another vendor's key works) — and by [ProviderId] order inside a class (Gemini, DeepSeek,
 *     OpenAI-compatible, Anthropic, OpenAI, OpenRouter). A NO_QUOTA mark older than [QUOTA_RETRY_MS] ranks as UNCHECKED
 *     again (free-tier quotas reset). A run the provider refuses records it ([markRefused]: QUOTA → NO_QUOTA; AUTH only
 *     through a fresh [ProviderKeyStore.check] that confirms the key itself is rejected — RV-H1b2 MUST 1), so the next run
 *     skips or demotes that key;
 *  2. the Gemini key saved for Antigravity's key mode (one Gemini key serves both engines, §7.2);
 *  3. nothing → null (the factory turns that into the typed « clé manquante » failure; there is no mock path).
 * Secrets are only read through [secret] for one request (the array is wiped by the provider client).
 */
class OutlawKeySource(
    private val store: ProviderKeyStore,
    /** Antigravity's key-mode Gemini key (vault [com.jarves.mh.runtime.AgyKeyMode.VAULT_ID]); null when none. */
    private val sharedGeminiKey: () -> String? = { null },
    /** Model ids per key, for the default model (one cheap list call per key and process, never per run). */
    private val modelList: suspend (ProviderKey, CharArray) -> List<String>? = { _, _ -> null },
    private val clock: () -> Long = System::currentTimeMillis,
    /** Where an AUTH refusal is confirmed (one models-list call), apart from the run so its end card is never held. */
    private val confirmScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** F8: the person's « Éco / Normal / Max », read at each resolve ([OutlawTierRouting]). */
    private val tier: () -> Preset = { Presets.NORMAL },
    /** F8: what a resolve really took under which level (the picker's live value). */
    private val onResolved: (Preset, ResolvedKey) -> Unit = { _, _ -> },
) {
    /** Model ids per key alias, read once per key and process (a list that could not be read is not kept). */
    private val lists = ConcurrentHashMap<String, List<String>>()
    private val confirming = ConcurrentHashMap<String, Job>()
    /** Critic SHOULD-5: when each model of Antigravity's shared key last answered QUOTA (that key has no vault status). */
    private val sharedQuotaAt = ConcurrentHashMap<String, Long>()
    @Volatile private var lastSharedModel: String? = null

    fun hasAnyKey(): Boolean = usable().isNotEmpty() || !sharedGeminiKey().isNullOrBlank()

    /**
     * Every stored key is marked refused and nothing else can serve a run (RV-H1b2 MUST 1d): the run says the key was
     * refused (« revérifie ou remplace-la »), never « aucune clé » — the person has a key, it is just not usable now.
     */
    fun allRefused(): Boolean {
        val all = store.keys.value
        return all.isNotEmpty() && all.all { it.status == KeyStatus.INVALID } && sharedGeminiKey().isNullOrBlank()
    }

    private fun usable(): List<ProviderKey> = ordered(store.keys.value, clock())

    /**
     * The provider refused [alias] during a real run. QUOTA → NO_QUOTA (ranked after every working key, decays after
     * [QUOTA_RETRY_MS]). AUTH is NOT written blindly (RV-H1b2 MUST 1): a run-time AUTH can be the phone's own (the secret
     * could not be read: [secretUnreadable], or it is unreadable now) or the network's (a captive portal's 401, a region
     * or org 403, an API not enabled). So the key is checked again with the same one models-list call the paste uses
     * ([ProviderKeyStore.check], which writes what it finds): INVALID only when the provider says the key itself is
     * rejected; a network or unreadable result leaves no INVALID mark. The check runs on [confirmScope], never holding
     * the run's end. Other failures say nothing about the key.
     */
    suspend fun markRefused(alias: String, error: ProviderErrorKind?, secretUnreadable: Boolean = false, model: String? = null) {
        if (alias == SHARED_GEMINI_ALIAS) {
            // Antigravity's own vault entry carries no status: its spent model is remembered here, in memory.
            if (error == ProviderErrorKind.QUOTA) (model ?: lastSharedModel)?.let { sharedQuotaAt[it] = clock() }
            return
        }
        when (error) {
            ProviderErrorKind.QUOTA -> store.markStatus(alias, KeyStatus.NO_QUOTA)
            ProviderErrorKind.AUTH -> {
                if (secretUnreadable) return // the phone could not read its own key: not the provider's answer
                if (confirming[alias]?.isActive == true) return
                val job = confirmScope.launch(start = CoroutineStart.LAZY) {
                    try {
                        val s = store.secret(alias)?.takeIf { it.isNotEmpty() } ?: return@launch
                        s.fill('\u0000')
                        store.check(alias)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // a check that cannot run leaves the key as it was
                    }
                }
                confirming[alias] = job
                job.invokeOnCompletion { confirming.remove(alias, job) }
                job.start()
            }
            else -> return
        }
    }

    /** Waits for the AUTH confirmations started so far (tests; the app never waits on them). */
    suspend fun awaitConfirmations() {
        confirming.values.toList().forEach { it.join() }
    }

    suspend fun resolve(): ResolvedKey? {
        val preset = tier()
        val now = clock()
        val ranked = ordered(store.keys.value, now) // F4: one clock for the order and the tie test
        val resolved = if (ranked.isNotEmpty()) {
            // Normal reads only the first key (as before F8); Éco / Max weigh every key as good as the first one.
            val pool = if (preset.tier == ModelTier.DEFAULT) ranked.take(1) else ranked.takeWhile { rank(it, now) == rank(ranked.first(), now) }
            val pick = OutlawTierRouting.pick(preset.tier, pool.map { OutlawTierRouting.Candidate(it, modelIds(it)) }) { p -> DEFAULT_MODELS.getValue(p) }
                ?: return null
            ResolvedKey(ProviderConfig(pick.key.provider, pick.model, pick.key.alias, pick.key.baseUrl), pick.key.label)
        } else if (!sharedGeminiKey().isNullOrBlank()) {
            val model = sharedModel(preset.tier).also { lastSharedModel = it }
            ResolvedKey(ProviderConfig(ProviderId.GEMINI, model, SHARED_GEMINI_ALIAS), "Gemini")
        } else {
            null
        }
        // F4 (audit C #13): the picker's live value is the model this run really took (alias → model).
        resolved?.let { OutlawModelInUse.record(it.config.keyAlias, it.config.model) }
        resolved?.let { runCatching { onResolved(preset, it) } }
        return resolved
    }

    /**
     * The shared key's model for [tier]; a model whose quota is spent (and cannot have reset yet) gives way to the next
     * one down (Max: pro → flash → flash-lite; Éco: flash-lite → flash). When all are spent the level's own is kept.
     */
    private fun sharedModel(tier: ModelTier): String {
        val m = OutlawTierRouting.SHARED_GEMINI_MODELS
        val order = when (tier) {
            ModelTier.STRONG -> listOf(ModelTier.STRONG, ModelTier.DEFAULT, ModelTier.CHEAP)
            ModelTier.CHEAP -> listOf(ModelTier.CHEAP, ModelTier.DEFAULT)
            else -> listOf(tier)
        }.mapNotNull { m[it] }
        val now = clock()
        return order.firstOrNull { id -> sharedQuotaAt[id]?.let { now - it >= QUOTA_RETRY_MS } ?: true } ?: m.getValue(tier)
    }

    /** The secret for [alias] ([ProviderConfig.keyAlias]); a fresh array the caller wipes. */
    suspend fun secret(alias: String): CharArray? =
        if (alias == SHARED_GEMINI_ALIAS) sharedGeminiKey()?.takeIf { it.isNotBlank() }?.toCharArray() else store.secret(alias)

    private suspend fun modelIds(key: ProviderKey): List<String>? {
        lists[key.alias]?.let { return it }
        val secret = store.secret(key.alias) ?: return null
        val ids = try {
            modelList(key, secret)
        } finally {
            secret.fill('\u0000')
        } ?: return null
        lists[key.alias] = ids
        return ids
    }

    companion object {
        const val SHARED_GEMINI_ALIAS = "gemini:agy-key-mode"

        /** The keys in the order a run tries them ([resolve] takes the first): the picker shows the same one. */
        fun ordered(keys: List<ProviderKey>, now: Long): List<ProviderKey> = keys
            .filter { it.status != KeyStatus.INVALID }
            .sortedWith(compareBy<ProviderKey>({ rank(it, now) }, { it.provider.ordinal }))

        private fun rank(key: ProviderKey, now: Long): Int = when (key.status) {
            KeyStatus.OK -> 0
            KeyStatus.UNCHECKED -> 1
            KeyStatus.UNREACHABLE -> 2
            // A NO_QUOTA mark with no time (legacy metadata) counts as old: it decays like the others (RV-H1b2 SHOULD 3).
            KeyStatus.NO_QUOTA -> if (key.checkedAtMillis == null || now - key.checkedAtMillis >= QUOTA_RETRY_MS) 1 else 3
            KeyStatus.INVALID -> 4
        }

        /** After this long a NO_QUOTA key is tried again like an unchecked one (free-tier quotas reset daily). */
        const val QUOTA_RETRY_MS: Long = 6 * 60 * 60 * 1000L

        /** Used only when the key's model list could not be read (4G down): a model every key of that vendor serves. */
        val DEFAULT_MODELS: Map<ProviderId, String> = mapOf(
            ProviderId.GEMINI to "gemini-2.5-flash",
            ProviderId.DEEPSEEK to "deepseek-chat",
            ProviderId.OPENAI_COMPATIBLE to "default",
            ProviderId.ANTHROPIC to "claude-sonnet-4-5",
            ProviderId.OPENAI to "gpt-5",
            ProviderId.OPENROUTER to "openrouter/auto",
            ProviderId.META to com.jarves.mh.outlaw.provider.MetaModels.DEFAULT,
        )

        /** The model list through H2's [ProviderModels] (one GET), off the main thread. */
        fun listWith(models: ProviderModels): suspend (ProviderKey, CharArray) -> List<String>? = { key, secret ->
            withContext(Dispatchers.IO) {
                when (val r = models.list(key.provider, key.baseUrl, String(secret))) {
                    is ModelListResult.Ok -> r.models.map { it.id }.takeIf { it.isNotEmpty() }
                    is ModelListResult.Failed -> null
                }
            }
        }
    }
}

/** Person-facing sentences of the factory (from the app's string resources; plain French in tests). */
data class OutlawEngineTexts(
    val noKey: String = "Aucune clé API pour le moteur Outlaw : ajoute une clé (Gemini, DeepSeek, Anthropic, OpenAI ou OpenRouter) dans Réglages › Moteurs › Outlaw.",
    /** Every stored key is marked refused (RV-H1b2 MUST 1d): the person has a key, it was refused — re-check or replace it. */
    val refusedKey: String = "Clé refusée par le fournisseur : revérifie-la ou remplace-la dans Réglages › Moteurs › Outlaw.",
    val noApprovals: String = "Les approbations ne sont pas prêtes (Linux pas encore installé) : le moteur Outlaw ne démarre pas sans elles.",
    val noWorkspace: String = "Le dossier du projet est introuvable.",
)

/**
 * The production [NativeRunFactory] (lane H1b; NATIVE_HARNESS §4, §5, §7, §8, §10): one real native run per turn with
 *  - the person's stored key ([OutlawKeySource]: working keys first, Gemini first among equals) and H2's [HttpModelProvider] + model-native profile;
 *  - H3's [DefaultTools] (every tool wrapped by the project's rules), cleared by [ToolGate] over the « Demander » broker
 *    port ([approvals]; null = the broker is not up → the run does not start: no broker, no run, never an allow);
 *  - H5's context engine: [OutlawContextManager] (stable prefix, OUTLAW.md, project map, vaccins, compaction with a model
 *    summary), [ShadowGitCheckpointer] before every write/command, and « Vaccins » learned from repeated tool errors.
 * No mock path: a missing key, broker or folder is a typed [NativeRunUnavailable] the chat shows as a failure card.
 */
class OutlawNativeRunFactory(
    private val keys: OutlawKeySource,
    private val profiles: ModelProfiles,
    /** Neutral → wire tool names for a shaped request's profile id (H2 OutlawProfiles.toolNamesFor). */
    private val toolNamesFor: (String?) -> Map<String, String>,
    private val modes: ApprovalModeSource,
    private val approvals: suspend () -> ApprovalPort?,
    /** Host folder + guest path of a project; null when the project is unknown. */
    private val workspace: (projectId: String, projectSlug: String) -> Pair<File, String>?,
    private val exec: LinuxExec,
    private val ledger: ProcessLedger? = null,
    /** App-private state: shadow checkpoint repos, vaccin counters, the global OUTLAW.md (never inside a project). */
    private val stateDir: File,
    private val git: GitExec,
    private val texts: OutlawEngineTexts = OutlawEngineTexts(),
    private val limits: LoopLimits = LoopLimits(),
    /** Null (production): the window of the run's model (RV-H1b SHOULD 8, [ContextWindows]). */
    private val budget: ContextBudget? = null,
    private val estimator: TokenEstimate = TokenEstimate(),
    private val providerFor: (ProviderConfig, suspend (String) -> CharArray?, (String?) -> Map<String, String>) -> ModelProvider =
        { config, secret, names -> HttpModelProvider(config, secret, toolNamesFor = names) },
    private val web: Boolean = true,
    /** The run's start mode (the person's one-turn pick applied); the loop only ever makes it stricter. */
    private val startModeFor: (projectId: String) -> com.jarves.mh.hooks.ProjectApprovalMode = modes::modeFor,
    /**
     * Lane W1: H4's kit, the harness, `ask_user`, H7's dev tools, live output (see [NativeHarnessParts]). Production
     * (OutlawEngineWiring) always passes them; null = H1b's bare loop (unit tests of the key/tool plumbing only).
     */
    private val parts: NativeHarnessParts? = null,
    /** Lane H8: todo, per-hunk review, repo hooks/skills, budget, !cmd, /commands, @mentions, recap, suggestions. */
    private val ux: com.jarves.mh.outlaw.ux.OutlawUx? = null,
    /** Lane MX: the project's MCP servers as tools (NativeMcpPool); null = none. McpTool is EXEC/NETWORK: it asks. */
    private val mcp: (suspend (ToolContext, ApprovalPort, () -> ProjectApprovalMode) -> List<Tool>)? = null,
    /** Lane HM1: the Hermes Agent features ported natively (null = off, e.g. in tests). */
    private val hermes: com.jarves.mh.outlaw.hermes.HermesKit? = null,
    /** Atelier level 1: loop settings, prompt overrides and `outlaw_config`, read at run start (null = shipped behaviour). */
    private val atelier: com.jarves.mh.atelier.AtelierRunConfig? = null,
) : NativeRunFactory {
    private val vaccins = Vaccins(countsRoot = File(stateDir, "vaccins"))
    /** v24: Microsoft TokenEconomizer's per-project state (app files, never the repository). */
    private val economizer = com.jarves.mh.outlaw.economy.TokenEconomizer(File(stateDir, "economy"))
    private val checkpointer = ShadowGitCheckpointer(File(stateDir, "shadow"), git)
    /** H6b HA 45: the per-project dependency snapshots (the Application's, else this factory's own). */
    private val env: com.jarves.mh.outlaw.run.EnvSnapshot by lazy { com.jarves.mh.outlaw.run.Autonomy.env ?: com.jarves.mh.outlaw.run.EnvSnapshot(File(stateDir, "envsnap")) }
    private val memory = OutlawMemoryFile(globalFile = File(stateDir, "OUTLAW.md"))
    private val map = ProjectMapBuilder()

    /**
     * The kit's gate: the person's broker as it is NOW (no broker = refused, never allowed). The run's own loop keeps
     * its per-run ToolGate over the port it was started with; both end at the same broker files.
     */
    private val kitGate = ToolGate(ApprovalPort { ask -> approvals()?.ask(ask) ?: ApprovalVerdict.Refused(RefusalReason.ERROR, "no approval broker") }, latchRefusals = false)
    private val rules: (ToolContext) -> PermissionRules = { PermissionRules.load(it.hostWorkspace) }
    @Volatile private var kit: H4Kit? = null
    @Volatile private var kitControls: RunControls? = null
    private val recent = object : LinkedHashMap<String, ToolContext>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ToolContext>?): Boolean = size > 32
    }

    /**
     * ONE app-scoped H4Kit (sub-agent hub, evidence, best points) per RunControls — the bridge owns one. The critic
     * reads the run's diff from [checkpointer] itself (RV-H4c SHOULD 6: a wrapper would silently lose the shadow diff).
     */
    internal fun kitFor(controls: RunControls, parts: NativeHarnessParts): H4Kit = synchronized(this) {
        kit?.takeIf { kitControls === controls } ?: H4Kit(
            exec = exec,
            gate = kitGate,
            modes = modes,
            childLoops = childLoops(controls),
            checkpointer = checkpointer,
            controls = controls,
            harness = parts.harness,
            proposals = parts.proposals,
            criticProvider = parts.criticProvider,
            useCritic = parts.useCritic,
            guardian = parts.guardian,
            askUser = parts.askUser?.let { NativeAskUserTool(it) },
            requestSecret = parts.secretRequester?.let { com.jarves.mh.outlaw.tool.builtin.RequestSecretTool(it) },
            rules = rules,
        ).also { kit = it; kitControls = controls }
    }

    /**
     * Sub-agents: a child OutlawAgentLoop with the SAME gate and modes, its own H5 context over ITS tools wrapped by the
     * kit (RV-H4c SHOULD 1: the rules block names only the child's tools), the parent's RunControls (a soft stop of
     * the parent stops the child).
     */
    private fun childLoops(controls: RunControls): ChildLoopFactory = ChildLoopFactory { _, childTools, config ->
        val profile = profiles.profileFor(config)
        val model = providerFor(config, { a -> keys.secret(a) }, toolNamesFor)
        val inner = contextFor(model, config, profile.systemPrompt, childTools)
        val k = kit ?: error("kit not built")
        OutlawAgentLoop(
            provider = model,
            tools = childTools,
            gate = kitGate,
            modes = modes,
            contextManager = k.context(inner, childTools),
            checkpointer = checkpointer,
            options = LoopOptions(profiles = profiles, controls = controls, budget = budgetFor(config)),
        )
    }

    private fun budgetFor(config: ProviderConfig): ContextBudget = budget ?: run {
        // H6b PowerGovernor: a low battery, battery saver or a warm phone compacts earlier (a smaller working window).
        val window = (ContextWindows.tokensFor(config) * com.jarves.mh.outlaw.run.Autonomy.let { it.governor.verdict(it.conditions.value).compactionFactor }).toInt()
        // PERF127 G6 + RV-127 S3: room for the max_tokens this model's request really asks for (thinking only when the
        // profile turns it on), half the window at most.
        val reserve = com.jarves.mh.outlaw.context.OutputReserve
        ContextBudget(
            windowTokens = window,
            reserveTokens = reserve.tokensFor(config, window, reserve.DEFAULT_TOKENS, reserve.thinkingBudgetOf(profiles.profileFor(config))),
        )
    }

    private fun contextFor(model: ModelProvider, config: ProviderConfig, prefix: String, tools: ToolRegistry) = OutlawContextManager(
        memory = memory,
        map = map,
        vaccins = vaccins,
        summarizer = ProviderSummarizer(model),
        estimator = estimator,
        estimateKey = TokenEstimate.keyFor(config),
        tools = { tools.specs },
        fixedPrefix = { prefix },
    )

    /**
     * H7's dev tools (and MCP tools) behind `tool_search` (HARNESS_ALL 53), each under the project's deny rules and the
     * Gardien like every core tool. Built AFTER the kit's registry because H4's merge snapshots its base's offered
     * specs: a deferred tool loaded later would otherwise be lost.
     */
    private fun withDeferred(core: ToolRegistry, deferred: List<Tool>, guardian: Boolean): ToolRegistry {
        if (deferred.isEmpty()) return core
        val names = core.specs.map { it.name }.toSet()
        val more = deferred.filter { it.spec.name !in names }.map { t -> guardedExtraTool(t, rules, guardian, kitGate, modes) }
        // 0.2.5: the browser up front (every agent has it without searching), the rest behind tool_search.
        val (front, rest) = com.jarves.mh.outlaw.devtools.DevTools.frontAndDeferred(more)
        return OnDemandToolRegistry(core.specs.mapNotNull { core[it.name] } + front, rest)
    }

    /** « Terminer sans vérifier » on a live run: the « Vérifié » gate lets it end UNVERIFIED (H4). */
    fun finishWithoutVerifying(runId: String): Boolean {
        val k = kit ?: return false
        k.finishWithoutVerifying(runId)
        return true
    }

    /** True when [runId] (live or one of the 16 most recent ended runs) kept a best point to restore. */
    fun hasBestPoint(runId: String): Boolean = kit?.trailing?.best(runId)?.checkpoint != null

    /** « Revenir au meilleur point »: restores the run's best checkpoint (kept for the 16 most recent ended runs). */
    suspend fun restoreBest(runId: String): List<String>? {
        val k = kit ?: return null
        val c = synchronized(recent) { recent[runId] } ?: return null
        // H6b shell rewind: the dependency folders (ignored by the checkpoints) follow the restored lock files.
        return k.trailing.restoreBest(c)?.also { runCatching { env.rewind(c.hostWorkspace) } }
    }

    override suspend fun prepare(
        runId: String,
        projectId: String,
        projectSlug: String,
        projectKind: ProjectKind,
        provider: ProviderProfile,
        controls: RunControls,
        andon: Andon,
    ): NativeRun {
        val key = keys.resolve() ?: throw NativeRunUnavailable(if (keys.allRefused()) texts.refusedKey else texts.noKey, StopReason.AUTH)
        val port = approvals() ?: throw NativeRunUnavailable(texts.noApprovals, StopReason.UNKNOWN)
        val (host, guest) = workspace(projectId, projectSlug) ?: throw NativeRunUnavailable(texts.noWorkspace, StopReason.UNKNOWN)
        val context = ToolContext(runId, projectId, projectSlug, host, guest)
        val startMode = startModeFor(projectId)
        val config = key.config
        val atelierLoop = atelier?.loop()
        val profile = profiles.profileFor(config).let { p -> atelier?.applyPrompt(p, com.jarves.mh.outlaw.profile.Profiles.promptFile(p.id)) ?: p }
        // 0.2.5 item 10a: the project's scope (its folder + the hosts the person allowed); outside is always asked.
        // 0.2.6 item 1: an agent in its own copy of the project — the scope is that copy's folder.
        val copyRoot = com.jarves.mh.outlaw.agents.AgentCopies.runRoot(runId)
        val gate = ToolGate(port, scope = com.jarves.mh.outlaw.tool.AgentScopes.store?.let { st -> { c -> st.get(projectId).let { s -> if (copyRoot != null) s.copy(root = copyRoot) else s }.outside(c, context) } })
        val parts = this.parts
        val kit = parts?.let { kitFor(controls, it) }
        val progress = parts?.progress?.let { p -> { callId: String, chunk: String -> p(runId, callId, chunk) } }
        // Lane MX: agy's global MCP servers + the project's approved `.outlaw/mcp.json` ones (a failing server is skipped).
        val mcpTools: List<Tool> = mcp?.let { m ->
            try { m(context, port) { modes.modeFor(projectId) } } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
        }.orEmpty()
        val base: ToolRegistry = DefaultTools.registry(
            extra = mcpTools,
            c = DefaultTools.Config(
                exec = exec,
                editStyle = profile.editStyle,
                ledger = ledger,
                escalation = EscalationGate(gate, modes),
                web = web,
                rules = rules,
                progress = progress,
            ),
        )
        // H6b HA 45: an approved dependency install restores the project's kept snapshot first (no re-download on 4G).
        val envBase: ToolRegistry = com.jarves.mh.outlaw.run.EnvAwareRegistry(base, env) { !com.jarves.mh.outlaw.run.Autonomy.conditions.value.unmetered }
        // H6b HA 73: schedule_task (parent only, EXEC: asks through the broker in « Demander »).
        val schedule = com.jarves.mh.outlaw.run.ScheduleTaskTool({ com.jarves.mh.outlaw.run.Autonomy.schedules }, { c -> com.jarves.mh.outlaw.tool.ToolPolicy.stricter(startMode, modes.modeFor(c.projectId)) })
        // H4: spawn_agent, note_side_quest, ask_user, the harness's tools; every tool behind the Gardien in Auto.
        val kitTools: ToolRegistry = if (kit == null) envBase
        else withDeferred(com.jarves.mh.outlaw.run.PlusToolsRegistry(kit.tools(envBase), listOf(schedule)), runCatching { parts.deferred() }.getOrDefault(emptyList()), parts.guardian)
        // Lane HM1: Hermes features (memory, skill writes behind « Demander », session_search) + the skills-path guard.
        val tools0: ToolRegistry = (ux?.tools(kitTools, context, rules) ?: kitTools).let { t -> hermesToolsGuarded(hermes, t, rules, parts?.guardian == true, kitGate, modes) }
            .let { t -> atelier?.registry(t) ?: t }
        // v24 — Microsoft TokenEconomizer, per project: tools never used here hidden (one call brings one back, approvals
        // unchanged), the failure-loop redirect, and environment facts learned once they held up (kept in the app's files,
        // added to the run's context; nothing is written into the project).
        val economy = runCatching { economizer.open(context, tools0) }.getOrNull()
        val tools: ToolRegistry = economy?.registry ?: tools0
        val pieces = if (kit == null) null else kit.prepare(host, runId, parts.verifyCommand(projectId))
        synchronized(recent) { recent[runId] = context }
        // RV-H1b2 MUST 1a: a secret the phone could not read is HttpModelProvider's local « aucune clé » AUTH, not the
        // provider's refusal — remembered per run so the key is never marked for it.
        val secretUnreadable = AtomicBoolean(false)
        val readSecret: suspend (String) -> CharArray? = { a ->
            keys.secret(a).also { if (it == null || it.isEmpty()) secretUnreadable.set(true) }
        }
        // H6b « Météo réseau »: maxOutputTokens shrink and image inputs drop on a bad link; round trips are measured.
        // H8 budget wraps OUTSIDE the weather provider: it parks before any network call and counts the shrunk requests.
        val model = com.jarves.mh.outlaw.run.WeatherAwareProvider(providerFor(config, readSecret, toolNamesFor), com.jarves.mh.outlaw.run.Autonomy.weather)
            .let { m -> ux?.provider(m, projectId, runId) ?: m }
        val contextManager = contextFor(model, config, profile.systemPrompt, tools)
        val loop = OutlawAgentLoop(
            provider = model,
            tools = tools,
            gate = gate,
            retry = atelierLoop?.retryPolicy() ?: com.jarves.mh.outlaw.provider.RetryPolicy(),
            modes = modes,
            contextManager = (kit?.context(contextManager, tools) ?: contextManager).let { c -> hermes?.context(c) ?: c }
                // v24 TokenEconomizer: the facts learned in this project, one short block fixed for the run.
                .let { c -> economy?.factsBlock?.takeIf { it.isNotEmpty() }?.let { block -> com.jarves.mh.outlaw.hermes.MemoryContextManager(c, { block }) } ?: c },
            checkpointer = checkpointer,
            verifiedGate = pieces?.verifiedGate,
            options = LoopOptions(
                profiles = profiles,
                controls = controls,
                andon = andon,
                budget = budgetFor(config),
                goalFor = { if (kit != null) GoalMode.fromPrompt(it.prompt) else null },
                goalCheck = pieces?.goalCheck,
                // « Vaccins » write `.outlaw/vaccins.md` into the project: never in Plan (read-only run), checked per error
                // because the mode can only get stricter during a run (RV-H1b SHOULD 4).
                onToolError = { c, name, error ->
                    if (startMode == ProjectApprovalMode.PLAN || modes.modeFor(c.projectId) == ProjectApprovalMode.PLAN) null
                    else vaccins.recordFailure(c, name, error)?.text
                },
            ),
        )
        val alias = config.keyAlias
        return NativeRun(
            ContextAwareLoop((kit?.let { KitLoop(it, loop, tools) } ?: loop).let { l -> ux?.loop(l, tools, gate, modes) ?: l }
                .let { l -> economy?.let { com.jarves.mh.outlaw.economy.EconomyLoop(l, it) } ?: l }, contextManager, ledger, onRefused = { error -> keys.markRefused(alias, error, secretUnreadable.get(), config.model) }),
            context,
            startMode,
            config,
            atelierLoop?.applyTo(limits) ?: limits,
        )
    }
}

/**
 * Feeds the providers' real token counts back to H5's estimate and, when the run ends (any exit: done, stop, failure,
 * cancel), frees the run's context state and stops every background process the run started (« Tout ranger »: a
 * `shell background:true` job never outlives its run — H1b2).
 */
private class ContextAwareLoop(
    private val inner: AgentLoop,
    private val context: OutlawContextManager,
    private val ledger: ProcessLedger? = null,
    /** The provider failure that ended the run, before the host sees the end (the refused key is marked here). */
    private val onRefused: suspend (ProviderErrorKind) -> Unit = {},
) : AgentLoop {
    override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult = try {
        inner.run(input) { e ->
            if (e is EngineEvent.UsageReport) {
                context.onUsage(input.runId, ModelEvent.Usage(e.inputTokens, e.outputTokens, e.cachedInputTokens, e.cacheWriteTokens, e.reasoningTokens))
            }
            // RV-H8b MUST 2: the person's own budget park says nothing about the key (no NO_QUOTA, no rotation).
            if (e is EngineEvent.RunEnded && e.runId == input.runId && e.error != null && e.error != ProviderErrorKind.BUDGET) {
                // Before the host hears the end, so the very next run already ranks the refused key (RV-H1b SHOULD 5).
                withContext(NonCancellable) {
                    try {
                        onRefused(e.error)
                    } catch (x: Exception) {
                        // a status that cannot be written never changes the run
                    }
                }
            }
            emit(e)
        }
    } finally {
        context.endRun(input.runId)
        ledger?.let { l ->
            withContext(NonCancellable + Dispatchers.IO) { runCatching { l.stopAll(input.runId); l.prune() } }
        }
    }
}

/**
 * Every tool the harness adds beside the kit's core (deferred dev/MCP tools, the Hermes tools) gets the SAME wrapping
 * as a core tool: the project's DENY rules first (every mode), then the Gardien when it is on (Auto).
 */
internal fun guardedExtraTool(t: Tool, rules: (ToolContext) -> PermissionRules, guardian: Boolean, gate: ToolGate, modes: ApprovalModeSource): Tool {
    val ruled: Tool = RuleGuardedTool(t, rules)
    return if (guardian) GuardedTool(ruled, gate, modes) else ruled
}

/** HM1e (RV-HM1 MUST): the Hermes tools (memory, skill_create/patch/delete, session_search) behind [guardedExtraTool]. */
internal fun hermesToolsGuarded(
    hermes: com.jarves.mh.outlaw.hermes.HermesKit?,
    base: ToolRegistry,
    rules: (ToolContext) -> PermissionRules,
    guardian: Boolean,
    gate: ToolGate,
    modes: ApprovalModeSource,
): ToolRegistry = hermes?.tools(base) { guardedExtraTool(it, rules, guardian, gate, modes) } ?: base

/**
 * F4 (steer on audit C #13): the model the last Outlaw run resolved for each key, so the picker shows the live value
 * (« Auto · DeepSeek · deepseek-chat ») instead of a sentence about how it is chosen.
 */
object OutlawModelInUse {
    private val _byAlias = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    val byAlias: kotlinx.coroutines.flow.StateFlow<Map<String, String>> = _byAlias

    fun record(alias: String, model: String) {
        if (_byAlias.value[alias] != model) _byAlias.value = _byAlias.value + (alias to model)
    }
}
