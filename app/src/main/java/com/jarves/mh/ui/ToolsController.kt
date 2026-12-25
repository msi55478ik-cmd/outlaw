package com.jarves.mh.ui

import com.jarves.mh.runtime.acp.asksThroughBroker
import android.app.Application
import com.jarves.mh.git.LinuxGitRepository
import com.jarves.mh.hooks.AgyHooksRepository
import com.jarves.mh.hooks.ApprovalGuard
import com.jarves.mh.hooks.ProjectTrust
import com.jarves.mh.hooks.ApprovalActionReceiver
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ApprovalNoticePlanner
import com.jarves.mh.hooks.ApprovalNotifier
import com.jarves.mh.hooks.ApprovalTarget
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.mcp.AgyMcpRepository
import com.jarves.mh.mcp.McpEngineServers
import com.jarves.mh.mcp.ProjectMcpRepository
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.tools.GitRepository
import com.jarves.mh.tools.HooksRepository
import com.jarves.mh.tools.McpRepository
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import com.jarves.mh.tools.impl.ProotLinuxExec
import com.jarves.mh.ui.tools.ToolsBackends
import java.io.File
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 0.4 L7: the backends behind lane D's MCP / hooks / git screens ([ToolsBackends]). Everything runs
 * inside the Linux environment; while it is not installed [ready] is false and the entries stay hidden.
 * Project keys are project ids (rootPath may be blank).
 */
internal class ToolsController(vm: MainViewModel) : VmPart(vm) {
    private val exec: LinuxExec by lazy { CachedAvailability(ProotLinuxExec(getApplication<Application>(), vm.installer)) }
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private var broker: ApprovalBroker? = null
    private val hooks = ConcurrentHashMap<String, AgyHooksRepository>()
    private val gits = ConcurrentHashMap<String, LinuxGitRepository>()
    private val projectMcps = ConcurrentHashMap<String, McpRepository>()
    /** 0.4 L8: approval notifications while the app is in the background. */
    private val appVisible = MutableStateFlow(true)
    private val noticePlanner = ApprovalNoticePlanner()
    private val notifier by lazy { ApprovalNotifier(getApplication<Application>()) { broker?.dir } }

    val mcp: McpRepository by lazy {
        AgyMcpRepository(
            exec,
            agyPath = { if (vm.installer.isAgentInstalled(AgentKind.ANTIGRAVITY)) RuntimeInstaller.AGY_GUEST_PATH else null },
            // v22-mcp: « Tester » of a Connecteurs › MCP / Composio entry resolves its Coffre key in the app's own client.
            vaultProbe = { s -> vm.outlaw.mcpPool().probe(s, getApplication<Application>().cacheDir, McpEngineServers.GUEST_HOME) },
        )
    }

    /** Re-reads whether Linux is installed (IO); call at start and after setup/upgrade. */
    fun refreshReady() {
        viewModelScope.launch { prepare() }
    }

    private val prepareLock = kotlinx.coroutines.sync.Mutex()

    /**
     * Same as [refreshReady], awaited; the first time a broker starts in this process it returns the approval
     * requests orphaned by the previous process (1.0 process death), already answered "deny" and removed.
     */
    suspend fun prepare(): List<ApprovalProtocol.Pending> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        prepareLock.lock()
        try {
            val home = exec.guestHome()
            var orphans = emptyList<ApprovalProtocol.Pending>()
            if (home != null && broker == null) {
                val dir = File(home, ApprovalProtocol.HOME_DIR)
                orphans = runCatching { ApprovalBroker.drainOrphans(dir, processStartedAt()) }.getOrDefault(emptyList())
                // SEC-P5 (P5): the « Toujours » lists live in app-private storage; the old guest lists are dropped once.
                val allowStore = File(getApplication<Application>().filesDir, "approvals-allow")
                // ARCH-H (RV-125b #3): opened from the rootfs down, no link followed on the way.
                runCatching { com.jarves.mh.hooks.ApprovalAllowMigration.run(dir, allowStore, anchor = home.parentFile) }
                // AGYCUT2: Outlaw's safe list passes only while « Mode strict » is off, read at each request.
                val prefs = com.jarves.mh.data.AppPreferences(getApplication<Application>())
                // Guest paths /workspace/<x>/… → the project's host folder (bind-mounted), else the rootfs.
                val rootfs = home.parentFile
                val resolve: (String) -> File? = { p ->
                    val parts = p.removePrefix("/").split('/')
                    if (parts.size < 2 || parts[0] != "workspace" || parts[1].isBlank() || parts[1].startsWith(".")) null
                    else {
                        val project = _state.value.projects.firstOrNull { it.slug == parts[1] }
                        val base = project?.let { runCatching { vm.projectWorkspaceRoot(it) }.getOrNull() } ?: rootfs?.let { File(it, "workspace/${parts[1]}") }
                        base?.let { File(it, parts.drop(2).joinToString("/")) }
                    }
                }
                // beta3 2b: the hook's 0 ms fast path follows the same switch as the safe list (Mode strict off = on).
                com.jarves.mh.hooks.ApprovalProtocol.fastPathOn = { !prefs.approvalStrictMode }
                // Approvals rework (Guest 2026-10-26 10:18Z): each request is judged by its project's level (Prudent / Auto /
                // Libre, the running agent's override first); an unknown slug stays « Prudent ».
                val levelFor: (String) -> com.jarves.mh.hooks.ApprovalLevel = { slug ->
                    _state.value.projects.firstOrNull { it.slug == slug }
                        ?.let { p -> runCatching { vm.approvalLevelFor(p.id, com.jarves.mh.hooks.ApprovalLevelOverrides.get(slug)) }.getOrNull() }
                        ?: com.jarves.mh.hooks.ApprovalLevel.PRUDENT
                }
                broker = ApprovalBroker(
                    dir, allowStore = allowStore, safeListOn = { !prefs.approvalStrictMode }, resolveGuestPath = resolve,
                    levelFor = levelFor,
                    mcpReadOnly = { name -> com.jarves.mh.hooks.McpReadOnlyRegistry.isReadOnly(name) },
                    // 0.1.1 F: writing inside a known project never asks — but in Plan (it only reads and proposes).
                    editsFree = { slug ->
                        _state.value.projects.firstOrNull { it.slug == slug }
                            ?.let { p -> runCatching { vm.approvalChoiceFor(p.id) != com.jarves.mh.hooks.ApprovalChoice.PLAN }.getOrNull() } ?: false
                    },
                ).also {
                    it.setActive(false)
                    it.start(viewModelScope)
                    watchNotices(it)
                    pollOnlyDuringGuardedRuns(it)
                }
                broker?.let { b -> runCatching { startAtelier(home, b) } }
            }
            _ready.value = home != null
            orphans
        } finally {
            prepareLock.unlock()
        }
    }

    /**
     * Atelier level 1: the guest half of `outlaw_config` (Antigravity's MCP server + its agy config entry) and the app
     * bridge that answers it. Writes go through the same broker card (« Demander »), never applied by the guest.
     */
    private var atelierBridge: com.jarves.mh.atelier.AtelierBridge? = null

    private fun startAtelier(home: File, b: ApprovalBroker) {
        if (atelierBridge != null) return
        val app = getApplication<Application>()
        val atelier = com.jarves.mh.atelier.Atelier.get(app, com.jarves.mh.ui.theme.AtelierThemeApply::readabilityProblems)
        home.parentFile?.let { rootfs ->
            runCatching {
                val script = app.assets.open(com.jarves.mh.atelier.AtelierGuest.SCRIPT_ASSET).use { it.readBytes().decodeToString() }
                com.jarves.mh.atelier.AtelierGuest.ensure(rootfs, home, script)
            }
        }
        val gate = com.jarves.mh.outlaw.tool.ToolGate(com.jarves.mh.outlaw.tool.BrokerApprovalPort(b.dir, b))
        val bridge = com.jarves.mh.atelier.AtelierBridge(
            File(home, com.jarves.mh.atelier.AtelierBridge.GUEST_DIR), atelier.ops, gate,
            modeFor = { slug ->
                _state.value.projects.firstOrNull { it.slug == slug }?.let { p -> runCatching { vm.approvalsFor(p.id) }.getOrNull() }
                    ?: com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER
            },
        )
        atelierBridge = bridge
        bridge.start(viewModelScope)
        viewModelScope.launch { vm.sessions.running.collect { session -> bridge.setActive(session != null) } }
        // Outlaw Studio in the workspace (/workspace/outlaw-harness and the running project's .outlaw-harness): hot after
        // every change, the agent's edits there validated + shown on the card, and the live long-task logs.
        val runningProject = vm.sessions.running.map { it?.project?.id }.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, null)
        atelier.attachWorkspace(File(app.filesDir, "workspaces"), viewModelScope, runningProject, bridge, vm.outlaw.studioHarness)
    }

    /** Minor 11: the broker polls only while a turn runs in a project where approvals are on. */
    private fun pollOnlyDuringGuardedRuns(b: ApprovalBroker) {
        viewModelScope.launch {
            vm.sessions.running.collect { session ->
                // 0.4.3: a Claude Code run always asks through the broker, whatever the approvals switch says.
                val on = session != null && (session.state.value.agentKind.asksThroughBroker || kotlinx.coroutines.withContext(Dispatchers.IO) {
                    exec.guestHome() ?: return@withContext false
                    // A2: the project's 0.5 mode decides (the ONLY source); an unreadable state polls (fail closed).
                    runCatching { vm.approvalsFor(session.project.id).approvalHook }.getOrDefault(true)
                })
                b.setActive(on)
                if (on) runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { b.pollOnce() } }
            }
        }
    }

    private fun processStartedAt(): Long =
        System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime())

    fun appVisible(visible: Boolean) { appVisible.value = visible }

    private fun watchNotices(b: ApprovalBroker) {
        ApprovalActionReceiver.onAnswered = { id -> noticePlanner.answered(id) }
        viewModelScope.launch {
            combine(b.pending, appVisible) { pending, visible -> pending to visible }.collect { (pending, visible) ->
                notifier.execute(noticePlanner.update(pending, visible, ::noticeTarget))
            }
        }
    }

    /** The notification opens the chat that runs in the request's project (else the open one). */
    private fun noticeTarget(slug: String): ApprovalTarget? {
        val st = _state.value
        val p = st.projects.firstOrNull { it.slug == slug } ?: return null
        val running = vm.sessions.running.value?.takeIf { it.project.id == p.id }?.chatId
        val chat = running ?: st.activeChatId.takeIf { st.activeProject?.id == p.id }
        return ApprovalTarget(p.id, chat)
    }

    fun backends(ready: Boolean): ToolsBackends =
        if (!ready) ToolsBackends() else ToolsBackends(mcp = mcp, hooks = ::hooksFor, git = ::gitFor, projectMcp = ::projectMcpFor)

    private fun project(key: String): Project? = _state.value.projects.firstOrNull { it.id == key || (it.rootPath.isNotBlank() && it.rootPath == key) }

    /** 0.4.1 m12: where the approval choice lives, in the app's private files (never inside Linux). */
    private fun approvalModeDir(): File = File(getApplication<Application>().filesDir, "approval-mode")

    /** Approvals rework: every project's « Toujours pour ce projet » rules (Réglages › Approbations); empty before the broker is up. */
    fun alwaysRules(): Map<String, List<com.jarves.mh.hooks.ApprovalProtocol.AllowEntry>> = broker?.allAllowed().orEmpty()

    /** Approvals rework: revoke one « Toujours » rule; the card comes back for that action. */
    fun revokeAlways(slug: String, display: String) {
        broker?.forget(slug, display)
    }

    /** Approvals rework: what the levels let through or hard-denied without a card (« Fait automatiquement »); null before the broker is up. */
    fun autoRan(): kotlinx.coroutines.flow.StateFlow<List<ApprovalBroker.AutoRan>>? = broker?.autoRan

    fun hooksFor(key: String): HooksRepository? {
        val p = project(key) ?: return null
        val b = broker ?: return null
        return hooks.getOrPut(p.id) {
            AgyHooksRepository(
                p.slug, vm.projectWorkspaceRoot(p), { exec.guestHome() }, b, viewModelScope, appModeDir = approvalModeDir(),
                // A2: the 0.5 mode is the only approvals source; the app record and the Linux flag mirror it.
                mode = { vm.approvalsFor(p.id) },
                setMode = { m -> vm.setProjectApprovals(p.id, m) },
            )
        }
    }

    /**
     * Lane S3b: the project's own MCP servers (`<project>/.outlaw/mcp.json`). Saving one from the app is the person's
     * consent for that exact command; « Tester » runs the native engine's own client in the project's Linux folder.
     */
    fun projectMcpFor(key: String): McpRepository? {
        val p = project(key) ?: return null
        return projectMcps.getOrPut(p.id) {
            val root = vm.projectWorkspaceRoot(p)
            val guest = vm.projectGuestRoot(p)
            ProjectMcpRepository(root, McpEngineServers.consentStore(getApplication<Application>().filesDir)) { s ->
                vm.outlaw.mcpPool().probe(s, root, guest)
            }
        }
    }

    fun gitFor(key: String): GitRepository? {
        val p = project(key) ?: return null
        return gits.getOrPut(p.id) {
            LinuxGitRepository(
                exec,
                ExecDir(vm.projectWorkspaceRoot(p), vm.projectGuestRoot(p)),
                identity = ::gitIdentity,
                ghPath = RuntimeInstaller.GITHUB_CLI_GUEST_PATH.takeIf { exec.guestHome()?.let { h -> File(h, ".local/bin/gh").exists() } == true },
            )
        }
    }

    /** Commit identity when git has none: the signed-in Google account. */
    private fun gitIdentity(): Pair<String, String>? {
        val email = vm.preferences.antigravityAccountEmail.takeIf { it.isNotBlank() } ?: return null
        val name = email.substringBefore('@').split('.', '_', '-').filter { it.isNotBlank() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
        return name.ifBlank { email } to email
    }

    /**
     * 0.4.3: before a Claude Code launch. Claude's hook asks through the broker, so the broker must exist; returns
     * null when it does, else why the turn can't start (it would otherwise wait on nobody, then deny).
     */
    suspend fun checkClaudeApprovals(): String? {
        if (broker == null) prepare()
        return if (broker == null) "approval broker unavailable (Linux home not ready)" else null
    }

    /** H1b: the Linux exec the native engine's tools run through (PRoot; availability cached). */
    internal val linuxExec: LinuxExec get() = exec

    /**
     * H1b: the « Demander » port of the native engine over the live broker (same cards, notifications, unlock and
     * « Toujours » list as Claude's), or null when the broker is not up: then no native run starts (never an allow).
     */
    suspend fun nativeApprovalPort(): com.jarves.mh.outlaw.tool.ApprovalPort? {
        if (broker == null) prepare()
        val b = broker ?: return null
        return com.jarves.mh.outlaw.tool.BrokerApprovalPort(b.dir, b)
    }

    /**
     * W1: the native `ask_user` card for [slug] over the broker's andon question files (the card `outlaw-ask` gets).
     * Before the broker exists, a host that gets no answer (the tool then says the person did not answer).
     */
    fun nativeQuestionHost(slug: String): com.jarves.mh.outlaw.tool.mcp.OutlawMcpHost {
        val b = broker
        return if (b != null) com.jarves.mh.outlaw.tool.BrokerQuestionHost(b.dir, slug, b)
        else com.jarves.mh.outlaw.tool.BrokerQuestionHost(java.io.File(getApplication<Application>().cacheDir, "no-broker"), slug, waitMs = 0)
    }

    /** H1b: a person's tap forwarded to the broker (the native bridge's answer sink); false when no broker or already answered. */
    fun answerApproval(id: String, allow: Boolean): Boolean = broker?.answer(id, allow) ?: false

    /** The Valider watchdog's question: is this project's agent waiting on the person, not stuck? */
    fun awaitingApproval(project: Project): Boolean = broker?.pending?.value?.any { it.slug == project.slug } == true

    /**
     * R4-M4: before an agy launch. Returns null when the turn may start (approval off, guard intact or put back),
     * else why it can't. Logs a repair.
     */
    suspend fun checkApprovalGuard(project: Project): String? {
        if (broker == null) prepare()
        val repo = hooksFor(project.id) as? AgyHooksRepository ?: return null
        return when (val st = repo.ensureGuard()) {
            is ApprovalGuard.Status.Failed -> st.reason
            is ApprovalGuard.Status.Repaired -> { com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "task", "approval guard repaired: ${st.what.joinToString()}"); null }
            else -> null
        }
    }

    private val _trustRequest = MutableStateFlow<ProjectTrust.Request?>(null)
    /** FL4 minor 9: the project hooks waiting for "Faire confiance à ce projet ?" (lane D renders it). */
    val trustRequest: StateFlow<ProjectTrust.Request?> = _trustRequest.asStateFlow()

    /** Before an agy launch: null when the project's own hooks are trusted (or there are none). */
    suspend fun checkProjectTrust(project: Project): ProjectTrust.Request? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        // Critic 5 m11: an error while checking is not "nothing to trust": the turn waits and the person is asked.
        val req = ProjectTrust.failClosed(project.id, project.slug) {
            ProjectTrust.check(exec.guestHome(), vm.projectWorkspaceRoot(project), project.id, project.slug)
        }
        _trustRequest.value = req
        req
    }

    /** "Faire confiance": trusts the hooks as they are now; the person then retries the turn. */
    fun trustProject(projectId: String) {
        val p = project(projectId) ?: return
        viewModelScope.launch(Dispatchers.IO) {
            // m11: a trust that cannot be written leaves the request up (the next turn asks again), never a crash.
            runCatching { exec.guestHome()?.let { ProjectTrust.trustCurrent(it, vm.projectWorkspaceRoot(p), p.slug) } }
            _trustRequest.value = null
        }
    }

    fun dismissTrust() { _trustRequest.value = null }

    /**
     * A2: [projectId]'s 0.5 mode changed: agy's hook installation and mirror follow it now (a switch to Auto refuses
     * whatever waits; it never approves it). Other engines read the store at each tool call.
     */
    suspend fun applyApprovalMode(projectId: String) {
        (hooksFor(projectId) as? AgyHooksRepository)?.applyMode()
        // RV-S4 SHOULD-2: a mode that now asks starts the broker at once if this project's turn is running (the
        // running-session collector only re-evaluates on the next session change). This only ever turns polling on.
        val b = broker ?: return
        val s = vm.sessions.running.value ?: return
        if (s.project.id != projectId) return
        val asks = kotlinx.coroutines.withContext(Dispatchers.IO) {
            exec.guestHome() != null && runCatching { vm.approvalsFor(projectId).approvalHook }.getOrDefault(true)
        }
        if (asks) {
            b.setActive(true)
            runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { b.pollOnce() } }
        }
    }

    /** A run ended: nothing may stay held for it (a killed agy leaves its hook waiting otherwise). */
    fun runEnded(project: Project) {
        broker?.denyAll(project.slug, "The run ended before the user answered.")
    }

    fun clear() {
        notifier.execute(noticePlanner.update(emptyList(), appVisible = true) { null })
        ApprovalActionReceiver.onAnswered = null
        broker?.stop()
    }

    /** [LinuxExec.available] checks the rootfs on disk; once true it stays true for 30 s. */
    private class CachedAvailability(private val inner: LinuxExec) : LinuxExec by inner {
        @Volatile private var okUntil = 0L
        override fun available(): Boolean {
            if (System.currentTimeMillis() < okUntil) return true
            val ok = inner.available()
            if (ok) okUntil = System.currentTimeMillis() + 30_000
            return ok
        }
        override fun guestHome(): File? = if (available()) inner.guestHome() else null
    }
}
