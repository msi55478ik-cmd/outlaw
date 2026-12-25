package com.jarves.mh.ui

import android.app.Application
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.agent.NativeRun
import com.jarves.mh.outlaw.agent.NativeRunUnavailable
import com.jarves.mh.outlaw.run.RunHostImpl
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.run.adapters.OutlawEngineAdapter
import com.jarves.mh.outlaw.tool.ToolPolicy
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agent.OutlawEngineTexts
import com.jarves.mh.outlaw.agent.OutlawKeySource
import com.jarves.mh.outlaw.agent.OutlawNativeRunFactory
import com.jarves.mh.outlaw.agent.OutlawRuntimeBridge
import com.jarves.mh.outlaw.agent.SuccessLazy
import com.jarves.mh.outlaw.context.HostGit
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.outlaw.provider.ProviderModels
import com.jarves.mh.outlaw.provider.VaultProviderKeyStore
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.ProcessLedger
import com.jarves.mh.outlaw.tool.ProotProcessLauncher
import com.jarves.mh.runtime.AgyKeyMode
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.retryWhen
import com.jarves.mh.outlaw.agent.NativeHarnessParts
import com.jarves.mh.outlaw.bench.BenchHome
import com.jarves.mh.outlaw.bench.BenchRefused
import com.jarves.mh.outlaw.devtools.DevTools
import com.jarves.mh.outlaw.provider.HttpModelProvider
import com.jarves.mh.outlaw.selfimprove.BenchManifest
import com.jarves.mh.outlaw.selfimprove.BenchPort
import com.jarves.mh.outlaw.selfimprove.BenchScore
import com.jarves.mh.outlaw.selfimprove.BenchSplit
import com.jarves.mh.outlaw.selfimprove.BrokerHarnessValidation
import com.jarves.mh.outlaw.selfimprove.HarnessStore
import com.jarves.mh.outlaw.selfimprove.OutlawHarnessHome
import com.jarves.mh.outlaw.selfimprove.ProposalQueue
import com.jarves.mh.outlaw.selfimprove.SelfImproveController
import com.jarves.mh.outlaw.selfimprove.SelfImprover
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.RefusalReason

/**
 * Lane H1b: the « Outlaw » native engine wired into the app — the person's own key store (H2, « Clés » card in
 * Settings → Coding agent), the model profiles (H2), H3's tools through the « Demander » broker, H5's context engine,
 * and the [OutlawRuntimeBridge] the engine picker selects. Nothing here allows a tool call: the broker port only reports
 * the person's taps, and no broker means no run.
 */
internal class OutlawEngineWiring(
    vm: MainViewModel,
    /** The saved mode of a project with the person's one-turn pick (Claude's rule: « Demander » unless Auto was chosen). */
    private val modeFor: (projectId: String, override: AgyMode?) -> ProjectApprovalMode,
) : VmPart(vm) {
    private val app: Application get() = getApplication()
    private val models = ProviderModels()

    /**
     * « Clés & moteurs » key store (Android Keystore-encrypted secrets, metadata apart). Built once, off the main thread
     * (RV-H1b SHOULD 7: the vault and the metadata file are read in its constructor), on the first [keys] collector or
     * the first run, whichever comes first.
     */
    private val keyStoreOnce: SuccessLazy<VaultProviderKeyStore> = SuccessLazy(Dispatchers.IO) { VaultProviderKeyStore.android(app, models) }

    /** Only a store that opened is kept (RV-H1b2 SHOULD 1): a failed open is tried again on the next use. */
    suspend fun keyStore(): VaultProviderKeyStore = keyStoreOnce.get()

    /** The stored keys for the « Clés » card; empty until the store is read (off-main) by the first collector. */
    val keys: StateFlow<List<ProviderKey>> =
        flow {
            // RV-H1b3 SHOULD 2: a failed open is retried (SuccessLazy keeps only a store that opened), so the card shows
            // the keys once the store opens, not an empty list for the ViewModel's life.
            emitAll(keyStore().keys)
        }.retryWhen { cause, attempt ->
            if (cause is kotlinx.coroutines.CancellationException) false else { delay((2_000L shl attempt.toInt().coerceAtMost(4))); true }
        }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    private val profiles: OutlawProfiles by lazy { OutlawProfiles.android(app) }

    /** The Gemini key Antigravity's key mode saved (one Gemini key serves both engines, NATIVE_HARNESS §7.2). */
    fun sharedGeminiKey(): String? = runCatching { vm.vault.get(AgyKeyMode.VAULT_ID) }.getOrNull()?.takeIf { it.isNotBlank() }

    private val sharedGeminiTick = MutableStateFlow(0)

    /** Antigravity's Gemini key was saved or forgotten: [sharedGemini] reads the vault again. */
    fun sharedGeminiChanged() = sharedGeminiTick.update { it + 1 }

    /**
     * Critic F4 R3 NS-1: whether that key exists, read off the main thread (a Keystore decrypt) when the keys or the
     * key change, never at a recomposition.
     */
    val sharedGemini: StateFlow<Boolean> =
        kotlinx.coroutines.flow.combine(keys, sharedGeminiTick) { _, _ -> }
            .map { kotlinx.coroutines.withContext(Dispatchers.IO) { sharedGeminiKey() != null } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)


    private val liveModes = ApprovalModeSource { id -> modeFor(id, null) }

    /**
     * v22-mcp: the servers the bridge carries for the CLI engines — « En ligne » presets switched on and the person's servers
     * whose header holds a Coffre handle (AgentToolSet.split). Project entries are never bridged (consent = no).
     */
    private val bridgedServersLazy = lazy {
        com.jarves.mh.outlaw.tool.mcp.BridgedServers(ProotProcessLauncher(app, vm.installer), File(app.filesDir, "outlaw/engine/bridge"), vault = { com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(app) })
    }
    private val bridgedServers by bridgedServersLazy

    private fun bridgedList(c: com.jarves.mh.outlaw.tool.ToolContext): List<com.jarves.mh.tools.McpServer> {
        val resolved = com.jarves.mh.mcp.McpEngineServers.resolve(vm.toolBackends.linuxExec.guestHome(), c.hostWorkspace) { false }
        val presets = runCatching { com.jarves.mh.outlaw.tool.builtin.RemotePresets.servers(com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings.forApp(app)) }.getOrDefault(emptyList())
        return com.jarves.mh.mcp.AgentToolSet.split(resolved, presets).bridged
    }

    /**
     * v22-mcp (Guest 10:55, « il ne les détecte même pas »): the app's own MCP server for Claude Code, agy and the ACP
     * engines — the connected connectors, the safe « Intégrés », the bridged servers — over loopback with a per-project
     * token; every call that is not a read asks in the same broker as the native engine. Set eagerly so a CLI turn finds it;
     * the socket opens only at the first endpoint.
     */
    val bridgeHub: com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub = com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub(
        tools = { c ->
            com.jarves.mh.outlaw.connect.ConnectorTools.forApp(app) + com.jarves.mh.outlaw.connect.PhoneTools.forApp(app) +
                com.jarves.mh.outlaw.tool.builtin.BuiltinMcp.bridgeTools(app, vm.toolBackends.linuxExec) +
                // 0.2.5 (ORDERS_025 item 3): the agents' browser for every CLI engine too (its live card in the room).
                listOf(com.jarves.mh.outlaw.devtools.DevTools.forApp(app, vm.toolBackends.linuxExec, null).browserTool()) +
                bridgedServers.tools(c, bridgedList(c))
        },
        toolNames = { c ->
            (com.jarves.mh.outlaw.connect.ConnectorTools.forApp(app) + com.jarves.mh.outlaw.connect.PhoneTools.forApp(app)).map { it.spec.name } +
                com.jarves.mh.outlaw.tool.builtin.BuiltinMcp.bridgeToolIds(app, vm.toolBackends.linuxExec) +
                "builtin:" + com.jarves.mh.outlaw.devtools.BrowserTool.NAME + bridgedList(c).map { "server:" + it.name }
        },
        port = { vm.toolBackends.nativeApprovalPort() },
        mode = { id -> liveModes.modeFor(id) },
    ).also { com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.current = it }

    /** Critic S4: the bridge, its sockets and its stdio children go with the view model (when no CLI turn is live). */
    fun closeBridge() {
        if (com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.current === bridgeHub) com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.current = null
        runCatching { bridgeHub.close() }
        if (bridgedServersLazy.isInitialized()) runCatching { bridgedServers.closeAll() }
    }

    val bridge: OutlawRuntimeBridge = OutlawRuntimeBridge(
        // H6a (§11 "H6 moves that scope"): native chat turns live in the RunHost's chat scope, not viewModelScope, so
        // clearing the view model does not cancel a live turn. Read lazily: VmRunHost is built after this part.
        scope = object : CoroutineScope {
            override val coroutineContext: CoroutineContext get() = vm.runHost.chatScope.coroutineContext
        },
        factory = { runId, projectId, slug, kind, provider, controls, andon ->
            trackRun(projectId, runId)
            factory.get().prepare(runId, projectId, slug, kind, provider, controls, andon)
        },
        answers = { id, ok -> vm.toolBackends.answerApproval(id, ok) },
        onUsage = { projectId, tokens -> vm.sessions.turnOwner?.takeIf { it.project.id == projectId }?.onUsage(tokens) },
        onRunActive = { projectId, active -> runActive(projectId, active) },
        // RV-H1b SHOULD 3: steering a run accepted but never read goes back to the composer of the run's project.
        onUnreadSteering = { runId, text -> runProject(runId)?.let { p -> handBack(p, text) } },
    )

    /** Built off-main on the first run (key store, profiles, state folders are all read from storage); kept only once built. */
    private val factory: SuccessLazy<OutlawNativeRunFactory> = SuccessLazy(Dispatchers.IO) {
        val state = File(app.filesDir, "outlaw/engine").apply { mkdirs() }
        val launcher = ProotProcessLauncher(app, vm.installer)
        val (harness, proposals) = harnessOnce.get()
        val ledger = ProcessLedger(launcher, File(state, "processes"))
        // H6b emergency stop: every background process the native runs started (PRoot children) is killed.
        com.jarves.mh.outlaw.run.RunHostImpl.peek()?.addProcessKiller { ledger.stopAll(null) }
        com.jarves.mh.outlaw.run.Autonomy.projectMode = { id -> liveModes.modeFor(id) }
        // NOTE (W1Test pins this): production ALWAYS passes `parts`; without them the engine is H1b's bare loop.
        OutlawNativeRunFactory(
            keys = keySource(),
            profiles = profiles,
            toolNamesFor = profiles::toolNamesFor,
            modes = liveModes,
            approvals = { vm.toolBackends.nativeApprovalPort() },
            workspace = { projectId, _ ->
                _state.value.projects.firstOrNull { it.id == projectId }?.let { p -> vm.projectWorkspaceRoot(p) to vm.projectGuestRoot(p) }
            },
            exec = vm.toolBackends.linuxExec,
            ledger = ledger,
            stateDir = state,
            git = HostGit(),
            texts = OutlawEngineTexts(
                noKey = str(R.string.outlaw_engine_no_key),
                refusedKey = str(R.string.outlaw_engine_refused_key),
                noApprovals = str(R.string.outlaw_engine_no_approvals),
                noWorkspace = str(R.string.outlaw_engine_no_workspace),
            ),
            startModeFor = { id -> modeFor(id, bridge.takeTurnOverride(id)) },
            // Atelier level 1: loop settings, prompt overrides and `outlaw_config`, read at each run start.
            atelier = com.jarves.mh.atelier.Atelier.get(app, com.jarves.mh.ui.theme.AtelierThemeApply::readabilityProblems).runConfig,
            // Lane HM1: Hermes features (bounded memory, agent skills behind « Demander », session search).
            // F4: a chat with no project (the home screen's quick container) reads and writes the global store.
            hermes = com.jarves.mh.outlaw.hermes.HermesKit(File(state, "hermes"), com.jarves.mh.outlaw.hermes.JournalSessions(com.jarves.mh.outlaw.run.FileRunJournal.forApp(app.filesDir)),
                isQuickChat = { id -> _state.value.projects.firstOrNull { it.id == id }?.kind == com.jarves.mh.model.ProjectKind.QUICK_PROJECT })
                .also { com.jarves.mh.outlaw.hermes.HermesLive.kit = it },
            // Lane W1: the real harness — H4's kit over the person's harness, ask_user, H7's dev tools, live output.
            mcp = run {
                val pool = mcpPool(launcher)
                val store = com.jarves.mh.mcp.McpEngineServers.consentStore(app.filesDir)
                val tools: suspend (com.jarves.mh.outlaw.tool.ToolContext, com.jarves.mh.outlaw.tool.ApprovalPort, () -> com.jarves.mh.hooks.ProjectApprovalMode) -> List<com.jarves.mh.outlaw.tool.Tool> =
                    { c, port, mode ->
                        pool.tools(c, com.jarves.mh.outlaw.tool.mcp.ProjectMcpConsent(store, port, c.hostWorkspace, c.projectSlug, { c.runId }, mode)) +
                            // v22-mcp: the connected connectors are offered directly, like the person's MCP servers (behind
                            // tool_search the agent never knew they existed). NETWORK: each call still asks.
                            com.jarves.mh.outlaw.connect.ConnectorTools.forApp(app) +
                            // 0.2.0 AC3: the phone's calendar, contacts and alarms — every call asks on its card.
                            com.jarves.mh.outlaw.connect.PhoneTools.forApp(app)
                    }
                tools
            },
            parts = NativeHarnessParts(
                harness = harness,
                proposals = proposals,
                askUser = { c -> vm.toolBackends.nativeQuestionHost(c.projectSlug) },
                secretRequester = com.jarves.mh.outlaw.vault.VaultCardBus,
                deferred = { DevTools.forApp(app, vm.toolBackends.linuxExec, launcher).tools() + com.jarves.mh.outlaw.tool.builtin.BuiltinMcp.forApp(app, vm.toolBackends.linuxExec, connectors = false) },
                progress = { runId, callId, chunk -> bridge.toolProgress(runId, callId, chunk) },
            ),
            // Lane H8: todo, per-hunk review, repo extensions, budget meter, !cmd, /commands, @mentions, recap, notifier.
            ux = com.jarves.mh.outlaw.ux.OutlawUx(
                stateDir = state,
                budget = uxBudget,
                // v24 (Codex skills): the person's ~/.agents/skills and ~/.codex/skills, and the skills Outlaw ships.
                guestHome = { vm.toolBackends.linuxExec.guestHome() },
                systemSkills = { com.jarves.mh.outlaw.ux.SystemSkills.forApp(app, vm.toolBackends.linuxExec.guestHome(), com.jarves.mh.BuildConfig.VERSION_CODE.toString()) },
                onEnded = { runId, slug, end, recap, detail ->
                    // 0.2.0 AB1–AB3: « Jules a fini » / « Jules t’attend » with the start of the answer; an agent whose
                    // « Notifications » is off posts nothing.
                    val chat = _state.value.runningChatId
                    val agent = chat?.let { c -> runCatching { com.jarves.mh.ui.myagents.agentStore(app.filesDir).all().firstOrNull { a -> a.tasks.any { it.chatId == c } } }.getOrNull() }
                    runNotifier.ended(runId, slug, end, recap, detail, answer = com.jarves.mh.outlaw.ux.RunAnswers.take(runId), agent = agent?.name, muted = agent?.notify == false, chatId = chat)
                },
                agentOfRun = { runId ->
                    val chat = runCatching { vm.runHost.host.status(runId)?.spec?.chatId }.getOrNull() ?: _state.value.runningChatId
                    chat?.let { c -> com.jarves.mh.ui.myagents.agentStore(app.filesDir).all().firstOrNull { a -> a.tasks.any { it.chatId == c } }?.id }
                },
                endLabels = { end -> runCatching { com.jarves.mh.outlaw.ux.EngineTexts.current = engineTexts() }; runNotifierTexts().let { tx -> com.jarves.mh.outlaw.ux.RunNotifier.textFor(end, "", "", "", tx)?.first?.removeSuffix(" · ") ?: str(R.string.outlaw_run_stopped) } },
            ).also { UxLive.ux = it; runCatching { com.jarves.mh.outlaw.ux.EngineTexts.current = engineTexts() }; runCatching { com.jarves.mh.outlaw.tool.builtin.BlenderTexts.current = blenderTexts() }; runCatching { com.jarves.mh.outlaw.assets.AssetTexts.current = assetTexts() }; runCatching { com.jarves.mh.outlaw.godot.GodotTexts.current = godotTexts() } },
        )
    }

    /** RV-H8 MUST 1: the person's per-project caps, set from the meter row or « Outils du projet » (no cap until set). */
    val uxCaps = com.jarves.mh.outlaw.ux.BudgetCapStore(java.io.File(app.filesDir, "outlaw/budget_caps.tsv")).also { UxLive.caps.value = it }

    /** H8 (scope 32): the session meters (« Compteur ») of native runs, by project; the guard parks at the cap the person set. */
    val uxBudget = com.jarves.mh.outlaw.ux.BudgetGuard(
        caps = { id -> uxCaps.get(id) },
        // 0.2.5 ROOT STEER 1: each agent's own daily budget (set on its page, Approbations tab).
        agents = com.jarves.mh.outlaw.ux.AgentDailyBudget(java.io.File(app.filesDir, "outlaw")).also { UxLive.agentBudget.value = it },
    ).also { UxLive.budget.value = it }

    init {
        // 0.2.5 item 10a: each project's scope (folder + allowed sites), read by every native run's gate.
        com.jarves.mh.outlaw.tool.AgentScopes.store = com.jarves.mh.outlaw.tool.ScopeStore(java.io.File(app.filesDir, "outlaw/scopes.json"))
        // Herdr's notifications speak the app's own language (the runtime cannot reach up into the UI; arch rule H).
        com.jarves.mh.runtime.herdr.HerdrWords.words = { c, id, a -> AppStrings.get(c, id, *a) }
        // 0.2.5 ROOT STEER 6: the same scope for the command-line engines' hook calls (the project found by its slug).
        com.jarves.mh.hooks.CliScope.outside = { slug, _, args, root ->
            _state.value.projects.firstOrNull { it.slug == slug }?.id
                ?.let { id -> com.jarves.mh.outlaw.tool.AgentScopes.store?.get(id) }
                ?.cliOutside(args, root)
        }
        UxLive.projectRoot = { id -> _state.value.projects.firstOrNull { it.id == id }?.let { p -> vm.projectWorkspaceRoot(p) } }
    }

    /**
     * PB1-3: the engine's own words in the phone's locale (strings_pb1.xml + the budget line of strings_outlaw_ux.xml),
     * refreshed when the wiring is built and at every run end (a language change applies from the next run).
     */
    /** 2.2 « Blender sur ce téléphone »: the Blender tools' card lines in the phone's language. */
    private fun blenderTexts() = com.jarves.mh.outlaw.tool.builtin.BlenderTexts(
        autoDone = str(R.string.blphone_auto_done),
        notFound = str(R.string.blphone_tool_not_found),
        badCode = str(R.string.blphone_tool_bad_code),
        noAnswer = str(R.string.blphone_tool_no_answer),
        dropped = str(R.string.blphone_tool_dropped),
        noCode = str(R.string.blphone_tool_no_code),
        sceneInfo = str(R.string.blphone_tool_scene),
        script = str(R.string.blphone_tool_script),
        scriptFailed = str(R.string.blphone_tool_script_failed),
        needsApproval = str(R.string.blphone_tool_needs_approval),
        saved = str(R.string.blphone_tool_saved),
        resumed = str(R.string.blphone_tool_resumed),
        noAutosave = str(R.string.blphone_tool_no_autosave),
        failed = str(R.string.blphone_tool_failed),
        exported = str(R.string.blengine_tool_exported),
        notInstalled = str(R.string.blengine_tool_not_installed),
        startFailed = str(R.string.blengine_tool_start_failed),
        noLinux = str(R.string.blengine_tool_no_linux),
        restarted = str(R.string.blengine_tool_restarted),
        cardTitle = str(R.string.blphone_tool_card_title),
        cardEnd = str(R.string.blphone_tool_card_end),
        tooLong = str(R.string.blphone_tool_too_long),
        seeCard = str(R.string.blphone_tool_see_card),
    )

    private fun assetTexts() = com.jarves.mh.outlaw.assets.AssetTexts(
        found = str(R.string.asset3d_found), downloaded = str(R.string.asset3d_downloaded), noKey = str(R.string.asset3d_no_key),
        offline = str(R.string.asset3d_offline), quota = str(R.string.asset3d_quota), failed = str(R.string.asset3d_failed),
    )

    /** 2.2 « Godot dans Outlaw »: the Godot tools' card lines in the phone's language (strings_godot.xml). */
    private fun godotTexts() = com.jarves.mh.outlaw.godot.GodotTexts(
        autoDone = str(R.string.godot_auto_done),
        notInstalled = str(R.string.godot_tool_not_installed),
        noLinux = str(R.string.godot_tool_no_linux),
        noStart = str(R.string.godot_tool_no_start),
        portTaken = str(R.string.godot_tool_port_taken),
        noAnswer = str(R.string.godot_tool_no_answer),
        dropped = str(R.string.godot_tool_dropped),
        failed = str(R.string.godot_tool_failed),
        needsApproval = str(R.string.godot_tool_needs_approval),
        projectInfo = str(R.string.godot_tool_project),
        sceneTree = str(R.string.godot_tool_scene),
        edited = str(R.string.godot_tool_edited),
        scriptWritten = str(R.string.godot_tool_script),
        scriptError = str(R.string.godot_tool_script_error),
        ran = str(R.string.godot_tool_ran),
        shot = str(R.string.godot_tool_shot),
        noRenderer = str(R.string.godot_tool_no_renderer),
        exportedWeb = str(R.string.godot_tool_exported_web),
        exportedApk = str(R.string.godot_tool_exported_apk),
        exportFailed = str(R.string.godot_tool_export_failed),
        exportNoSpace = str(R.string.godot_tool_export_no_space),
        exportTemplateFailed = str(R.string.godot_tool_template_failed),
        signFailed = str(R.string.godot_tool_sign_failed),
        cloudNotConnected = str(R.string.godot_tool_cloud_off),
        cloudCard = str(R.string.godot_cloud_card),
        cloudChanged = str(R.string.godot_cloud_changed),
        cardEnd = str(R.string.godot_card_end),
        tooLong = str(R.string.godot_too_long),
        seeCard = str(R.string.godot_see_card),
        flaggedEnd = str(R.string.godot_flagged_end),
        flaggedUnshowable = str(R.string.godot_flagged_unshowable),
        autoloadCantCheck = str(R.string.godot_autoload_cant_check),
        flaggedNoPreview = str(R.string.godot_flagged_no_preview),
        pinRoot = str(R.string.godot_pin_root),
        pinUids = str(R.string.godot_pin_uids),
        pinClasses = str(R.string.godot_pin_classes),
        changedMark = str(R.string.godot_changed_mark),
        settingsSyntax = str(R.string.godot_settings_syntax),
        moreFiles = str(R.string.godot_more_files),
        kinds = mapOf(
            "process" to str(R.string.godot_kind_process),
            "system" to str(R.string.godot_kind_system),
            "network" to str(R.string.godot_kind_network),
            "files" to str(R.string.godot_kind_files),
            "native" to str(R.string.godot_kind_native),
            "dynamic" to str(R.string.godot_kind_dynamic),
            "editor" to str(R.string.godot_kind_editor),
            "unicode" to str(R.string.godot_kind_unicode),
            "outside_project" to str(R.string.godot_kind_outside),
            "project_settings" to str(R.string.godot_kind_settings),
        ),
    )

    private fun engineTexts() = com.jarves.mh.outlaw.ux.EngineTexts(
        locale = java.util.Locale.getDefault(),
        park = str(R.string.outlaw_budget_reached),
        agentPark = str(R.string.v025_agent_budget_park),
        endVerified = str(R.string.outlaw_run_done_verified),
        endDone = str(R.string.outlaw_run_done),
        endParked = str(R.string.outlaw_run_parked),
        endCancelled = str(R.string.outlaw_run_stopped),
        endFailed = str(R.string.outlaw_run_failed),
        tokensK = str(R.string.pb1_meter_k),
        meter = str(R.string.pb1_meter),
        meterCache = str(R.string.pb1_meter_cache),
        overTokens = str(R.string.pb1_over_tokens),
        overCost = str(R.string.pb1_over_cost),
        overData = str(R.string.pb1_over_data),
        cmdCost = str(R.string.pb1_cmd_cost),
        notMeasured = str(R.string.pb1_not_measured),
        cmdCompact = str(R.string.pb1_cmd_compact),
        cmdUndo = str(R.string.pb1_cmd_undo),
        cmdModel = str(R.string.pb1_cmd_model),
        bangRefused = str(R.string.pb1_bang_refused),
        shellUnavailable = str(R.string.pb1_shell_unavailable),
        refused = str(R.string.pb1_refused),
        error = str(R.string.pb1_error),
        hunksAllRejected = str(R.string.pb1_hunks_all_rejected),
        hunksSomeRejected = str(R.string.pb1_hunks_some_rejected),
        hunksStale = str(R.string.pb1_hunks_stale),
        diskFree = str(R.string.pb1_disk_free),
        diskFreed = str(R.string.pb1_disk_freed),
        diskFreeOf = str(R.string.pb1_disk_free_of),
        compactBusy = str(R.string.pb1_compact_busy),
    )

    private fun runNotifierTexts() = com.jarves.mh.outlaw.ux.RunNotifierTexts(
        channel = str(R.string.outlaw_run_notif_channel),
        doneVerified = str(R.string.outlaw_run_done_verified),
        done = str(R.string.outlaw_run_done),
        failed = str(R.string.outlaw_run_failed),
        parked = str(R.string.outlaw_run_parked),
        budget = str(R.string.outlaw_budget_reached),
        agentDone = str(R.string.v020_notif_agent_done),
        agentWaiting = str(R.string.v020_notif_agent_waiting),
        waiting = str(R.string.v020_notif_waiting),
    )

    private val runNotifier by lazy {
        com.jarves.mh.outlaw.ux.AndroidRunNotifier(
            app,
            texts = ::runNotifierTexts,
            inForeground = {
                val info = android.app.ActivityManager.RunningAppProcessInfo()
                android.app.ActivityManager.getMyMemoryState(info)
                info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            },
            smallIcon = R.drawable.ic_notification, // beta2: the monochrome ring + dot, never the full-colour launcher icon
        )
    }

    /** Lane MX: one pool for the native engine and the app's « Tester » (same client, same Linux). */
    @Volatile private var mcpPoolInstance: com.jarves.mh.outlaw.tool.mcp.NativeMcpPool? = null

    @Synchronized internal fun mcpPool(launcher: com.jarves.mh.outlaw.tool.ProcessLauncher = ProotProcessLauncher(app, vm.installer)): com.jarves.mh.outlaw.tool.mcp.NativeMcpPool =
        mcpPoolInstance ?: com.jarves.mh.outlaw.tool.mcp.NativeMcpPool(
            launcher,
            guestHome = { vm.toolBackends.linuxExec.guestHome() },
            workDir = File(app.filesDir, "outlaw/engine/mcp"),
            vault = { com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(app) },
            extraServers = { com.jarves.mh.outlaw.tool.builtin.RemotePresets.servers(com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings.forApp(app)) },
        ).also { com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthAndroid.install(app); mcpPoolInstance = it }

    private val keySourceOnce: SuccessLazy<OutlawKeySource> = SuccessLazy(Dispatchers.IO) {
        val tiers = com.jarves.mh.outlaw.agent.OutlawTierState.app
        // Critic NIT-5: a run on a cold start reads the saved level, never Normal by default.
        runCatching { tiers.load(com.jarves.mh.outlaw.agent.OutlawTierState.SharedPrefs(app)) }
        OutlawKeySource(keyStore(), ::sharedGeminiKey, OutlawKeySource.listWith(models), tier = { tiers.tier.value }, onResolved = tiers::record)
    }

    /**
     * F8: the picker's « Éco / Normal / Max » is read from its prefs once, and each change resolves the key and model that
     * level takes right away (the same resolve a run does, one models-list call per key and process), so the picker
     * shows what a run will really use before the next message.
     */
    private fun watchTier() {
        val tiers = com.jarves.mh.outlaw.agent.OutlawTierState.app
        val prefs = com.jarves.mh.outlaw.agent.OutlawTierState.SharedPrefs(app)
        viewModelScope.launch {
            withContextIO { tiers.load(prefs) }
            // Only a change the person makes resolves here (no models-list call at each app start).
            tiers.tier.drop(1).collect { withContextIO { runCatching { keySource().resolve() } } }
        }
    }

    init { watchTier() }

    private suspend fun keySource(): OutlawKeySource = keySourceOnce.get()

    /** The person's harness (app-private, OFF until turned on) and the proposal queue; disk work, built off-main once. */
    private val harnessOnce: SuccessLazy<Pair<HarnessStore, ProposalQueue>> = SuccessLazy(Dispatchers.IO) { OutlawHarnessHome.open(app) }

    // ── Runs by project (the chat's « Terminer sans vérifier » / « Revenir au meilleur point », steering hand-back) ──

    /** The newest native run of each project and whether it is live. */
    data class ProjectRun(val runId: String, val live: Boolean)

    private val _runs = MutableStateFlow<Map<String, ProjectRun>>(emptyMap())
    val runs: StateFlow<Map<String, ProjectRun>> = _runs.asStateFlow()
    private val runProjects = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun trackRun(projectId: String, runId: String) {
        runProjects[runId] = projectId
        if (runProjects.size > 64) runProjects.keys.take(runProjects.size - 64).forEach { if (it != runId) runProjects.remove(it) }
        // PB1-8 (RV-W1 S2): atomic updates — runs and steering come from several threads.
        _runs.update { it + (projectId to ProjectRun(runId, live = true)) }
        // PB1-9 (RV-W1 S3): a new run of the project makes its last « meilleur point » notice stale.
        noticeBoard.clear(projectId)
    }

    private fun runActive(projectId: String, active: Boolean) {
        _runs.update { all -> val r = all[projectId]; if (r == null || r.live == active) all else all + (projectId to r.copy(live = active)) }
    }

    private fun runProject(runId: String): String? = runProjects[runId]

    /** Unread steering per project: the composer takes it (prefill) and clears it. */
    private val _handBack = MutableStateFlow<Map<String, String>>(emptyMap())
    val handBack: StateFlow<Map<String, String>> = _handBack.asStateFlow()

    private fun handBack(projectId: String, text: String) {
        _handBack.update { all -> val prev = all[projectId]; all + (projectId to if (prev.isNullOrBlank()) text else "$prev\n$text") }
    }

    fun takeHandBack(projectId: String) { _handBack.update { it - projectId } }

    /** « Terminer sans vérifier »: the live run of [projectId] may end without the « Vérifié » proof (H4). */
    fun finishWithoutVerifying(projectId: String) {
        val r = _runs.value[projectId]?.takeIf { it.live } ?: return
        viewModelScope.launch { runCatching { factory.get().finishWithoutVerifying(r.runId) } }
    }

    /** True when the newest run of [projectId] kept a best point « Revenir au meilleur point » can restore. */
    fun hasBestPoint(projectId: String): Boolean {
        val r = _runs.value[projectId] ?: return false
        return factory.peek()?.hasBestPoint(r.runId) == true
    }

    /** « Revenir au meilleur point »: the files of the best round come back (through the shadow checkpoints). */
    fun restoreBest(projectId: String) {
        val r = _runs.value[projectId] ?: return
        viewModelScope.launch {
            val restored = runCatching { factory.get().restoreBest(r.runId) }.getOrNull()
            noticeBoard.post(projectId, if (restored == null) str(R.string.outlaw_run_best_none) else str(R.string.outlaw_run_best_restored, restored.size))
        }
    }

    /** PB1-9 (RV-W1 S3): the « meilleur point » notice belongs to ONE project and is cleared by its next run. */
    private val noticeBoard = RunNoticeBoard()

    /** The newest notice (any project); [runNotice] keeps it to the project it belongs to. */
    val lastRunNotice: StateFlow<String?> = noticeBoard.notice

    /** [shown] (the collected [lastRunNotice]) when it belongs to [projectId], else null. */
    fun runNotice(projectId: String?, shown: String?): String? = noticeBoard.forProject(projectId, shown)

    /** The notice was read (or the person left it): it goes. */
    fun takeRunNotice(projectId: String) = noticeBoard.clear(projectId)

    // ── « Auto-amélioration » (H4 self-improvement; settings section) ──

    private val _selfImprove = MutableStateFlow<SelfImproveController?>(null)
    val selfImprove: StateFlow<SelfImproveController?> = _selfImprove.asStateFlow()

    /** Builds the controller off-main on the first look at the settings section. */
    fun ensureSelfImprove() {
        if (_selfImprove.value != null) return
        viewModelScope.launch {
            val (store, queue) = runCatching { harnessOnce.get() }.getOrNull() ?: return@launch
            if (_selfImprove.value != null) return@launch
            // RV-H4 SHOULD 2 / H4cSelfImproveTest: a kept change needs the person's own tap on the broker card.
            val improver = SelfImprover(store, benchPort(store), BrokerHarnessValidation(personPort))
            // F4 (audit B #41): the approval card's words in the person's language, no emoji.
            com.jarves.mh.outlaw.selfimprove.SelfImproveTexts.current = com.jarves.mh.outlaw.selfimprove.SelfImproveTexts.Texts(
                bench = { a, b, c, d -> str(R.string.f4_si_bench, a, b, c, d) },
                touchesTests = str(R.string.f4_si_touches_tests),
                validate = { h -> str(R.string.f4_si_validate, h) },
            )
            _selfImprove.value = SelfImproveController(
                store, queue, improver, viewModelScope, describe = ::describeOutcome,
                busyLine = { str(R.string.f4_si_busy) }, goneLine = { str(R.string.f4_si_gone) },
            )
        }
    }

    /**
     * Outlaw Studio's view of this harness (the `harness/` folder of `/workspace/outlaw-harness`): a file the agent
     * changes there becomes a queued proposal; `outlaw-studio test` runs « Tester maintenant » (bench, then the person's
     * card); nothing is kept without both.
     */
    val studioHarness: com.jarves.mh.atelier.StudioHarness = object : com.jarves.mh.atelier.StudioHarness {
        override suspend fun files(): Map<String, String> {
            val (store, _) = harnessOnce.get()
            val dir = store.activeDir()
            val active = com.jarves.mh.outlaw.selfimprove.HarnessSurface.files(dir).associateWith { java.io.File(dir, it).readText() }
            // beta3 chantier 5: while self-improvement is off, the agent's pending files stay in the folder (never deleted).
            return if (store.off) com.jarves.mh.atelier.StudioPending.store.overlay(active) else active
        }

        override fun refuse(rel: String, content: String?): String? = com.jarves.mh.outlaw.selfimprove.HarnessSurface.refuse(rel, content)

        override suspend fun propose(summary: String, files: Map<String, String?>): String {
            val (store, queue) = harnessOnce.get()
            if (store.off) {
                // beta3 chantier 5: kept PENDING (not deleted); the chat offers « Activer l'auto-amélioration & tester sur le banc ».
                val kept = com.jarves.mh.atelier.StudioPending.store.keep(summary, files)
                registerStudioActivation()
                return "gardé en attente (${kept.count} fichier(s)) : l’auto-amélioration est désactivée ; la carte « Activer l’auto-amélioration et tester sur le banc » est dans le chat. Rien n’est supprimé."
            }
            val p = com.jarves.mh.outlaw.selfimprove.Proposal(java.util.UUID.randomUUID().toString(), summary.take(200), files, evidence = "Outlaw Studio : fichiers modifiés par l’agent")
            return queue.add(p).fold(
                onSuccess = { _selfImprove.value?.refresh(); "proposition en attente (${queue.list().size}/3) : lance outlaw-studio test pour la noter sur le banc" },
                onFailure = { "refusée : ${it.message}" },
            )
        }

        /** beta3 chantier 5: one tap — self-improvement on, the pending files as ONE proposal, then the existing bench. */
        fun registerStudioActivation() {
            com.jarves.mh.atelier.StudioPending.activate = activate@{
                val (store, queue) = harnessOnce.get()
                val pending = com.jarves.mh.atelier.StudioPending.store.take() ?: return@activate "aucune proposition en attente"
                kotlinx.coroutines.withContext(Dispatchers.IO) { store.off = false }
                val p = com.jarves.mh.outlaw.selfimprove.Proposal(java.util.UUID.randomUUID().toString(), pending.summary.ifBlank { "Outlaw Studio" }.take(200), pending.files, evidence = "Outlaw Studio : fichiers gardés en attente pendant que l’auto-amélioration était désactivée")
                queue.add(p).fold(onSuccess = { _selfImprove.value?.refresh(); test() }, onFailure = { "refusée : ${it.message}" })
            }
        }

        override suspend fun test(): String {
            ensureSelfImprove()
            val c = kotlinx.coroutines.withTimeoutOrNull(30_000) { selfImprove.first { it != null } } ?: return "auto-amélioration indisponible"
            if (c.state.value.pending.isEmpty() && harnessOnce.get().second.list().isEmpty()) return "aucune proposition en attente"
            c.testNow().join()
            return c.state.value.lastResults.joinToString("\n").ifEmpty { "rien n’a été testé (un test tourne déjà ?)" }
        }

        override suspend fun undoLast(): String {
            val (store, _) = harnessOnce.get()
            return if (kotlinx.coroutines.withContext(Dispatchers.IO) { store.undoLast() }) { _selfImprove.value?.refresh(); "dernier changement du harnais annulé (version ${store.current})" } else "rien à annuler"
        }

        override suspend fun status(): String {
            val (store, queue) = harnessOnce.get()
            return "Auto-amélioration ${if (store.off) "désactivée" else "active"}, harnais version ${store.current}, ${queue.list().size} proposition(s) en attente"
        }
    }

    /** The person's broker as it is now; no broker = refused (never allowed). */
    private val personPort = ApprovalPort { ask ->
        vm.toolBackends.nativeApprovalPort()?.ask(ask) ?: ApprovalVerdict.Refused(RefusalReason.ERROR, "no approval broker")
    }

    /**
     * H4's BenchPort over HB's bench ([BenchHome.selfImprovePort]): real runs with the person's working key, only on
     * Wi-Fi + charger, opted in by turning « Auto-amélioration » on. Refused (never a partial score) otherwise.
     */
    private fun benchPort(store: HarnessStore): BenchPort = object : BenchPort {
        private suspend fun port() = withContextIO {
            val home = BenchHome.android(app, vm.toolBackends.linuxExec, profiles, optedIn = { !store.off }, harnessDir = { store.activeDir() })
                ?: throw BenchRefused(str(R.string.outlaw_selfimprove_no_linux))
            val key = keySource().resolve() ?: throw BenchRefused(str(R.string.outlaw_engine_no_key))
            val keys = keySource()
            home.selfImprovePort(
                profile = { profiles.profileFor(key.config) },
                provider = { HttpModelProvider(key.config, { a -> keys.secret(a) }, toolNamesFor = profiles::toolNamesFor) },
            )
        }

        override suspend fun manifest(): BenchManifest = port().manifest()
        override suspend fun score(harnessDir: File, split: BenchSplit, maxTasks: Int): BenchScore = port().score(harnessDir, split, maxTasks)
        override fun isFrozen(path: File): Boolean {
            val home = vm.toolBackends.linuxExec.guestHome()?.parentFile
            val dirs = buildList {
                add(File(app.filesDir, "bench"))
                add(File(app.filesDir, "outlaw-bench"))
                home?.let { add(File(it, "root/outlaw-bench")) }
            }
            val p = runCatching { path.canonicalFile }.getOrDefault(path.absoluteFile)
            return p.invariantSeparatorsPath.contains("/assets/outlaw/bench") ||
                dirs.any { d -> val c = runCatching { d.canonicalFile }.getOrDefault(d); p == c || p.startsWith(c) }
        }
    }

    /**
     * RV-H8b MUST 1: the native engine's side call for /compact and « Résumer et continuer »: the key a run would use
     * (same ranking), no tools, thinking off, wrapped by the project's budget meter (it parks at the cap like a run).
     * Throws when no key is usable or the model gave no complete answer (the chat says « résumé impossible »).
     */
    suspend fun sideQuery(projectId: String, prompt: String): String = withContextIO {
        val keys = keySource()
        val key = keys.resolve() ?: throw IllegalStateException(str(R.string.outlaw_engine_no_key))
        val http = HttpModelProvider(key.config, { a -> keys.secret(a) }, toolNamesFor = profiles::toolNamesFor)
        budgetedSummary(uxBudget, http, projectId, prompt, SIDE_QUERY_MAX_TOKENS)
    }

    private suspend fun <T> withContextIO(block: suspend () -> T): T = kotlinx.coroutines.withContext(Dispatchers.IO) { block() }

    private fun describeOutcome(o: SelfImprover.Outcome): String = when (o) {
        SelfImprover.Outcome.Off -> str(R.string.outlaw_selfimprove_outcome_off)
        is SelfImprover.Outcome.Refused -> str(R.string.outlaw_selfimprove_outcome_refused, o.why)
        is SelfImprover.Outcome.BenchTampered -> str(R.string.outlaw_selfimprove_outcome_tampered, o.why)
        is SelfImprover.Outcome.NotBetter -> str(R.string.outlaw_selfimprove_outcome_not_better, pct(o.heldOutBefore), pct(o.heldOutAfter))
        is SelfImprover.Outcome.Declined -> str(R.string.outlaw_selfimprove_outcome_declined)
        is SelfImprover.Outcome.Kept -> str(R.string.outlaw_selfimprove_outcome_kept)
        is SelfImprover.Outcome.Stale -> str(R.string.outlaw_selfimprove_outcome_stale)
    }

    private fun pct(d: Double) = "${Math.round(d * 100)} %"

    /**
     * The h6a seam (W1b, after h6a merged): the native engine is a RunHost engine. Its [OutlawEngineAdapter] is registered
     * through [RunHostImpl.registerAndRecover], so a native run SUBMITTED to the host (not a chat turn) that was live when
     * the process died resumes from its journal transcript — the acknowledged prompt is never re-sent and an approval is
     * never replayed (RV-H6a MUST 2). Chat turns of « Outlaw » are routed by origin and resume only through their chat
     * (VmRunHost.resumeRecovered; RV-H6a2 MUST 1): registering the adapter never starts them.
     * Called once by VmRunHost.start(), after the view model is built.
     */
    internal fun registerWithRunHost(host: RunHostImpl): OutlawEngineAdapter =
        registerNativeEngine(host, ::prepareSubmitted).also { UxLive.journal = host.journal }

    /** A submitted native run's engine: its project (waits for the projects to load after a restart), the person's key. */
    private suspend fun prepareSubmitted(spec: RunSpec): NativeRun {
        val project = withTimeoutOrNull(PROJECTS_WAIT_MS) { _state.map { s -> s.projects.firstOrNull { it.id == spec.projectId } }.first { it != null } }
            ?: throw NativeRunUnavailable(str(R.string.outlaw_engine_no_workspace), StopReason.UNKNOWN)
        trackRun(project.id, spec.runId)
        val run = factory.get().prepare(spec.runId, project.id, project.slug, project.kind, _state.value.provider, bridge.controls, bridge.andon)
        // §0.4: a queued or resumed run keeps the mode captured at submit unless the live mode is stricter (never Auto later).
        return run.copy(startMode = resumedStartMode(spec.startMode, run.startMode))
    }


    /** The « Clés » card's actions (paste a key → stored, then checked with one models-list call). */
    val keyActions: OutlawKeyActions
        get() = OutlawKeyActions(
            keys = keys.value,
            sharedGemini = sharedGemini.value,
            error = lastError.value,
            onAdd = { provider, secret -> addKey(provider, secret) },
            onRemove = { alias -> viewModelScope.launch { runCatching { keyStore().remove(alias) } } },
            // « Revérifier » (RV-H1b2 MUST 1c): one models-list call; the store writes the status it finds.
            onRecheck = { alias ->
                checking.value = checking.value + alias
                viewModelScope.launch {
                    try { runCatching { keyStore().check(alias) } } finally { checking.value = checking.value - alias }
                }
            },
            checking = checking.value,
        )

    /** Keys whose « Revérifier » is running (the card shows « Vérification… »). */
    val checking = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())

    private fun addKey(provider: ProviderId, secret: String) {
        val chars = secret.trim().toCharArray()
        viewModelScope.launch {
            val alias = runCatching { keyStore().put(provider, "", chars) }.getOrNull()
            if (alias == null) {
                lastError.value = str(R.string.outlaw_keys_saved_error)
                return@launch
            }
            lastError.value = null
            runCatching { keyStore().check(alias) }
        }
    }

    val lastError = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    companion object {
        /**
         * §0.4 (PB1-13, RV-W1 S6): the mode a submitted native run starts in when it is prepared (queued, or resumed after
         * process death): the mode captured at submit, unless the live project mode is stricter — never laxer.
         */
        internal fun resumedStartMode(submitted: ProjectApprovalMode, live: ProjectApprovalMode): ProjectApprovalMode =
            ToolPolicy.stricter(submitted, live)

        /**
         * PB1-12 (RV-H8c S2): the /compact summary on the native engine, through the session's [budget]. A call the guard
         * parks at the cap throws [com.jarves.mh.outlaw.ux.BudgetParkedException] with the park line (not a generic failure).
         */
        internal suspend fun budgetedSummary(
            budget: com.jarves.mh.outlaw.ux.BudgetGuard,
            inner: com.jarves.mh.outlaw.provider.ModelProvider,
            sessionKey: String,
            prompt: String,
            maxTokens: Int,
            model: String? = null,
        ): String {
            val wrapped = budget.wrap(inner, sessionKey)
            val summarizer = if (model == null) com.jarves.mh.outlaw.context.ProviderSummarizer(wrapped)
                else com.jarves.mh.outlaw.context.ProviderSummarizer(wrapped, model)
            val answer = summarizer.summarize(prompt, maxTokens)
            if (answer != null) return answer
            val why = budget.over(sessionKey)
            if (why != null && budget.meter(sessionKey).parked) {
                val t = com.jarves.mh.outlaw.ux.EngineTexts.current
                throw com.jarves.mh.outlaw.ux.BudgetParkedException("${t.park} ($why : ${budget.meter(sessionKey).line()})")
            }
            throw IllegalStateException("")
        }

        private const val PROJECTS_WAIT_MS = 30_000L
        /** The summary side call's answer cap (ContextCompaction keeps at most MAX_SUMMARY_CHARS of it). */
        private const val SIDE_QUERY_MAX_TOKENS = 4_096

        /** Registers the native engine's adapter with [host] and resumes the submitted native runs that waited for it. */
        internal fun registerNativeEngine(host: RunHostImpl, prepare: suspend (RunSpec) -> NativeRun): OutlawEngineAdapter =
            OutlawEngineAdapter(host.scope, host.journal, prepare, specFor = { id -> host.status(id)?.spec }).also(host::registerAndRecover)

        /** The providers the « Clés » card offers, Gemini first (the OpenAI-compatible custom endpoint needs « Clés & moteurs »). */
        val CARD_PROVIDERS = listOf(ProviderId.GEMINI, ProviderId.DEEPSEEK, ProviderId.ANTHROPIC, ProviderId.OPENAI, ProviderId.OPENROUTER, ProviderId.META)

        fun statusRes(status: KeyStatus): Int = when (status) {
            KeyStatus.OK -> R.string.outlaw_keys_status_ok
            KeyStatus.UNCHECKED -> R.string.outlaw_keys_status_unchecked
            KeyStatus.INVALID -> R.string.outlaw_keys_status_invalid
            KeyStatus.NO_QUOTA -> R.string.outlaw_keys_status_no_quota
            KeyStatus.UNREACHABLE -> R.string.outlaw_keys_status_unreachable
        }
    }
}

/** PB1-9 (RV-W1 S3): the last « Revenir au meilleur point » notice, keyed by the project it is about. */
internal class RunNoticeBoard {
    val notice = MutableStateFlow<String?>(null)
    @Volatile var projectId: String? = null
        private set

    @Synchronized fun post(projectId: String, text: String) {
        this.projectId = projectId
        notice.value = text
    }

    @Synchronized fun clear(projectId: String) {
        if (this.projectId != projectId) return
        this.projectId = null
        notice.value = null
    }

    fun forProject(projectId: String?, shown: String?): String? = shown?.takeIf { projectId != null && projectId == this.projectId }
}
