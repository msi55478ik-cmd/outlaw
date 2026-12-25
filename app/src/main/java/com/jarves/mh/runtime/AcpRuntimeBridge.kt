package com.jarves.mh.runtime

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.hooks.ApprovalDefaults
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.runtime.acp.AcpEngineProfile
import com.jarves.mh.runtime.acp.AcpFileTailTransport
import com.jarves.mh.runtime.acp.AcpHomeFiles
import com.jarves.mh.runtime.acp.AcpLaunch
import com.jarves.mh.runtime.acp.AcpPermissionGate
import com.jarves.mh.runtime.acp.AcpTurnEvent
import com.jarves.mh.runtime.acp.AcpTurnRunner
import com.jarves.mh.ui.AppStrings
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext

/**
 * [RuntimeBridge] for an ACP engine (Cursor `agent acp`, GitHub `copilot --acp`): one agent process per turn inside
 * the Linux guest, driven by [AcpTurnRunner]. Every permission request goes through [AcpPermissionGate] onto the
 * shared approval broker, with the project's mode computed by the Claude rule (« Demander » unless the person chose
 * Auto for this project; a plan run never widens to Auto).
 */
class AcpRuntimeBridge(
    private val context: Context,
    private val profile: AcpEngineProfile,
    /** A token the person saved for this engine (CURSOR_API_KEY / COPILOT_GITHUB_TOKEN), or null (CLI login). */
    private val tokenFor: (AcpEngineProfile) -> String?,
    private val approvalModeFor: (projectId: String, override: AgyMode?) -> ProjectApprovalMode = { _, _ -> ApprovalDefaults.NEW_PROJECT_MODE },
    /** v22-gem: the model id picked for this engine (only read when the profile has a [AcpEngineProfile.modelFlag]). */
    private val modelFor: (AcpEngineProfile) -> String? = { null },
) : RuntimeBridge {
    private val installer = RuntimeInstaller(context)
    private val checkpoints = WorkspaceCheckpoints(context.filesDir, context)
    private val eventBus = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
    override val events: Flow<RuntimeEvent> = eventBus
    private val finishedSessions = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var activeProcess: Process? = null
    @Volatile private var activeRunner: AcpTurnRunner? = null
    @Volatile private var activeSessionId: String? = null
    @Volatile private var userStopRequested = false
    @Volatile private var nextTurnOverride: Pair<String, AgyMode>? = null
    /** B4H2: a routine's own model for the next turn of a project (its launch line only; the saved model is untouched). */
    @Volatile private var nextTurnModel: Pair<String, String?>? = null

    /**
     * v22-gem (critic R1 S7): the last context each live agent process reported (used, window). A warm turn runs in the
     * same CLI session, so its last report is still that session's context and seeds the pill; a fresh process starts
     * with nothing (the pill stays hidden until it reports).
     */
    private val lastReported = java.util.WeakHashMap<Process, LongArray>()

    /** v2k: this engine's agent kept warm between messages of one chat, with its ACP session (UNVERIFIED on a real phone). */

    /** v21 (critic v2k R3 S4): TEST-ONLY spawn seam ([CliBridgeTestSeam]); always null in the app. */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var testSeam: CliBridgeTestSeam? = null

    private val warmPool = CliWarmPool<AcpWarmSession>(profile.engineId).also { pool ->
        pool.rememberVerdicts(
            PrefsCliWarmVerdicts(context.getSharedPreferences(PrefsCliWarmVerdicts.FILE, Context.MODE_PRIVATE), profile.engineId),
        ) { profile.installDisplay + "\u0000" + profile.launch.joinToString("\u0000") }
        WarmCliSessions.register(pool, this)
    }

    /** v2k: ends the warm agent, if any (engine switch, sign-out, token delete, memory trim). */
    fun shutdownWarmSession() = warmPool.shutdown()

    /** v2k (Android 14+ BACKGROUND): ends the warm agent only if idle for at least [idleMillis]. */
    fun shutdownWarmSessionIfIdle(idleMillis: Long): Boolean = warmPool.shutdownIfIdleFor(idleMillis)

    /** « Exécuter le plan »: the next turn of [projectId] runs in [mode] (mapped by the Claude rule, never wider). */
    fun overrideNextTurn(projectId: String, mode: AgyMode?) {
        nextTurnOverride = mode?.let { projectId to it }
    }

    /**
     * B4H2: the next turn of [projectId] launches with [model] (a routine's own) instead of [modelFor]'s saved one; null =
     * the saved one. Read once, by that turn.
     */
    fun modelForNextTurn(projectId: String, model: String?) {
        nextTurnModel = projectId to model?.trim()?.takeIf { it.isNotEmpty() }
    }

    override suspend fun startSession(
        projectId: String,
        projectSlug: String,
        projectKind: ProjectKind,
        prompt: String,
        conversationHistory: List<ChatMessage>,
        provider: ProviderProfile,
    ): String = StoppableStart.io(onStop = { requestStop() }, onBegin = { userStopRequested = false }) {
        // v2k (critic R1 M1, R2 S2): read before any secret is: a shutdown (sign-out, key delete, engine switch…) landing
        // anywhere in this turn means its process is never parked.
        val warmEpoch = warmPool.turnEpoch()
        // Critic R2 S1 / R3 S2: the warm session this turn took from the pool, until it is parked again; shut at the end
        // of the turn otherwise (whatever ended it, an exception in the liveness check included).
        var takenWarm: CliWarmHandle? = null
        // B4H2: taken whatever happens next, so a routine's model never outlives its own turn.
        val turnModel = nextTurnModel?.takeIf { it.first == projectId }
        nextTurnModel = null
        val sessionId = UUID.randomUUID().toString()
        activeSessionId = sessionId
        eventBus.emit(RuntimeEvent.SessionStarted(sessionId))
        // RV-ACP S3/S4: this turn's output (the whole ACP stream: file contents, diffs) and the agent's stderr are
        // deleted when the turn ends, whatever the outcome.
        var turnOutput: File? = null
        var turnStderr: File? = null
        var turnSecret: String? = null
        runCatching {
            RuntimeTaskController.stopAction = { requestStop() }
            startForeground(projectSlug)
            val seam = testSeam
            check(seam != null || installer.isAgentInstalled(profile.kind)) {
                "${profile.displayName} is not installed. Open Settings → Coding agent to install it."
            }
            val installed = seam?.installed ?: installer.installedRuntime()
            val override = nextTurnOverride?.takeIf { it.first == projectId }?.second
            nextTurnOverride = null
            // Any failure to read the mode falls back to « Demander » (broker-routed, no answer = refused).
            val mode = runCatching { approvalModeFor(projectId, override) }.getOrDefault(ApprovalDefaults.NEW_PROJECT_MODE)
            val workspace = checkpoints.ensureWorkspace(projectId)
            checkpoints.createCheckpoint(projectId, workspace)
            val before = checkpoints.snapshot(workspace)
            val guestWorkspacePath = "/workspace/$projectSlug"
            val environment = LinkedHashMap(profile.environment)
            val token = tokenFor(profile)
            turnSecret = token
            // beta-4 F3 (Gemini critic M1): a key engine with no saved key never starts — it would otherwise fail in the CLI's
            // English, or quietly sign in with a GEMINI_API_KEY from the project's .env (someone else's account).
            if (com.jarves.mh.runtime.acp.AcpTurnTexts.keyMissing(profile, token)) error(AppStrings.get(context, R.string.f3_acp_key_missing, profile.displayName))
            token?.takeIf { it.isNotBlank() }?.let { environment[profile.tokenEnv] = it }
            val home = File(installed.rootfs, "root")
            // 0.2.6 item 4: the built-in UI/UX skill (flawless-ui-ux, offline copy) in this engine's own skill folder.
            BuiltinUiSkill.forGuest(context, installed.rootfs, listOf(profile.engineId))
            // v22-gem (critic R1 S1): a guest state that would switch Outlaw's policy off stops the engine before it starts.
            // beta-4 F3 (critic S4): said in the person's language; the guest path goes to the log only.
            profile.guestPreflight?.invoke(installed.rootfs)?.let { foreign ->
                Log.w("AcpBridge", "${profile.engineId} foreign system policy: $foreign")
                error(AppStrings.get(context, R.string.f3_acp_policy_blocked, profile.displayName))
            }
            // v22-gem: the engine's own settings / policy files (Gemini CLI), rewritten before every launch; a file that
            // could not be written (critic R1 S5: a symlinked path) stops the turn, never a launch on stale settings.
            val unwritten = AcpHomeFiles.write(home, profile.homeFiles)
            val uncleared = AcpHomeFiles.clear(home, profile.homeDirsCleared)
            if (unwritten.isNotEmpty() || uncleared.isNotEmpty()) Log.w("AcpBridge", "${profile.engineId} home files not written: ${unwritten.size}, not cleared: ${uncleared.size}")
            check(unwritten.isEmpty() && uncleared.isEmpty()) { AppStrings.get(context, R.string.f3_acp_settings_unwritable, profile.displayName) }
            // v22-gem: the model the person picked for this engine, as a launch flag (null = the CLI's own default).
            // B4H2: a routine's own model for this turn first (« auto » = no flag, the CLI routes itself).
            val launchModel = turnModel?.second ?: runCatching { modelFor(profile) }.getOrNull()
            val launchArgs = AcpHomeFiles.launchWithModel(profile, launchModel)
            usageModel = launchModel ?: "auto"
            // Resolved once, when the session's MCP servers are first needed (the warm key or session/new).
            val mcpResolved by lazy {
                runCatching {
                    val store = com.jarves.mh.mcp.McpEngineServers.consentStore(context.filesDir)
                    com.jarves.mh.mcp.McpEngineServers.acpServers(
                        // v2f: + Outlaw's built-in send_file (the agent hands the person a file as a card).
                        com.jarves.mh.mcp.OutlawFilesMcp.with(
                            home,
                            // v22-mcp: never a server carrying a Coffre handle (the bridge carries those).
                            com.jarves.mh.mcp.McpEngineServers.forEngine(
                                com.jarves.mh.mcp.McpEngineServers.resolve(home, workspace) { com.jarves.mh.outlaw.tool.mcp.ProjectMcpConsent.rememberedIn(store, workspace, it) },
                                null,
                            ),
                        ),
                    )
                }
            }
            // v22-mcp: the app's `outlaw` bridge (connectors, presets, Coffre-handle servers) through the stdio relay — the
            // agent's HTTP support is not known before session/new. It asks the person itself, so it goes in every mode.
            val bridgeResolved by lazy {
                runCatching {
                    com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.current?.endpoint(com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.contextFor(projectId, projectSlug, workspace, guestWorkspacePath), com.jarves.mh.outlaw.tool.mcp.BridgeTokens.acp(profile.engineId))
                        ?.let { com.jarves.mh.mcp.OutlawBridgeRelay.stdio(home, it) }
                        ?.let { com.jarves.mh.mcp.McpEngineServers.acpServers(listOf(it)) } ?: org.json.JSONArray()
                }.getOrDefault(org.json.JSONArray())
            }
            val gate = AcpPermissionGate(
                approvalsDir = File(installed.rootfs, "root/${ApprovalProtocol.HOME_DIR}"),
                slug = projectSlug,
                engine = profile.engineId,
                mode = { mode },
                readOnlyTools = profile.readOnlyToolIds,
                knownSafeShellUnasked = profile.knownSafeShellUnasked,
                planReadOnly = profile.planReadOnly,
                resolveGuestPath = { path -> AcpGuestPaths.resolve(path, guestWorkspacePath, workspace, installed.rootfs) },
            )
            val emitTo: suspend (AcpTurnEvent) -> Unit = { event -> emit(sessionId, event) }

            // v2k: this chat's warm agent, when its ACP session already holds exactly this chat's user side and it runs
            // with the same token, mode, MCP servers and project. Its liveness is checked before the message goes.
            val sessionServers = AcpTurnRunner.sessionMcpServers(profile, mode, { mcpResolved.getOrThrow() }, { bridgeResolved }).toString()
            val warmKey = CliWarmPool.key(projectId, profile.engineId, "", mode.name, environment, projectSlug, sessionServers, launchArgs.joinToString("\u0000"))
            val taken = warmPool.take(warmKey, ClaudeCliInvocation.fingerprintBefore(projectId, profile.engineId, conversationHistory))
            takenWarm = taken
            val warm = taken?.takeIf { session -> pingWarm(session) }
            if (warm == null) takenWarm = null // a silent one was already shut by confirm()
            val keepAlive = warm != null || !warmPool.warmUnsupported
            val result: com.jarves.mh.runtime.acp.AcpTurnResult
            val runner: AcpTurnRunner
            val process: Process
            if (warm != null) {
                process = warm.process
                activeProcess = process
                turnOutput = warm.outputFile
                turnStderr = warm.stderrFile
                runner = AcpTurnRunner(
                    profile = profile,
                    transport = warm.link.transport,
                    gate = gate,
                    mode = { mode },
                    emit = emitTo,
                    stderrTail = { AcpLaunch.tail(warm.stderrFile) },
                    keepAlive = true,
                )
                activeRunner = runner
                if (userStopRequested) runner.cancel()
                // v22-gem (critic R1 S7): the same CLI session, so its last report is still its context.
                if (profile.reportsContext) synchronized(lastReported) { lastReported[process]?.copyOf() }?.let { (used, size) ->
                    com.jarves.mh.v2arch.coordinator.TelemetryHub.reportContext(sessionId, used, size)
                }
                // The ACP session already holds the chat: only the new message goes.
                result = runner.runWarm(warm.link, prompt)
            } else {
                val stderrGuest = "/root/$ACP_LOG_DIR/stderr-${profile.engineId}-${sessionId.take(12)}.log"
                val stderrHost = File(installed.rootfs, stderrGuest.removePrefix("/")).also { it.parentFile?.mkdirs(); it.delete() }
                turnStderr = stderrHost
                environment[AcpLaunch.STDERR_ENV] = stderrGuest
                // A stop during the warm wait spawns nothing (AgyStoppedBeforeSpawn ends the turn as « Stopped by user »).
                process = warmPool.freshUnlessStopped({ userStopRequested }) {
                    val launch = AcpLaunch.withSeparateStderr(launchArgs)
                    seam?.spawn?.invoke(launch, environment) ?: installer.process(
                        installed.proot,
                        installed.rootfs,
                        workspace,
                        environment,
                        launch,
                        guestWorkspacePath = guestWorkspacePath,
                    )
                }
                activeProcess = process
                val native = process as? FileOutputProcess ?: error("Unsupported Android runtime process")
                turnOutput = native.outputFile
                runner = AcpTurnRunner(
                    profile = profile,
                    transport = AcpFileTailTransport(native.outputFile, process.outputStream, isAlive = { process.isAlive }),
                    gate = gate,
                    mode = { mode },
                    emit = emitTo,
                    stderrTail = { AcpLaunch.tail(stderrHost) },
                    mcpServers = { mcpResolved.getOrThrow() },
                    bridgeServers = { bridgeResolved },
                    keepAlive = keepAlive,
                )
                activeRunner = runner
                if (userStopRequested) runner.cancel()
                result = runner.run(guestWorkspacePath, buildPrompt(prompt, conversationHistory))
            }
            val kept = runner.keptLink
            if (kept != null && !userStopRequested && process.isAlive && !warmPool.warmUnsupported) {
                val session = warm ?: AcpWarmSession(
                    key = warmKey,
                    process = process,
                    link = kept,
                    outputFile = turnOutput,
                    stderrFile = turnStderr,
                )
                session.conversation = ClaudeCliInvocation.fingerprint(projectId, profile.engineId, ClaudeCliInvocation.userParts(conversationHistory))
                if (warm != null) warmPool.markWorks()
                // The parked agent owns its output and stderr files now (deleted when it is shut down).
                turnOutput = null
                turnStderr = null
                activeProcess = null
                activeRunner = null
                takenWarm = null
                warmPool.park(session, warmEpoch)
            } else {
                kept?.close("Turn ended")
                stopProcess(process, graceMs = 1_500L)
            }
            val changed = checkpoints.changedFiles(workspace, before)
            if (changed.isNotEmpty()) {
                checkpoints.saveChangedPaths(projectId, changed)
                eventBus.emit(RuntimeEvent.FilesChanged(sessionId, checkpoints.buildChangeDetails(projectId, workspace, checkpoints.readChangedPaths(projectId))))
            }
            when {
                result.stoppedUnasked != null -> error(AppStrings.get(context, R.string.acp_stopped_unasked, profile.displayName, result.stoppedUnasked))
                userStopRequested || result.cancelled -> error("Stopped by user")
                // beta-4 F3: a refused key or a spent quota is said in the person's language, not in the provider's JSON.
                result.providerError != null -> error(
                    AppStrings.get(context, com.jarves.mh.runtime.acp.AcpTurnTexts.providerErrorRes(result.providerError), profile.displayName),
                )
                result.failure != null -> error(result.failure)
            }
            if (finishedSessions.add(sessionId)) eventBus.emit(RuntimeEvent.SessionCompleted(sessionId))
            finishForeground(true, projectSlug, AppStrings.get(context, R.string.rt_bridge_finished_in, profile.displayName, projectSlug))
        }.onFailure { error ->
            // SEC-P5e (RV-125 #6): never the throwable (an agent's failure text can echo the prompt); class only.
            Log.e("AcpBridge", "${profile.engineId} session failed: ${error.javaClass.simpleName}")
            // beta-4 F3 (Gemini critic S1): the chat and the lock-screen notification never carry the key.
            val message = com.jarves.mh.runtime.acp.AcpTurnTexts.scrub(error.message ?: error.javaClass.simpleName, listOf(turnSecret))
            if (finishedSessions.add(sessionId)) eventBus.emit(RuntimeEvent.SessionFailed(sessionId, message))
            finishForeground(false, projectSlug, message)
        }
        activeProcess?.let { stopProcess(it, graceMs = 0L) }
        turnOutput?.let { runCatching { it.delete() } }
        turnStderr?.let { runCatching { it.delete() } }
        activeProcess = null
        activeRunner = null
        // Critic R2 S1: a warm session taken for this turn and not parked again (stop, failure, retire) closes its
        // gateway (it holds the key) and output file with its process.
        takenWarm?.let { runCatching { it.shutdown() } }
        takenWarm = null
        activeSessionId = null
        RuntimeTaskController.stopAction = null
        sessionId
    }

    /**
     * v2k: whether the warm agent still answers ([AcpWarmLink.ping]) within the first-answer timeout; « Arrêter » ends the
     * wait at once. A silent agent is shut down and the turn runs fresh ([CliWarmPool.confirm]).
     */
    private suspend fun pingWarm(session: AcpWarmSession): Boolean {
        val answered = coroutineScope {
            val ping = async { session.link.ping(warmPool.firstAnswerTimeoutMillis) }
            while (!ping.isCompleted && !userStopRequested) delay(50)
            if (ping.isCompleted) ping.await() else {
                ping.cancel()
                false
            }
        }
        return warmPool.confirm(session, answered, stopped = userStopRequested)
    }

    /** B4.4 gap #5: the model this turn launched on, for pricing its usage (« auto »: the answer lists its models). */
    @Volatile private var usageModel: String = "auto"

    private suspend fun emit(sessionId: String, event: AcpTurnEvent) {
        if (event is AcpTurnEvent.TurnUsage) {
            com.jarves.mh.v2arch.telemetry.EngineUsage.acpPrompt(event.answer, usageModel, com.jarves.mh.outlaw.provider.CostTable())
                ?.let { com.jarves.mh.v2arch.coordinator.TelemetryHub.reportTurnCost(sessionId, it) }
            return
        }
        if (event is AcpTurnEvent.Usage) {
            // v22-gem: the engine's own context numbers go to the pill only (no chat line).
            com.jarves.mh.v2arch.coordinator.TelemetryHub.reportContext(sessionId, event.used, event.size)
            activeProcess?.let { process -> synchronized(lastReported) { lastReported[process] = longArrayOf(event.used, event.size) } }
            return
        }
        eventBus.emit(
            when (event) {
                is AcpTurnEvent.Text -> RuntimeEvent.AssistantDelta(sessionId, event.delta)
                is AcpTurnEvent.Thought -> RuntimeEvent.ThinkingDelta(sessionId, event.delta)
                is AcpTurnEvent.ToolStarted -> RuntimeEvent.ToolStarted(sessionId, event.name, event.detail)
                is AcpTurnEvent.ToolFinished -> RuntimeEvent.ToolCompleted(sessionId, event.name, event.summary, event.failed)
                is AcpTurnEvent.Log -> RuntimeEvent.RuntimeLog(sessionId, event.title, event.detail)
                is AcpTurnEvent.Usage, is AcpTurnEvent.TurnUsage -> return
            },
        )
    }

    private fun requestStop() {
        userStopRequested = true
        warmPool.shutdown()
        // RV-127 SHOULD-F: session/cancel is a write to the agent's stdin; an agent that stopped reading would block it.
        // It runs on its own thread so « Arrêter » (often the main thread) never waits on the pipe; the grace kill below
        // runs on another thread and does not wait for it either (killing the process also unblocks that write).
        activeRunner?.let { runner ->
            Thread({ runCatching { runner.cancel() } }, "acp-cancel").apply { isDaemon = true }.start()
        }
        val running = activeProcess ?: return
        Thread({
            // session/cancel first; the process goes if it is still there after the grace.
            Thread.sleep(3_000)
            if (running.isAlive) running.destroy()
            Thread.sleep(500)
            if (running.isAlive) running.destroyForcibly()
        }, "acp-stop-kill").start()
    }

    private suspend fun stopProcess(process: Process, graceMs: Long) {
        runCatching { process.outputStream.close() }
        var waited = 0L
        while (process.isAlive && waited < graceMs) { delay(50); waited += 50 }
        if (process.isAlive) {
            process.destroy()
            delay(300)
            if (process.isAlive) process.destroyForcibly()
        }
    }

    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {
        // Approvals go through the shared broker (card, notification), never through this call.
    }

    override suspend fun stopSession(sessionId: String) = withContext(Dispatchers.IO) {
        if (activeSessionId == sessionId) requestStop()
    }

    override suspend fun stopActiveSession() {
        activeSessionId?.let { stopSession(it) }
    }

    fun configureProjectRoot(projectId: String, rootPath: String) {
        checkpoints.configureProjectRoot(projectId, rootPath)
    }

    private fun buildPrompt(currentPrompt: String, history: List<ChatMessage>): String {
        val prior = history.filter { it.fromUser || !it.welcome }.dropLast(1).recentWithinCharacterBudget(MAX_HISTORY_CHARACTERS)
        if (prior.isEmpty()) return currentPrompt
        return buildString {
            appendLine("<conversation_history>")
            prior.forEach { appendLine((if (it.fromUser) "User: " else "Assistant: ") + it.text) }
            appendLine("</conversation_history>")
            appendLine()
            append(currentPrompt)
        }
    }

    private fun startForeground(projectName: String) {
        runCatching {
            ContextCompat.startForegroundService(
                context,
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_START)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, projectName)
                    .putExtra(RuntimeExecutionService.EXTRA_AGENT, profile.displayName),
            )
        }.onFailure { Log.w("AcpBridge", "Foreground service not started: ${it.javaClass.simpleName}") }
    }

    private fun finishForeground(completed: Boolean, projectName: String, detail: String) {
        runCatching {
            context.startService(
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(if (userStopRequested) RuntimeExecutionService.ACTION_CANCELLED else if (completed) RuntimeExecutionService.ACTION_COMPLETE else RuntimeExecutionService.ACTION_FAILED)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, projectName)
                    .putExtra(RuntimeExecutionService.EXTRA_DETAIL, detail),
            )
        }.onFailure { context.stopService(android.content.Intent(context, RuntimeExecutionService::class.java)) }
    }

    companion object {
        private const val MAX_HISTORY_CHARACTERS = 160_000
        /** Guest folder (under /root) of the ACP agents' per-turn stderr files. */
        private const val ACP_LOG_DIR = ".outlaw/acp"
    }
}

/**
 * v2k: an ACP agent parked between two messages of one chat: its process, its connection ([AcpWarmLink], with the ACP
 * session that holds the chat) and its per-run output and stderr files, deleted when it is shut down.
 */
internal class AcpWarmSession(
    override val key: String,
    val process: Process,
    val link: com.jarves.mh.runtime.acp.AcpWarmLink,
    val outputFile: File,
    val stderrFile: File,
) : CliWarmHandle {
    @Volatile override var conversation: String? = null

    override val isAlive: Boolean get() = process.isAlive && link.isOpen

    override fun onParked() {
        (link.transport as? AcpFileTailTransport)?.idlePollMs = PARKED_POLL_MS
    }

    override fun onTaken() {
        (link.transport as? AcpFileTailTransport)?.idlePollMs = null
    }

    /** The connection closes at once (stdin closed); the process stop and the file deletes run on their own thread. */
    override fun shutdown() {
        link.close("Warm session ended")
        Thread({
            AgyWarmPool.shutdownProcess(process)
            runCatching { outputFile.delete() }
            runCatching { stderrFile.delete() }
        }, "acp-warm-shutdown").apply { isDaemon = true }.start()
    }

    private companion object {
        /** A parked agent's stdout is read 4 times a second instead of 50 (it says nothing until the next message). */
        const val PARKED_POLL_MS = 250L
    }
}

/**
 * v22-gem (critic R1 S4): a guest path as the host file Outlaw judges, for [AcpPermissionGate]'s read-only check: the
 * project's guest folder maps onto its host workspace, any other absolute path onto the rootfs. A relative path or one
 * with a NUL is not resolved (the check then refuses). Symlinks are followed later by the check's canonical paths.
 */
internal object AcpGuestPaths {
    fun resolve(path: String, guestWorkspace: String, workspace: File, rootfs: File): File? {
        if (!path.startsWith("/") || '\u0000' in path) return null
        return when {
            path == guestWorkspace -> workspace
            path.startsWith("$guestWorkspace/") -> File(workspace, path.removePrefix("$guestWorkspace/"))
            else -> File(rootfs, path.removePrefix("/"))
        }
    }
}
