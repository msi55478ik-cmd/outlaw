package com.jarves.mh.runtime

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONArray

internal object ProviderRuntimeErrorDetector {
    fun detect(line: String): String? {
        val json = runCatching { JSONObject(line) }.getOrNull()
        val combined = buildString {
            append(line)
            json?.let {
                append(' ')
                append(it.optString("error"))
                append(' ')
                append(it.optString("message"))
                append(' ')
                append(it.optString("result"))
            }
        }.lowercase()
        return when {
            "user not found" in combined -> "User not found. Check the API key and provider account."
            "authentication_failed" in combined ||
                "authentication failed" in combined ||
                "invalid api key" in combined ||
                "http 401" in combined ||
                "http 403" in combined ||
                "http 429" in combined ||
                "expired" in combined ||
                "quota" in combined ||
                "rate limit" in combined ||
                (json?.optString("subtype") == "api_retry" && json.optInt("error_status") in listOf(401, 403, 429)) ->
                "The provider rejected the saved API key."
            else -> null
        }
    }
}

class ClaudeRuntimeBridge(
    private val context: Context,
    private val secretFor: (ProviderProfile) -> String?,
    /**
     * 0.5 lane A: the project's permission mode for Claude Code (Auto only as an explicit choice), given the turn's
     * one-turn override (« Exécuter le plan », REVIEW_A item 4; mapped by EffectiveMode.claudeRunMode).
     */
    private val approvalModeFor: (projectId: String, override: com.jarves.mh.harness.AgyMode?) -> com.jarves.mh.hooks.ProjectApprovalMode = { _, _ -> com.jarves.mh.hooks.ApprovalDefaults.NEW_PROJECT_MODE },
) : RuntimeBridge {
    private val installer = RuntimeInstaller(context)
    private val eventBus = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
    override val events: Flow<RuntimeEvent> = eventBus
    /** REVIEW_A item 4: the next turn's one-turn mode override for one project, read once by [startSession]. */
    @Volatile private var nextTurnOverride: Pair<String, com.jarves.mh.harness.AgyMode>? = null

    /** Sets (or clears, with null) the one-turn override the next [startSession] for [projectId] runs with. */
    fun overrideNextTurn(projectId: String, mode: com.jarves.mh.harness.AgyMode?) {
        nextTurnOverride = mode?.let { projectId to it }
    }
    private val toolNames = ConcurrentHashMap<String, String>()
    private val seenToolCalls = ConcurrentHashMap.newKeySet<String>()
    private val finishedSessions = ConcurrentHashMap.newKeySet<String>()
    private val projectRoots = ConcurrentHashMap<String, String>()
    @Volatile private var activeProcess: Process? = null
    @Volatile private var activeSessionId: String? = null
    @Volatile private var userStopRequested: Boolean = false

    /** v2k: the Claude Code process kept warm between messages of one chat (UNVERIFIED on a real phone). */

    private val warmPool = CliWarmPool<ProcessWarmSession>(WARM_ENGINE).also { pool ->
        pool.rememberVerdicts(
            PrefsCliWarmVerdicts(context.getSharedPreferences(PrefsCliWarmVerdicts.FILE, Context.MODE_PRIVATE), WARM_ENGINE),
        ) { installer.installedAgentVersions()[com.jarves.mh.model.AgentKind.CLAUDE_CODE].orEmpty() }
        WarmCliSessions.register(pool, this)
    }

    /** v21 (critic v2k R3 S4): TEST-ONLY spawn seam ([CliBridgeTestSeam]); always null in the app. */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var testSeam: CliBridgeTestSeam? = null

    /** v2k: this turn keeps Claude Code's stdin open (stream-json input): its `result` ends the turn, not its exit. */
    @Volatile private var keepAliveTurn = false
    /** v2k (critic R2 S4): a warm result showed `num_turns` counted across messages (this app run). */
    @Volatile private var roundsCountAcrossTurns = false
    /** Whether this turn already showed the person any answer text (critic R2 N2: the S3 re-run starts a new paragraph). */
    @Volatile private var answerShown = false
    /** The S3 re-run's answer starts a new paragraph, emitted with its first text (critic R3 N1: never a dangling one). */
    @Volatile private var paragraphPending = false
    @Volatile private var claudeResultSeen = false
    @Volatile private var endTurnSeenAtMillis = 0L

    /** v2k: ends the warm Claude Code process, if any (engine switch, sign-out, key delete, memory trim). */
    fun shutdownWarmSession() = warmPool.shutdown()

    /** v2k (Android 14+ BACKGROUND): ends the warm process only if idle for at least [idleMillis]. */
    fun shutdownWarmSessionIfIdle(idleMillis: Long): Boolean = warmPool.shutdownIfIdleFor(idleMillis)
    @Volatile private var activeProjectSlug: String? = null
    @Volatile private var taskStartedAtElapsedRealtime: Long = 0L
    @Volatile private var lastForegroundProgressAt: Long = 0L
    @Volatile private var foregroundResultPosted: Boolean = false
    private val streamedText = StringBuilder()
    private val streamedThinking = StringBuilder()
    private var lastReasoningTokens = 0
    private var lastReasoningUpdateAt = 0L
    private var lastThinkingUpdateAt = 0L
    private var currentThinkingBlockId = 0L
    /** B4.4 gap #5: this turn's live step usage (`message_start` / `message_delta`) and how its `result` is priced. */
    private var stepUsage = com.jarves.mh.v2arch.telemetry.EngineUsage.ClaudeSteps()
    /** The running cost total of the current Claude Code process (reset with each new process). */
    private var costTotals = com.jarves.mh.v2arch.telemetry.EngineUsage.ClaudeCostTotals()
    @Volatile private var usageModel: String = ""
    @Volatile private var usageProvider: ProviderKind? = null

    override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String = StoppableStart.io(onStop = { userStopRequested = true; activeProcess?.destroy() }, onBegin = { userStopRequested = false }) {
        // v2k (critic R1 M1, R2 S2): read before any secret is: a shutdown (sign-out, key delete, engine switch…) landing
        // anywhere in this turn means its process is never parked.
        val warmEpoch = warmPool.turnEpoch()
        // v21 (critic R1 M1, R2 S1): a key delete or sign-out during this turn: nothing new starts with the key read below.
        val credentialEpoch = WarmCliSessions.credentialEpoch()
        // Critic R2 S1 / R3 S2: the warm session this turn took from the pool, until it is parked again; shut at the end
        // of the turn otherwise (whatever ended it, an exception in the liveness check included).
        var takenWarm: CliWarmHandle? = null
        val sessionId = UUID.randomUUID().toString()
        finishedSessions.remove(sessionId)
        activeSessionId = sessionId
        activeProjectSlug = projectSlug
        taskStartedAtElapsedRealtime = android.os.SystemClock.elapsedRealtime()
        lastForegroundProgressAt = 0L
        foregroundResultPosted = false
        toolNames.clear()
        seenToolCalls.clear()
        lastReasoningTokens = 0
        lastReasoningUpdateAt = 0L
        lastThinkingUpdateAt = 0L
        currentThinkingBlockId = 0L
        streamedThinking.clear()
        keepAliveTurn = false
        claudeResultSeen = false
        endTurnSeenAtMillis = 0L
        answerShown = false
        paragraphPending = false
        eventBus.emit(RuntimeEvent.SessionStarted(sessionId))
        pushForegroundProgress(R.string.rt_bridge_starting, "Claude Code")
        val secret = secretFor(provider).orEmpty().ifBlank { localServerPlaceholderKey(provider) }
        if (secret.isBlank()) {
            val message = if (provider.kind == ProviderKind.CLAUDE) {
                "No Claude subscription token is saved. Add one from Agent → AI provider."
            } else {
                "No API key is saved for ${provider.kind.title}."
            }
            eventBus.emit(RuntimeEvent.SessionFailed(sessionId, message))
            return@io sessionId
        }

        var formatGateway: LocalFormatGateway? = null
        var openRouterGateway: OpenRouterRoutingGateway? = null
        var exitCode: Int? = null // SEC-P5e (#6): logged instead of the error text
        runCatching {
            RuntimeTaskController.stopAction = {
                userStopRequested = true
                val running = activeProcess
                if (running != null) {
                    Thread {
                        running.destroy()
                        Thread.sleep(500)
                        if (running.isAlive) running.destroyForcibly()
                    }.start()
                }
            }
            startForegroundRuntime(projectSlug)
            // Setup and release checks happen once in the app-start loading flow.
            // Sending a prompt must never perform network update checks or put setup
            // messages into the conversation.
            val seam = testSeam
            val installed = seam?.installed ?: installer.installedRuntime()
            // 0.5 lane A: the blanket-allow hook exists only for a project the person set to Auto; any failure to
            // read the mode falls back to « Demander » (broker-routed, no answer = deny).
            val override = nextTurnOverride?.takeIf { it.first == projectId }?.second
            nextTurnOverride = null
            val approvalMode = runCatching { approvalModeFor(projectId, override) }.getOrDefault(com.jarves.mh.hooks.ApprovalDefaults.NEW_PROJECT_MODE)
            installer.ensureSettingsAndHooks(approvalMode)
            val workspace = ensureWorkspace(projectId)
            createCheckpoint(projectId, workspace)
            val before = snapshot(workspace)
            // This turn's local gateways (they hold the key) and the launch that points at them. v21 (critic v2k R3 S3):
            // run again for a warm turn re-run in a fresh process, whose warm predecessor took its own gateways with it.
            fun startGatewaysAndLaunch(): RuntimeLaunchConfig {
                formatGateway = if (provider.kind.protocol in setOf(
                        com.jarves.mh.model.ProviderProtocol.OPENAI_CHAT,
                        com.jarves.mh.model.ProviderProtocol.OPENAI_RESPONSES,
                    )) LocalFormatGateway(provider, secret).start() else null
                openRouterGateway = if (
                    provider.kind == ProviderKind.LLM_ROUTER && provider.openRouterProviders.isNotEmpty()
                ) OpenRouterRoutingGateway(provider, secret).start() else null
                return RuntimeLaunchConfigBuilder.build(
                    provider,
                    authToken = secret,
                    localGatewayUrl = formatGateway?.url ?: openRouterGateway?.url,
                )
            }
            val launch = startGatewaysAndLaunch()
            stepUsage = com.jarves.mh.v2arch.telemetry.EngineUsage.ClaudeSteps()
            costTotals = com.jarves.mh.v2arch.telemetry.EngineUsage.ClaudeCostTotals()
            usageModel = launch.environment["ANTHROPIC_MODEL"] ?: provider.model
            usageProvider = provider.kind
            Log.d("ClaudeBridge", "Provider: ${provider.kind}, Model: ${provider.model}")
            Log.d("ClaudeBridge", "Launch environment keys: ${launch.environment.keys}")

            // Build a context-aware prompt that includes conversation history
            val guestWorkspacePath = "/workspace/$projectSlug"
            val contextPrompt = buildContextPrompt(prompt, conversationHistory, guestWorkspacePath, projectKind)

            // 0.2.6 item 4: the built-in UI/UX skill (flawless-ui-ux, offline copy) in ~/.claude/skills.
            BuiltinUiSkill.forGuest(context, installed.rootfs, listOf("claude-code"))

            // Lane MX: the MCP servers this project's engines share (agy's global file + approved `.outlaw/mcp.json`).
            // Their tools are not in READ_ONLY_TOOLS, so the PreToolUse hook sends every call to the « Demander » broker.
            val mcpConfigPath = runCatching {
                val home = java.io.File(installed.rootfs, "root")
                val store = com.jarves.mh.mcp.McpEngineServers.consentStore(context.filesDir)
                com.jarves.mh.mcp.McpEngineServers.writeClaudeConfig(
                    home,
                    projectSlug,
                    // v2f: + Outlaw's built-in send_file (the agent hands the person a file as a card).
                    com.jarves.mh.mcp.OutlawFilesMcp.with(
                        home,
                        // v22-mcp: the same agent tool set as every engine — the servers Claude connects itself (never one
                        // carrying a Coffre handle) + the app's `outlaw` bridge (connectors, presets, handle servers).
                        com.jarves.mh.mcp.McpEngineServers.forEngine(
                            // v22-mcp R3: on a shared name the app's server wins; the person's Claude entry is skipped (logged).
                            com.jarves.mh.mcp.McpEngineServers.withClaudeServers(
                                com.jarves.mh.mcp.McpEngineServers.resolve(home, workspace) { com.jarves.mh.outlaw.tool.mcp.ProjectMcpConsent.rememberedIn(store, workspace, it) },
                                com.jarves.mh.mcp.McpEngineServers.claudeUserServers(home, guestWorkspacePath, workspace),
                            ) { Log.i("ClaudeBridge", it) },
                            com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.current?.endpoint(com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.contextFor(projectId, projectSlug, workspace, guestWorkspacePath), com.jarves.mh.outlaw.tool.mcp.BridgeTokens.CLAUDE),
                        ),
                    ),
                )
            }.getOrNull()
            // PERF127 #1: resume this chat's Claude Code session when its user side is unchanged since the last good turn.
            val providerKey = "${provider.kind.name}|${provider.baseUrl}|${launch.environment["ANTHROPIC_MODEL"] ?: provider.model}"
            val resumeStore = ClaudeResumeStore(File(context.filesDir, "claude-resume")) { id ->
                ClaudeResumeStore.guestSessionExists(File(installed.rootfs, "root/.claude/projects"), id)
            }
            // RV-127 MUST-1: the entry is taken out as soon as it is used, so « Modifier »/« Renvoyer » and a failed or
            // stopped resumed turn always start fresh; only a good turn saves a new one (below).
            val resume = ClaudeCliInvocation.takeResume(resumeStore, projectId, providerKey, conversationHistory)
            val resumeId = resume.resumeId
            val fingerprintAfter = resume.fingerprintAfter
            var cliSessionId: String? = null
            // v2k: this chat's warm Claude Code process, when it already holds exactly this chat's user side and runs with
            // the same provider, key, model, mode, MCP servers and project. The gateways a warm process talks to are its
            // own (started with it); the ones this turn just started are closed below when the warm process answers.
            val gatewayUrl = formatGateway?.url ?: openRouterGateway?.url
            val warmKey = CliWarmPool.key(
                projectId,
                launch.environment["ANTHROPIC_MODEL"] ?: provider.model,
                "", // critic N7: no effort setting reaches Claude Code's launch; anything that changes it is in the environment
                approvalMode.name,
                launch.environment.filterValues { gatewayUrl == null || !it.contains(gatewayUrl) } + (WARM_SECRET_SLOT to secret),
                providerKey,
                provider.openRouterProviders.toString(),
                projectSlug,
                launch.executable,
                mcpConfigPath?.let { path -> runCatching { File(installed.rootfs, path.removePrefix("/")).readText() }.getOrDefault(path) }.orEmpty(),
            )
            val taken = warmPool.take(warmKey, ClaudeCliInvocation.fingerprintBefore(projectId, providerKey, conversationHistory))
            takenWarm = taken
            val warm = taken?.takeIf { session -> sendToWarm(session, prompt) }
            if (warm == null) takenWarm = null // a silent one was already shut by confirm()
            if (warm != null) {
                formatGateway?.close()
                openRouterGateway?.close()
                formatGateway = null
                openRouterGateway = null
                cliSessionId = warm.wireSessionId
            }
            val warmCapable = warm == null && !warmPool.warmUnsupported
            keepAliveTurn = warm != null || warmCapable
            val invocation = ClaudeCliInvocation.plan(
                executable = launch.executable,
                model = launch.environment["ANTHROPIC_MODEL"] ?: provider.model,
                mcpConfigPath = mcpConfigPath,
                fullPrompt = contextPrompt,
                newMessage = prompt,
                resumeId = resumeId,
                warm = warmCapable,
            )
            val command = invocation.args
            // ARCH-2/ARCH-3: the prompt is on stdin, never in argv or in the log; only its length is logged.
            if (warm == null) {
                Log.d("ClaudeBridge", "Launching Claude Code: prompt ${invocation.stdin.length} chars on stdin, ${command.size} arguments, resumed=${invocation.resumeId != null}, warm-capable=$warmCapable")
            } else {
                Log.d("ClaudeBridge", "Warm Claude Code answered: prompt ${prompt.length} chars on its stdin, turn ${warm.turns + 1}")
            }
            // A stop during the warm wait spawns nothing (AgyStoppedBeforeSpawn ends the turn as « Stopped by user »).
            fun spawnFresh(args: List<String>, environment: Map<String, String>): Process = warmPool.freshUnlessStopped({ userStopRequested }) {
                seam?.spawn?.invoke(args, environment) ?: installer.process(
                    installed.proot,
                    installed.rootfs,
                    workspace,
                    environment,
                    args,
                    guestWorkspacePath = guestWorkspacePath,
                )
            }
            // 0.4.3: the approval hook names this project in the broker's request ids.
            var process = warm?.process ?: spawnFresh(command, launch.environment + (com.jarves.mh.hooks.ClaudeApprovalHook.SLUG_ENV to projectSlug))
            activeProcess = process
            if (warm == null) {
                // v2k: a warm-capable process keeps its stdin for the chat's next message; otherwise it is closed as before.
                if (warmCapable) ClaudeCliInvocation.writePrompt(process, invocation.stdin, keepOpen = true)
                else ClaudeCliInvocation.writePrompt(process, invocation.stdin)
            }
            if (userStopRequested) process.destroy()
            coroutineScope {
                var lastDiagnostic = ""
                val pendingOutput = StringBuilder()
                var utf8 = Utf8ChunkDecoder()
                var outputFile = warm?.outputFile ?: (process as? FileOutputProcess)?.outputFile
                    ?: error("Unsupported Android runtime process")
                var outputOffset = warm?.offset ?: 0L
                // v2k: a fresh warm-capable process that writes no event for the first-answer timeout with its stdin open
                // may be waiting for end-of-input (an older CLI): its stdin is closed (the turn then runs exactly as
                // before v2k) and warm reuse is switched off for this app run, as for agy (AgyWarmPool.mayCloseFreshStdin).
                var stdinOpen = keepAliveTurn
                var eventSeen = warm != null
                var silentMillis = 0L
                var lastTick = System.currentTimeMillis()
                var lastBytesAt = lastTick
                var resultRounds = 0
                var maxTurnsHit = false
                val roundTrips = HashSet<String>()
                // v21 (critic v2k R3 S3): this warm turn stopped on --max-turns with fewer round-trips of its own than the
                // limit, so the CLI counts --max-turns across its stdin stream; the message runs once more, fresh.
                var rerunFresh = false
                var rerunStarted = false
                readLoop@ while (true) {
                    outputLoop@ while (process.isAlive || outputFile.length() > outputOffset) {
                        val available = outputFile.length() - outputOffset
                        if (available <= 0) {
                            val now = System.currentTimeMillis()
                            if (!eventSeen) silentMillis += (now - lastTick).coerceAtLeast(0L)
                            lastTick = now
                            // Critic S2: a cold PRoot + Claude Code start on a slow phone can take well over agy's 30 s before
                            // its first event; only a much longer silence counts against warm for this version.
                            if (warm == null && AgyWarmPool.mayCloseFreshStdin(stdinOpen, eventSeen, silentMillis, COLD_FIRST_EVENT_MILLIS)) {
                                runCatching { process.outputStream.close() }
                                stdinOpen = false
                                keepAliveTurn = false
                                Log.w("ClaudeBridge", "Fresh Claude Code wrote no event for ${silentMillis / 1000} s with its stdin open: stdin closed, warm reuse off for this app run")
                                warmPool.markUnsupported()
                            }
                            // Critic S4: a kept-alive turn silent for a long time (a stuck tool, no `result` coming) gets its
                            // stdin closed: the CLI finishes this turn and exits, so the turn ends exactly as before v2k
                            // instead of waiting on a process that will never exit by itself.
                            if (keepAliveTurn && stdinOpen && eventSeen && now - lastBytesAt >= KEEPALIVE_SILENCE_MILLIS) {
                                runCatching { process.outputStream.close() }
                                stdinOpen = false
                                keepAliveTurn = false
                                Log.w("ClaudeBridge", "Kept-alive Claude Code silent for ${(now - lastBytesAt) / 1000} s: stdin closed, the turn ends on its exit")
                            }
                            // Some providers end with an assistant end_turn and no `result` line: after a grace the warm
                            // process is not kept, and the turn ends as before v2k.
                            if (keepAliveTurn && !claudeResultSeen && endTurnSeenAtMillis > 0L && now - endTurnSeenAtMillis >= RESULT_GRACE_MILLIS) {
                                keepAliveTurn = false
                                runCatching { process.outputStream.close() }
                                terminateActiveProcessGracefully()
                            }
                            delay(50)
                            continue
                        }
                        val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
                        val count = RandomAccessFile(outputFile, "r").use { file ->
                            file.seek(outputOffset)
                            file.read(bytes)
                        }
                        if (count > 0) {
                            lastBytesAt = System.currentTimeMillis()
                            outputOffset += count
                            pendingOutput.append(utf8.decode(bytes, count))
                            var newline = pendingOutput.indexOf("\n")
                            while (newline >= 0) {
                                val line = pendingOutput.substring(0, newline).trimEnd('\r')
                                pendingOutput.delete(0, newline + 1)
                                if (line.isNotBlank()) {
                                    if (!eventSeen && ClaudeCliInvocation.isEvent(line)) eventSeen = true
                                    ClaudeCliInvocation.sessionIdFrom(line)?.let { cliSessionId = it }
                                    ClaudeCliInvocation.numTurns(line)?.let { resultRounds = it }
                                    ClaudeCliInvocation.assistantId(line)?.let { roundTrips += it }
                                    if (ClaudeCliInvocation.isMaxTurns(line)) {
                                        maxTurnsHit = true
                                        // Never shown: the failure is the CLI's cross-message count, not this message's.
                                        if (warm != null && !rerunStarted && roundTrips.size < CLAUDE_MAX_TURNS) {
                                            // Critic R1 M1 / R2 S1, N1: not after a key delete or sign-out during this turn (the re-run
                                            // would start a new process and gateway with the old key); said as such, whatever the
                                            // line's own `is_error`. A trim or another engine's turn does not stop it.
                                            if (WarmCliSessions.credentialEpoch() != credentialEpoch) throw ProviderSessionException(keyChangedMessage())
                                            rerunFresh = true
                                            break@outputLoop
                                        }
                                    }
                                    ProviderRuntimeErrorDetector.detect(line)?.let { reason ->
                                        process.destroyForcibly()
                                        throw ProviderSessionException(reason)
                                    }
                                    if (!consumeClaudeEvent(sessionId, line)) {
                                        lastDiagnostic = line.takeLast(500)
                                        terminalStatus(line)?.let { (title, detail) ->
                                            eventBus.emit(RuntimeEvent.RuntimeLog(sessionId, title, detail))
                                        }
                                    }
                                    // v2k: in a kept-alive turn the `result` line is the end; what follows is the next turn's.
                                    if (keepAliveTurn && claudeResultSeen) break@outputLoop
                                }
                                newline = pendingOutput.indexOf("\n")
                            }
                        }
                    }
                    if (!rerunFresh || rerunStarted) break@readLoop
                    // v21 (critic v2k R3 S3): the warm process is retired (it ends with its own gateways and output); this
                    // message goes again in a fresh per-message process resumed on the warm session (--resume), with the whole
                    // --max-turns budget, so the person never sees that failure. From now on, in this app run, warm processes
                    // are retired after WARM_MAX_ROUNDS round-trips (roundsCountAcrossTurns). At most one re-run per turn.
                    // The resumed session already holds this message and the warm attempt's rounds; the message is sent
                    // once more as the person wrote it (critic R1 N4), and the model goes on from its own half-done work.
                    rerunStarted = true
                    roundsCountAcrossTurns = true
                    Log.w("ClaudeBridge", "Warm Claude Code stopped on --max-turns after ${roundTrips.size} round-trips in this turn: re-run fresh with --resume")
                    val warmWireSession = cliSessionId
                    val warmProcess = process
                    activeProcess = null
                    takenWarm?.let { runCatching { it.shutdown() } }
                    takenWarm = null
                    // Critic R1 N5: the warm process exits before a new one resumes its session file (bounded).
                    runCatching { warmProcess.waitFor(WARM_EXIT_WAIT_MILLIS, java.util.concurrent.TimeUnit.MILLISECONDS) }
                    // Critic R1 M1 / R2 S2: a key delete or sign-out since the max-turns line still ends the turn here.
                    if (WarmCliSessions.credentialEpoch() != credentialEpoch) throw ProviderSessionException(keyChangedMessage())
                    // Critic R2 N2 / R3 N1: what the warm attempt already said stays; the re-run's answer is a new paragraph,
                    // opened with its first text (a refusal or a silent failure leaves no blank paragraph).
                    paragraphPending = answerShown
                    keepAliveTurn = false
                    claudeResultSeen = false
                    endTurnSeenAtMillis = 0L
                    val rerunLaunch = startGatewaysAndLaunch()
                    val rerun = ClaudeCliInvocation.plan(
                        executable = rerunLaunch.executable,
                        model = rerunLaunch.environment["ANTHROPIC_MODEL"] ?: provider.model,
                        mcpConfigPath = mcpConfigPath,
                        fullPrompt = contextPrompt,
                        newMessage = prompt,
                        // Critic R1 S1: `--resume` only on a session the guest holds; else the whole conversation goes.
                        resumeId = warmWireSession?.takeIf { id ->
                            ClaudeResumeStore.guestSessionExists(File(installed.rootfs, "root/.claude/projects"), id)
                        },
                        warm = false,
                    )
                    Log.d("ClaudeBridge", "Re-running Claude Code: prompt ${rerun.stdin.length} chars on stdin, resumed=${rerun.resumeId != null}")
                    process = spawnFresh(rerun.args, rerunLaunch.environment + (com.jarves.mh.hooks.ClaudeApprovalHook.SLUG_ENV to projectSlug))
                    activeProcess = process
                    // Critic R2 N3: a key delete during the gateway start and the spawn: the new process never gets the message.
                    if (WarmCliSessions.credentialEpoch() != credentialEpoch) {
                        process.destroyForcibly()
                        throw ProviderSessionException(keyChangedMessage())
                    }
                    ClaudeCliInvocation.writePrompt(process, rerun.stdin)
                    if (userStopRequested) process.destroy()
                    outputFile = (process as? FileOutputProcess)?.outputFile ?: error("Unsupported Android runtime process")
                    outputOffset = 0L
                    pendingOutput.clear()
                    utf8 = Utf8ChunkDecoder()
                    stdinOpen = false
                    eventSeen = false
                    silentMillis = 0L
                    lastTick = System.currentTimeMillis()
                    lastBytesAt = lastTick
                    resultRounds = 0
                    maxTurnsHit = false
                    roundTrips.clear()
                }
                val endedWarm = keepAliveTurn && claudeResultSeen
                if (!endedWarm) {
                    pendingOutput.toString().trim().takeIf(String::isNotBlank)?.let { line ->
                        ClaudeCliInvocation.sessionIdFrom(line)?.let { cliSessionId = it }
                        if (!consumeClaudeEvent(sessionId, line)) lastDiagnostic = line.takeLast(500)
                    }
                }
                val exit = if (endedWarm) 0 else process.waitFor()
                exitCode = exit
                Log.d("ClaudeBridge", if (endedWarm) "Turn ended on its result; process kept for the chat" else "Process exited with code $exit")
                // Critic S5 / R2 S4: the SDK says `num_turns` counts one turn's round-trips, so `--max-turns 25` should be
                // per message. If a warm turn's result shows otherwise (more than its own round-trips), the CLI counts
                // across the stdin stream: from then on, in this app run, a warm process is retired once it has used
                // WARM_MAX_ROUNDS, so the next message gets a fresh one (resumed with --resume) and most of the budget.
                // Critic R3 S3: a warm turn stopped on --max-turns with fewer than 25 own round-trips is the same evidence.
                val crossEvidence = ClaudeCliInvocation.countsAcrossTurns(resultRounds, roundTrips.size) ||
                    (maxTurnsHit && roundTrips.size < CLAUDE_MAX_TURNS)
                if (warm != null && !roundsCountAcrossTurns && crossEvidence) {
                    roundsCountAcrossTurns = true
                    Log.w("ClaudeBridge", "Claude Code counts num_turns across a warm stream: warm processes retired after $WARM_MAX_ROUNDS round-trips")
                }
                val roundsSoFar = if (roundsCountAcrossTurns) resultRounds else (warm?.rounds ?: 0) + resultRounds
                val retire = roundsCountAcrossTurns && roundsSoFar >= WARM_MAX_ROUNDS
                if (endedWarm && !userStopRequested && process.isAlive && !warmPool.warmUnsupported && !retire) {
                    val session = warm ?: ProcessWarmSession(
                        key = warmKey,
                        process = process,
                        outputFile = outputFile,
                        offset = 0L,
                        conversation = null,
                        // Critic N4: the parked process's output log (the chat's stream) goes with it.
                        resources = listOfNotNull(formatGateway, openRouterGateway).map { gateway -> AutoCloseable { gateway.close() } } +
                            AutoCloseable { outputFile.delete() },
                    )
                    // The gateways now live as long as the parked process.
                    formatGateway = null
                    openRouterGateway = null
                    // Critic N2: anything written past the result is never read as the next turn's output: the next
                    // turn reads from just past its own replay line (sendToWarm).
                    session.offset = outputOffset
                    session.conversation = fingerprintAfter
                    session.wireSessionId = cliSessionId
                    session.rounds = roundsSoFar // diagnostics, and the retire once cross-message counting is seen
                    if (warm != null) {
                        warm.turns++
                        warmPool.markWorks()
                    }
                    activeProcess = null
                    takenWarm = null
                    warmPool.park(session, warmEpoch)
                }
                val changed = changedFiles(workspace, before)
                if (changed.isNotEmpty()) {
                    Log.d("ClaudeBridge", "Changed files: ${changed.size}")
                    saveChangedPaths(projectId, changed)
                    val details = loadPendingChanges(projectId)
                    eventBus.emit(RuntimeEvent.FilesChanged(sessionId, details))
                } else if (!File(checkpointDir(projectId), "changes.json").isFile) {
                    acceptLastChanges(projectId)
                }
                if (exit == 0) {
                    if (!userStopRequested) {
                        cliSessionId?.let { id -> runCatching { resumeStore.save(fingerprintAfter, id) } }
                    }
                    emitCompletedOnce(sessionId)
                    finishForegroundRuntime(
                        completed = true,
                        projectName = projectSlug,
                        detail = AppStrings.get(context, R.string.rt_bridge_finished_in, "Claude Code", projectSlug),
                    )
                } else {
                    if (userStopRequested) throw ProviderSessionException("Stopped by user")
                    error(lastDiagnostic.ifBlank { "Claude Code stopped with exit code $exit" })
                }
            }
        }.onFailure { error ->
            // SEC-P5e (RV-125 #6): never the throwable (its message can be raw engine output); class and exit code only.
            Log.e("ClaudeBridge", "Session failed: ${error.javaClass.simpleName}, exit code ${exitCode ?: "none"}")
            // RV-127 S7: a stop during start ends as « Stopped by user », whatever the half-started body threw.
            val message = if (userStopRequested) "Stopped by user" else friendlyError(error)
            emitFailureOnce(sessionId, message)
            if (userStopRequested) {
                cancelForegroundRuntime()
            } else {
                finishForegroundRuntime(
                    completed = false,
                    projectName = projectSlug,
                    detail = message,
                )
            }
        }
        // v2k: a kept-alive process that was not parked (failure, stop, no result) must not outlive its turn.
        if (keepAliveTurn) {
            activeProcess?.let { running ->
                runCatching { running.outputStream.close() }
                terminateActiveProcessGracefully()
            }
            keepAliveTurn = false
        }
        formatGateway?.close()
        openRouterGateway?.close()
        activeProcess = null
        // Critic R2 S1: a warm session taken for this turn and not parked again (stop, failure, retire) closes its
        // gateway (it holds the key) and output file with its process.
        takenWarm?.let { runCatching { it.shutdown() } }
        takenWarm = null
        activeSessionId = null
        RuntimeTaskController.stopAction = null
        sessionId
    }

    /**
     * v2k: writes this message to a warm Claude Code process. True when it answered with a stream-json line (its replay
     * of the message) within the first-answer timeout; otherwise the warm process is shut down and the turn runs in a
     * fresh process, as before v2k ([CliWarmPool.confirm]: a real silence switches warm off, a stop does not).
     */
    private fun sendToWarm(session: ProcessWarmSession, prompt: String): Boolean {
        val baseline = session.outputFile.length()
        // Critic S3: written on its own daemon thread, so a CLI that stopped reading (a full pipe) can never hang the
        // turn: no replay within the timeout and the message runs in a fresh process.
        ClaudeCliInvocation.writePrompt(session.process, ClaudeCliInvocation.userLine(prompt), keepOpen = true)
        // Critic S1: only the CLI's replay of THIS message counts as the answer, and the turn reads from just past it,
        // so a late line of the previous turn is neither a liveness answer nor this turn's output.
        val end = CliWarmPool.awaitLineEnd(
            session.process, session.outputFile, baseline, warmPool.firstAnswerTimeoutMillis,
            isAnswer = { line -> ClaudeCliInvocation.isReplayOf(line, prompt) },
            stopped = { userStopRequested },
        )
        if (!warmPool.confirm(session, end >= 0, stopped = userStopRequested)) return false
        session.offset = end
        return true
    }

    /**
     * Runs a one-turn "reply ok" prompt with the saved credentials to prove Claude Code can
     * authenticate. Used by Test connection for Claude subscriptions, which have no HTTP endpoint
     * the app could ping directly. Returns the reply, or throws with Claude Code's error text.
     */
    suspend fun hello(provider: ProviderProfile, timeoutMillis: Long = 90_000L): String = withContext(Dispatchers.IO) {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val secret = secretFor(provider).orEmpty()
        check(secret.isNotBlank()) { "No Claude subscription token is saved." }
        val installed = installer.installedRuntime()
        val probeDir = File(context.cacheDir, "claude-hello").apply { mkdirs() }
        val outputFile = File(context.cacheDir, "claude-hello-${System.nanoTime()}.log")
        val launch = RuntimeLaunchConfigBuilder.build(provider, authToken = secret)
        val command = listOf(
            launch.executable,
            "-p", "Reply with exactly: ok",
            "--output-format", "json",
            "--max-turns", "1",
            "--model", launch.environment["ANTHROPIC_MODEL"] ?: provider.model,
        )
        val process = installer.process(
            installed.proot,
            installed.rootfs,
            probeDir,
            launch.environment,
            command,
            guestWorkspacePath = "/workspace/claude-hello",
            emulateHardLinks = false,
            outputFile = outputFile,
        )
        try {
            // Close stdin so Claude Code doesn't wait for piped input.
            runCatching { process.outputStream.close() }
            withTimeout(timeoutMillis) {
                while (process.isAlive) delay(200)
            }
            val output = outputFile.takeIf(File::exists)?.readText().orEmpty()
            val result = output.lineSequence()
                .map(String::trim)
                .filter { it.startsWith("{") }
                .mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
                .lastOrNull { it.optString("type") == "result" }
            when {
                result == null -> error(output.trim().takeLast(300).ifBlank { "Claude Code did not answer." })
                result.optBoolean("is_error") -> error(result.optString("result").ifBlank { result.optString("subtype") })
                else -> result.optString("result").trim().ifBlank { "ok" }
            }
        } catch (e: TimeoutCancellationException) {
            error("Claude Code did not answer in time. Check your connection and try again.")
        } finally {
            runCatching { process.destroy() }
            runCatching { if (process.isAlive) process.destroyForcibly() }
            runCatching { outputFile.delete() }
            runCatching { probeDir.deleteRecursively() }
            Log.d("ClaudeBridge", "Connection test took ${android.os.SystemClock.elapsedRealtime() - startedAt} ms")
        }
    }

    /**
     * REVIEW_A item 3: Claude Code's approvals go only through the approval broker ([com.jarves.mh.hooks.ClaudeApprovalHook]
     * → [com.jarves.mh.hooks.ApprovalBroker] → AllowReplyWriter). This bridge has no approval path of its own and never
     * writes an answer: the pre-0.4 /pocket-bridge request watcher and its pending map are gone.
     */
    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) = Unit

    override suspend fun stopSession(sessionId: String) = withContext(Dispatchers.IO) {
        if (activeSessionId == sessionId) {
            userStopRequested = true
            warmPool.shutdown()
            // STOP critic R4 S1: the process of THIS session, captured — after the delay the field may hold the next turn's.
            val process = activeProcess
            process?.destroy()
            delay(500)
            if (process?.isAlive == true) process.destroyForcibly()
            emitFailureOnce(sessionId, "Stopped by user")
        }
    }

    override suspend fun stopActiveSession() {
        activeSessionId?.let { stopSession(it) }
    }

    private suspend fun acceptLastChanges(projectId: String) {
        withContext(Dispatchers.IO) {
            checkpointDir(projectId).deleteRecursively()
        }
    }

    private suspend fun loadPendingChanges(projectId: String): List<ChangeItem> = withContext(Dispatchers.IO) {
        val workspace = ensureWorkspace(projectId)
        val paths = readChangedPaths(projectId).filterNot(::isInternalRuntimePath)
        if (paths.isEmpty()) emptyList() else buildChangeDetails(projectId, workspace, paths)
    }

    private suspend fun consumeClaudeEvent(sessionId: String, line: String): Boolean {
        val json = runCatching { JSONObject(line) }.getOrNull() ?: return false
        consumeClaudeJsonEvent(sessionId, json)
        return true
    }

    /** The main loop's answer text (never a subagent's). */
    private suspend fun emitAnswer(sessionId: String, text: String) {
        if (paragraphPending) {
            paragraphPending = false
            eventBus.emit(RuntimeEvent.AssistantDelta(sessionId, "\n\n"))
        }
        answerShown = true
        eventBus.emit(RuntimeEvent.AssistantDelta(sessionId, text))
    }

    private fun resultUsage(json: JSONObject): com.jarves.mh.v2arch.telemetry.EngineUsage.TurnCost? {
        val kind = usageProvider
        val turn = com.jarves.mh.v2arch.telemetry.EngineUsage.claudeResult(json, usageModel, billed = kind == ProviderKind.ANTHROPIC) ?: return null
        return when (kind) {
            ProviderKind.ANTHROPIC, ProviderKind.CLAUDE, null -> turn.copy(costMicros = costTotals.turn(turn.costMicros))
            else -> turn.copy(costMicros = com.jarves.mh.outlaw.provider.CostTable().costMicros(turn.model, turn.inputTokens, turn.outputTokens, turn.cachedInputTokens, turn.cacheWriteTokens))
        }
    }

    private fun isSubagentLine(json: JSONObject) = json.has("parent_tool_use_id") && !json.isNull("parent_tool_use_id")

    private suspend fun consumeClaudeJsonEvent(sessionId: String, json: JSONObject) {
        when (json.optString("type")) {
            // Critic R1 S2: a Task subagent's stream (parent_tool_use_id set) is its work, not the person's answer.
            "stream_event" -> if (!isSubagentLine(json)) json.optJSONObject("event")?.let { consumeClaudeJsonEvent(sessionId, it) }
            "system" -> when (json.optString("subtype")) {
                "init" -> Unit
                "thinking_tokens" -> emitReasoningProgress(sessionId, json.optInt("estimated_tokens"))
                "permission_denied" -> eventBus.emit(
                    RuntimeEvent.RuntimeLog(
                        sessionId,
                        "Permission denied",
                        sanitizeForDisplay(json.optString("decision_reason").ifBlank { json.optString("message") }),
                    ),
                )
            }
            // B4.4 gap #5: each model step's own counts, live (its prompt at message_start, its answer at message_delta).
            "message_start", "message_delta" -> stepUsage.consume(json)?.let { (input, output) ->
                runCatching { com.jarves.mh.v2arch.coordinator.TelemetryHub.reportStepUsage(sessionId, input, output) }
            }
            "content_block_start" -> {
                val block = json.optJSONObject("content_block")
                when (block?.optString("type")) {
                    "thinking" -> {
                        currentThinkingBlockId += 1
                        streamedThinking.clear()
                        emitReasoningSummary(sessionId, "", startsNewBlock = true)
                        block.optString("thinking").takeIf(String::isNotBlank)?.let {
                            streamedThinking.append(it)
                            emitReasoningSummary(sessionId, it, force = true)
                        }
                    }
                    "text" -> streamedText.clear()
                }
            }
            "content_block_delta" -> {
                val delta = json.optJSONObject("delta")
                when (delta?.optString("type")) {
                    "thinking_delta" -> delta.optString("thinking").takeIf(String::isNotEmpty)?.let {
                        streamedThinking.append(it)
                        emitReasoningSummary(sessionId, streamedThinking.toString())
                    }
                    "text_delta", "" -> delta.optString("text").takeIf(String::isNotEmpty)?.let {
                        streamedText.append(it)
                        emitAnswer(sessionId, it)
                    }
                }
            }
            "content_block_stop" -> {
                if (streamedThinking.isNotBlank()) {
                    emitReasoningSummary(sessionId, streamedThinking.toString(), force = true, isFinal = true)
                }
            }
            "assistant" -> {
                val message = json.optJSONObject("message") ?: return
                val content = message.optJSONArray("content") ?: return
                // v21 (critic v2k R3 S3, R1 S2): a Task subagent's lines (parent_tool_use_id set) are not the main loop's:
                // its tool calls show as progress; its text and thinking are not the answer, and its end_turn is not the end.
                val subagent = isSubagentLine(json)
                for (index in 0 until content.length()) {
                    val block = content.optJSONObject(index) ?: continue
                    when (block.optString("type")) {
                        "text" -> if (!subagent && streamedText.isEmpty()) {
                            block.optString("text").takeIf(String::isNotBlank)?.let {
                                emitAnswer(sessionId, it)
                            }
                        }
                        "thinking" -> if (!subagent) block.optString("thinking").takeIf(String::isNotBlank)?.let {
                            if (currentThinkingBlockId == 0L || streamedThinking.toString() != it) {
                                currentThinkingBlockId += 1
                                streamedThinking.clear()
                                streamedThinking.append(it)
                                emitReasoningSummary(
                                    sessionId,
                                    it,
                                    force = true,
                                    startsNewBlock = true,
                                    isFinal = true,
                                )
                            }
                        }
                        "tool_use" -> emitToolStarted(sessionId, block)
                    }
                }
                if (!subagent) streamedText.clear()
                // Some Anthropic-compatible providers omit Claude Code's final
                // `result` envelope. An assistant end_turn is still authoritative;
                // tool_use means the agent must remain active for another turn.
                if (message.optString("stop_reason") == "end_turn" && !subagent) {
                    emitCompletedOnce(sessionId)
                    // v2k: a kept-alive turn waits for its `result` line (RESULT_GRACE_MILLIS) before giving up the process.
                    if (keepAliveTurn) endTurnSeenAtMillis = System.currentTimeMillis() else terminateActiveProcessGracefully()
                }
            }
            "user" -> {
                val content = json.optJSONObject("message")?.optJSONArray("content") ?: return
                for (index in 0 until content.length()) {
                    val block = content.optJSONObject(index) ?: continue
                    if (block.optString("type") == "tool_result") {
                        val toolId = block.optString("tool_use_id")
                        val toolName = toolNames.remove(toolId) ?: "Tool"
                        val result = block.optString("content")
                            .ifBlank { if (block.optBoolean("is_error")) "Tool failed" else "Completed successfully" }
                        eventBus.emit(RuntimeEvent.ToolCompleted(sessionId, toolName, sanitizeForDisplay(result)))
                    }
                }
            }
            "result" -> {
                if (json.optBoolean("is_error")) {
                    val message = json.optString("result").ifBlank { "Claude Code reported an error" }
                    throw IllegalStateException(message)
                }
                // B4.4 gap #5: the turn's tokens, and its cost where the person pays per token: Claude Code's own price for
                // the Anthropic API, the price table for another gateway's model it knows, nothing for a subscription.
                resultUsage(json)?.let { runCatching { com.jarves.mh.v2arch.coordinator.TelemetryHub.reportTurnCost(sessionId, it) } }
                // The structured result is Claude Code's authoritative terminal event.
                // Update the UI immediately instead of waiting for a PRoot/Node wrapper
                // that may remain alive after the answer has already completed.
                emitCompletedOnce(sessionId)
                // v2k: a kept-alive process stays for the chat's next message (the turn loop parks it).
                claudeResultSeen = true
                if (!keepAliveTurn) terminateActiveProcessGracefully()
            }
        }
    }

    private suspend fun emitReasoningSummary(
        sessionId: String,
        text: String,
        force: Boolean = false,
        startsNewBlock: Boolean = false,
        isFinal: Boolean = false,
    ) {
        val summary = sanitizeForDisplay(text).trim().take(2_000)
        if (summary.isBlank() && !startsNewBlock) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (startsNewBlock || isFinal || force || now - lastThinkingUpdateAt >= 150) {
            lastThinkingUpdateAt = now
            eventBus.emit(
                RuntimeEvent.ReasoningSummary(
                    sessionId = sessionId,
                    summary = summary,
                    blockId = currentThinkingBlockId,
                    startsNewBlock = startsNewBlock,
                    isFinal = isFinal,
                ),
            )
            pushForegroundProgress(R.string.rt_bridge_thinking)
        }
    }

    private suspend fun emitReasoningProgress(sessionId: String, tokens: Int) {
        if (tokens <= 0) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (tokens - lastReasoningTokens >= 25 || now - lastReasoningUpdateAt >= 500) {
            lastReasoningTokens = tokens
            lastReasoningUpdateAt = now
            eventBus.emit(RuntimeEvent.ReasoningProgress(sessionId, tokens))
            pushForegroundProgress(R.string.rt_bridge_thinking)
        }
    }

    private suspend fun emitToolStarted(sessionId: String, block: JSONObject) {
        val id = block.optString("id")
        if (id.isNotBlank() && !seenToolCalls.add(id)) return
        val name = block.optString("name", "Tool")
        if (id.isNotBlank()) toolNames[id] = name
        val input = block.optJSONObject("input") ?: JSONObject()
        val detail = when (name) {
            "Bash" -> input.optString("command").ifBlank { input.optString("description") }
            "Write", "Edit", "Read", "NotebookEdit" -> input.optString("file_path").ifBlank { input.optString("notebook_path") }
            "Glob" -> input.optString("pattern")
            "Grep" -> input.optString("pattern").let { pattern ->
                input.optString("path").takeIf(String::isNotBlank)?.let { "$pattern in $it" } ?: pattern
            }
            else -> input.optString("description").ifBlank { "Running $name" }
        }
        eventBus.emit(RuntimeEvent.ToolStarted(sessionId, name, sanitizeForDisplay(detail.ifBlank { "Running $name" })))
        pushForegroundProgress(R.string.rt_bridge_running_tool, name, detail.replace(Regex("\\s+"), " ").trim().take(80).ifBlank { name })
    }

    private fun terminalStatus(line: String): Pair<String, String>? = null

    private suspend fun emitCompletedOnce(sessionId: String) {
        if (finishedSessions.add(sessionId)) {
            eventBus.emit(RuntimeEvent.SessionCompleted(sessionId))
            // Post the completion notification immediately. Waiting for process
            // teardown is unsafe: the PRoot/Node wrapper can hang after the answer
            // is already done, which would freeze the notification on its last step.
            finishForegroundRuntime(
                completed = true,
                projectName = activeProjectSlug ?: AppStrings.get(context, R.string.rt_exec_default_project),
                detail = AppStrings.get(context, R.string.rt_bridge_finished, "Claude Code"),
            )
        }
    }

    private suspend fun emitFailureOnce(sessionId: String, reason: String) {
        if (finishedSessions.add(sessionId)) {
            eventBus.emit(RuntimeEvent.SessionFailed(sessionId, reason))
            if (userStopRequested) {
                cancelForegroundRuntime()
            } else {
                finishForegroundRuntime(
                    completed = false,
                    projectName = activeProjectSlug ?: AppStrings.get(context, R.string.rt_exec_default_project),
                    detail = reason,
                )
            }
        }
    }

    private fun sanitizeForDisplay(value: String): String {
        return value
            .replace(Regex("sk-[A-Za-z0-9_-]{8,}"), "sk-••••")
            .replace(Regex("(?i)(authorization|api[_-]?key)\\s*[:=]\\s*[^\\s,}]+"), "${'$'}1: ••••")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(600)
    }

    private fun buildContextPrompt(currentPrompt: String, history: List<ChatMessage>, guestWorkspacePath: String, projectKind: ProjectKind): String {
        // Filter out the current prompt (last user message), system greeting, and any error messages
        val priorMessages = history
            .filter { msg ->
                (msg.fromUser || !msg.welcome) &&
                !msg.text.startsWith("Failed to") &&
                !msg.text.startsWith("Error:") &&
                !msg.text.contains("API Error")
            }
            .dropLast(1) // Drop the current prompt which was just added
            .recentWithinCharacterBudget(MAX_CONVERSATION_HISTORY_CHARACTERS)

        val sb = StringBuilder()
        sb.appendLine("<project_workspace>")
        if (projectKind == ProjectKind.QUICK_PROJECT) {
            sb.appendLine("This is a lightweight project workspace at $guestWorkspacePath.")
            sb.appendLine("Respond conversationally, and use terminal or file tools whenever they are useful for the request.")
            sb.appendLine("Keep every file and command inside this project workspace.")
        } else {
            sb.appendLine("The current working directory $guestWorkspacePath is the project root.")
            sb.appendLine("Create and edit project files directly in this directory. Do not create another outer project folder unless the user explicitly asks for one.")
            sb.appendLine("When giving commands to the user, make them runnable from this project root.")
        }
        sb.appendLine("If this is an Android project, the phone already provides JDK 17, Android SDK 36, ARM64 Build Tools 35.0.0, Gradle 8.14.3, and an offline Maven repository.")
        sb.appendLine("For newly created Android projects, use AGP 8.11.0, Kotlin 1.9.22, compileSdk 36, and Java 17 so the preinstalled offline toolchain can build immediately.")
        sb.appendLine("The bundled Maven cache handles the base toolchain; Gradle may download project-specific libraries normally. Set android.useAndroidX=true for AndroidX or Compose projects.")
        sb.appendLine("Outlaw globally configures Gradle to use the SDK's ARM64 aapt2. Do not use the x86_64 Maven aapt2, investigate its architecture, or add android.aapt2FromMavenOverride to the project.")
        sb.appendLine("Use the installed `gradle` command for Android builds; do not ask the user to install Android Studio, an SDK, Gradle, ADB, or Termux.")
        sb.appendLine("For local servers, give a clear start command and never use a kill command that searches its own command text with pgrep, because it can terminate the terminal itself.")
        sb.appendLine("</project_workspace>")
        sb.appendLine()
        if (priorMessages.isEmpty()) {
            sb.appendLine(currentPrompt)
            return sb.toString()
        }
        sb.appendLine("<conversation_history>")
        sb.appendLine("The following is our prior conversation in this project. Continue naturally from where we left off.")
        sb.appendLine()
        for (msg in priorMessages) {
            val role = if (msg.fromUser) "User" else "Assistant"
            sb.appendLine("$role: ${msg.text}")
            if (msg.attachments.isNotEmpty()) {
                sb.appendLine("Attached files:")
                msg.attachments.forEach { attachment ->
                    sb.appendLine(com.jarves.mh.ui.obsidian.ChatMediaB2.promptLine(attachment, guestWorkspacePath))
                }
            }
            sb.appendLine()
        }
        sb.appendLine("</conversation_history>")
        sb.appendLine()
        sb.appendLine("Now, respond to this new message from the user:")
        sb.appendLine(currentPrompt)
        return sb.toString()
    }

    private fun ensureWorkspace(projectId: String): File {
        val base = File(context.filesDir, "workspaces/$projectId").apply { mkdirs() }.canonicalFile
        val rootPath = projectRoots[projectId].orEmpty()
        if (rootPath.isBlank()) return base
        val selected = File(base, rootPath).canonicalFile
        require(selected.toPath().startsWith(base.toPath())) { "Unsafe project root" }
        return selected.apply { mkdirs() }
    }

    fun configureProjectRoot(projectId: String, rootPath: String) {
        val normalized = rootPath.trim().trim('/')
        require(normalized.isBlank() || (!normalized.contains("..") && !normalized.startsWith('/'))) {
            "Unsafe project root"
        }
        val previous = projectRoots.put(projectId, normalized).orEmpty()
        if (previous != normalized) checkpointDir(projectId).deleteRecursively()
    }

    private fun checkpointDir(projectId: String) = File(context.filesDir, "checkpoints/$projectId/latest")

    private fun createCheckpoint(projectId: String, workspace: File) {
        val checkpoint = checkpointDir(projectId)
        // Keep the original baseline until every pending file is accepted or undone.
        if (File(checkpoint, "project").isDirectory && File(checkpoint, "changes.json").isFile) return
        checkpoint.deleteRecursively()
        val backup = File(checkpoint, "project").apply { mkdirs() }
        val workspacePath = workspace.canonicalFile.toPath()
        workspace.walkTopDown()
            .onEnter { directory ->
                val relative = if (directory == workspace) "" else directory.relativeTo(workspace).invariantSeparatorsPath
                directory == workspace || (!isInternalRuntimePath(relative) &&
                    !java.nio.file.Files.isSymbolicLink(directory.toPath()) &&
                        runCatching { directory.canonicalFile.toPath().startsWith(workspacePath) }.getOrDefault(false)
                    )
            }
            .filter {
                it.isFile &&
                    !isInternalRuntimePath(it.relativeTo(workspace).invariantSeparatorsPath) &&
                    !java.nio.file.Files.isSymbolicLink(it.toPath())
            }
            .forEach { source ->
                val relative = source.relativeTo(workspace).invariantSeparatorsPath
                val destination = safeWorkspaceFile(backup, relative)
                destination.parentFile?.mkdirs()
                source.copyTo(destination, overwrite = true)
            }
    }

    private fun saveChangedPaths(projectId: String, paths: List<String>) {
        val manifest = File(checkpointDir(projectId), "changes.json")
        manifest.parentFile?.mkdirs()
        val merged = (readChangedPaths(projectId) + paths)
            .filterNot(::isInternalRuntimePath)
            .distinct()
            .sorted()
        manifest.writeText(JSONArray(merged).toString())
    }

    private fun readChangedPaths(projectId: String): List<String> {
        val manifest = File(checkpointDir(projectId), "changes.json")
        if (!manifest.isFile) return emptyList()
        return runCatching {
            val array = JSONArray(manifest.readText())
            (0 until array.length()).map(array::getString)
        }.getOrDefault(emptyList())
    }

    private fun removeChangedPath(projectId: String, path: String) {
        val remaining = readChangedPaths(projectId).filterNot { it == path }
        if (remaining.isEmpty()) {
            checkpointDir(projectId).deleteRecursively()
        } else {
            File(checkpointDir(projectId), "changes.json").writeText(JSONArray(remaining).toString())
        }
    }

    private fun buildChangeDetails(projectId: String, workspace: File, paths: List<String>): List<ChangeItem> {
        val backup = File(checkpointDir(projectId), "project")
        return paths.map { path ->
            val beforeFile = safeWorkspaceFile(backup, path).takeIf(File::isFile)
            val afterFile = safeWorkspaceFile(workspace, path).takeIf(File::isFile)
            if (listOfNotNull(beforeFile, afterFile).any { it.length() > MAX_DIFF_FILE_BYTES }) {
                return@map ChangeItem(
                    path = path,
                    additions = 0,
                    deletions = 0,
                    diffLines = listOf(
                        DiffLine(
                            DiffLineType.INFO,
                            AppStrings.get(context, R.string.rt_diff_file_too_large),
                        ),
                    ),
                )
            }
            val before = beforeFile?.readBytes() ?: ByteArray(0)
            val after = afterFile?.readBytes() ?: ByteArray(0)
            val binary = before.any { it == 0.toByte() } || after.any { it == 0.toByte() }
            val (additions, deletions) = lineChanges(before, after)
            ChangeItem(
                path = path,
                additions = additions,
                deletions = deletions,
                diffLines = buildDiffLines(before, after),
                binary = binary,
            )
        }
    }

    private fun buildDiffLines(beforeBytes: ByteArray, afterBytes: ByteArray): List<DiffLine> {
        if (beforeBytes.any { it == 0.toByte() } || afterBytes.any { it == 0.toByte() }) {
            return listOf(DiffLine(DiffLineType.INFO, AppStrings.get(context, R.string.rt_diff_binary_changed)))
        }
        val before = textLines(beforeBytes)
        val after = textLines(afterBytes)
        if (before.size > MAX_RENDERED_DIFF_LINES || after.size > MAX_RENDERED_DIFF_LINES) {
            return listOf(
                DiffLine(
                    DiffLineType.INFO,
                    AppStrings.get(context, R.string.rt_diff_too_large, before.size, after.size),
                ),
            )
        }

        val lcs = Array(before.size + 1) { IntArray(after.size + 1) }
        for (oldIndex in before.lastIndex downTo 0) {
            for (newIndex in after.lastIndex downTo 0) {
                lcs[oldIndex][newIndex] = if (before[oldIndex] == after[newIndex]) {
                    lcs[oldIndex + 1][newIndex + 1] + 1
                } else {
                    maxOf(lcs[oldIndex + 1][newIndex], lcs[oldIndex][newIndex + 1])
                }
            }
        }

        val result = mutableListOf<DiffLine>()
        var oldIndex = 0
        var newIndex = 0
        while (oldIndex < before.size || newIndex < after.size) {
            when {
                oldIndex < before.size && newIndex < after.size && before[oldIndex] == after[newIndex] -> {
                    result += DiffLine(DiffLineType.CONTEXT, before[oldIndex], oldIndex + 1, newIndex + 1)
                    oldIndex++
                    newIndex++
                }
                newIndex < after.size && (oldIndex == before.size || lcs[oldIndex][newIndex + 1] >= lcs[oldIndex + 1][newIndex]) -> {
                    result += DiffLine(DiffLineType.ADDITION, after[newIndex], null, newIndex + 1)
                    newIndex++
                }
                oldIndex < before.size -> {
                    result += DiffLine(DiffLineType.DELETION, before[oldIndex], oldIndex + 1, null)
                    oldIndex++
                }
            }
        }
        return collapseUnchangedLines(result)
    }

    private fun collapseUnchangedLines(lines: List<DiffLine>): List<DiffLine> {
        val changedIndexes = lines.indices.filter { lines[it].type != DiffLineType.CONTEXT }
        if (changedIndexes.isEmpty()) return lines
        val visible = BooleanArray(lines.size)
        changedIndexes.forEach { changed ->
            for (index in maxOf(0, changed - DIFF_CONTEXT_LINES)..minOf(lines.lastIndex, changed + DIFF_CONTEXT_LINES)) {
                visible[index] = true
            }
        }
        val result = mutableListOf<DiffLine>()
        var index = 0
        while (index < lines.size) {
            if (visible[index]) {
                result += lines[index++]
            } else {
                val start = index
                while (index < lines.size && !visible[index]) index++
                result += DiffLine(DiffLineType.INFO, "… ${index - start} unchanged lines …")
            }
        }
        return result
    }

    private fun lineChanges(beforeBytes: ByteArray, afterBytes: ByteArray): Pair<Int, Int> {
        if (beforeBytes.any { it == 0.toByte() } || afterBytes.any { it == 0.toByte() }) {
            return (if (afterBytes.isNotEmpty()) 1 else 0) to (if (beforeBytes.isNotEmpty()) 1 else 0)
        }
        val before = textLines(beforeBytes)
        val after = textLines(afterBytes)
        if (before.size > MAX_DIFF_LINES || after.size > MAX_DIFF_LINES) {
            return maxOf(0, after.size - before.size) to maxOf(0, before.size - after.size)
        }
        var previous = IntArray(after.size + 1)
        before.forEach { oldLine ->
            val current = IntArray(after.size + 1)
            after.forEachIndexed { index, newLine ->
                current[index + 1] = if (oldLine == newLine) {
                    previous[index] + 1
                } else {
                    maxOf(previous[index + 1], current[index])
                }
            }
            previous = current
        }
        val common = previous[after.size]
        return (after.size - common) to (before.size - common)
    }

    private fun textLines(bytes: ByteArray): List<String> {
        if (bytes.isEmpty()) return emptyList()
        val lines = bytes.decodeToString().split('\n')
        return if (lines.lastOrNull().isNullOrEmpty()) lines.dropLast(1) else lines
    }

    private fun safeWorkspaceFile(root: File, relative: String): File {
        require(relative.isNotBlank() && !relative.startsWith('/')) { "Unsafe workspace path" }
        val file = File(root, relative)
        val rootPath = root.canonicalFile.toPath()
        val parentPath = (file.parentFile ?: root).canonicalFile.toPath()
        require(parentPath.startsWith(rootPath)) { "Workspace path escapes project" }
        return file
    }

    private fun snapshot(root: File): Map<String, String> = root.walkTopDown()
        .onEnter { directory ->
            directory == root || !isInternalRuntimePath(directory.relativeTo(root).invariantSeparatorsPath)
        }
        .filter { it.isFile && !isInternalRuntimePath(it.relativeTo(root).invariantSeparatorsPath) }
        .associate { it.relativeTo(root).path to FileDigestCache.digest(it, ::digest) }

    private fun changedFiles(root: File, before: Map<String, String>): List<String> {
        val after = snapshot(root)
        return (before.keys + after.keys).distinct().filter { before[it] != after[it] }.sorted()
    }

    private fun isInternalRuntimePath(path: String): Boolean {
        val normalized = path.replace('\\', '/')
        return normalized == ".claude.json" || IGNORED_DIRECTORY_NAMES.any { directory ->
            normalized == directory || normalized.startsWith("$directory/") || normalized.contains("/$directory/")
        }
    }

    private fun digest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun classifyRisk(tool: String, command: String?): RiskLevel {
        val preview = "${tool.lowercase()} ${command.orEmpty().lowercase()}"
        return when {
            listOf("rm -rf", "git push", "git reset", "sudo", "curl ").any(preview::contains) -> RiskLevel.HIGH
            tool in listOf("Write", "Edit", "NotebookEdit", "Bash") -> RiskLevel.REVIEW
            else -> RiskLevel.SAFE
        }
    }

    private fun keyChangedMessage() = AppStrings.get(context, R.string.rt_claude_key_changed_mid_turn)

    private fun friendlyError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            error is ProviderSessionException -> message
            message.contains("user not found", true) -> "User not found. Check the API key and provider account."
            message.contains("checksum", true) -> "Runtime verification failed. Nothing unverified was executed."
            message.contains("HTTP 401", true) || message.contains("authentication", true) -> "The provider rejected the saved API key."
            message.isBlank() -> "The real Claude Code runtime could not start."
            else -> message.take(500)
        }
    }

    /**
     * Mirrors what Claude Code is doing right now into the foreground-service
     * notification, so the notification panel shows the real task progress.
     * Throttled because each update is a service round-trip.
     */
    /** Localized variant; resolves the string only when the throttle allows an update. */
    private fun pushForegroundProgress(@androidx.annotation.StringRes id: Int, vararg args: Any) {
        if (activeSessionId == null) return
        if (android.os.SystemClock.elapsedRealtime() - lastForegroundProgressAt < FOREGROUND_PROGRESS_MIN_INTERVAL_MS) return
        pushForegroundProgress(AppStrings.get(context, id, *args))
    }

    private fun pushForegroundProgress(detailRaw: String) {
        if (activeSessionId == null) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastForegroundProgressAt < FOREGROUND_PROGRESS_MIN_INTERVAL_MS) return
        lastForegroundProgressAt = now
        val detail = detailRaw.replace(Regex("\\s+"), " ").trim().take(110)
        val elapsedMs = taskStartedAtElapsedRealtime.takeIf { it > 0 }?.let { now - it } ?: 0L
        val text = if (elapsedMs > 0L) "$detail · ${formatElapsedShort(elapsedMs)}" else detail
        runCatching {
            context.startService(
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_PROGRESS)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, activeProjectSlug)
                    .putExtra(RuntimeExecutionService.EXTRA_DETAIL, text),
            )
        }
    }

    private fun formatElapsedShort(milliseconds: Long): String {
        val totalSeconds = milliseconds / 1_000L
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
    }

    /**
     * Destroys the CLI process, escalating to a force kill if the PRoot/Node
     * wrapper ignores the graceful signal. Without this, a hung wrapper would
     * block session cleanup forever after the answer was already delivered.
     */
    private fun terminateActiveProcessGracefully() {
        val running = activeProcess ?: return
        Thread {
            runCatching {
                running.destroy()
                Thread.sleep(3_000)
                if (running.isAlive) running.destroyForcibly()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun startForegroundRuntime(projectName: String) {
        // Android 12+ refuses a foreground-service start while the app is in the background
        // (ForegroundServiceStartNotAllowedException): run the turn anyway instead of failing it.
        runCatching {
            ContextCompat.startForegroundService(
                context,
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_START)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, projectName)
                    .putExtra(RuntimeExecutionService.EXTRA_AGENT, RuntimeExecutionService.agentName(com.jarves.mh.model.AgentKind.CLAUDE_CODE)),
            )
        }.onFailure { android.util.Log.w("RuntimeBridge", "Foreground service not started: ${it.javaClass.simpleName}") }
    }

    private fun finishForegroundRuntime(completed: Boolean, projectName: String, detail: String) {
        // The first completion/failure post wins; later cleanup must not duplicate it.
        if (foregroundResultPosted) return
        foregroundResultPosted = true
        runCatching {
            context.startService(
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(
                        if (completed) RuntimeExecutionService.ACTION_COMPLETE
                        else RuntimeExecutionService.ACTION_FAILED,
                    )
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, projectName)
                    .putExtra(RuntimeExecutionService.EXTRA_DETAIL, detail),
            )
        }.onFailure { error ->
            Log.w("ClaudeBridge", "Could not post task result notification: ${error.javaClass.simpleName}")
            context.stopService(android.content.Intent(context, RuntimeExecutionService::class.java))
        }
    }

    private fun cancelForegroundRuntime() {
        if (foregroundResultPosted) return
        foregroundResultPosted = true
        runCatching {
            context.startService(
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_CANCELLED),
            )
        }.onFailure {
            context.stopService(android.content.Intent(context, RuntimeExecutionService::class.java))
        }
    }

    private class ProviderSessionException(message: String) : IllegalStateException(message)

    companion object {
        /** v2k: this engine's id in the warm pool and its saved verdicts. */
        internal const val WARM_ENGINE = "claude"
        /** v2k: the secret's slot in the warm key's hash input (the key holds no raw value). */
        private const val WARM_SECRET_SLOT = "\u0000secret"
        /** v2k: how long a kept-alive turn waits for `result` after an assistant end_turn before ending as before. */
        private const val RESULT_GRACE_MILLIS = 5_000L
        /** v2k (critic S2): the first-event silence after which a fresh, stdin-open Claude Code counts as « silent warm ». */
        private const val COLD_FIRST_EVENT_MILLIS = 90_000L
        /**
         * v2k (critic S4): no output at all for this long in a kept-alive turn: stdin closed, the turn ends on exit. 10 min
         * (critic R2 S5): a silent PRoot build or a slow answer to an approval card only loses warm past that.
         */
        private const val KEEPALIVE_SILENCE_MILLIS = 600_000L
        /**
         * v2k (critic S5 / R2 S4): once the CLI is seen counting across messages, a warm process that used this many
         * round-trips is retired (`--max-turns` is 25).
         */
        private const val WARM_MAX_ROUNDS = 10
        /** The `--max-turns` value ClaudeCliInvocation.plan passes. */
        private const val CLAUDE_MAX_TURNS = ClaudeCliInvocation.MAX_TURNS
        /** How long the S3 re-run waits for the retired warm process to exit before resuming its session. */
        private const val WARM_EXIT_WAIT_MILLIS = 2_000L
        private const val MAX_DIFF_LINES = 2_000
        private const val MAX_RENDERED_DIFF_LINES = 600
        private const val MAX_DIFF_FILE_BYTES = 1_000_000L
        private const val DIFF_CONTEXT_LINES = 3
        private const val FOREGROUND_PROGRESS_MIN_INTERVAL_MS = 750L
        private const val MAX_CONVERSATION_HISTORY_CHARACTERS = 160_000
        private val IGNORED_DIRECTORY_NAMES = setOf(
            ".claude",
            ".git",
            ".gradle",
            ".idea",
            ".next",
            ".dart_tool",
            ".venv",
            "build",
            "dist",
            "node_modules",
            "target",
            "venv",
        )
    }
}
