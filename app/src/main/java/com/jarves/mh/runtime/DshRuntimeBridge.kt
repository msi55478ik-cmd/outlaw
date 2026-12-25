package com.jarves.mh.runtime

import android.content.Context
import android.util.Log
import androidx.core.content.ContextCompat
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * [RuntimeBridge] driving the official DeepSeek Harness (`dsh`) in headless
 * one-shot mode: `dsh --profile headless "<task>"`.
 *
 * Verified contract (dsh 0.1.2-rc.1): the final answer goes to stdout, provider
 * reasoning deltas stream under a `dsh: reasoning:` heading, failures print
 * `dsh: <CODE>: <message>`, exit 0 means the turn completed. Because the
 * native launcher merges stdout+stderr into one capture file, this bridge
 * separates the streams by the `dsh:` diagnostic prefix.
 *
 * Auth and model selection are fully non-interactive: keys travel in the
 * process environment (`DEEPSEEK_API_KEY` for the native route, one shared
 * `MH_DSH_API_KEY` for hand-declared routes) and `$DSH_HOME/settings.yaml`
 * carries the default model plus any custom provider route.
 */
class DshRuntimeBridge(
    private val context: Context,
    private val secretFor: (ProviderProfile) -> String?,
    /**
     * HF126 SEC-DSH: dsh runs with `DSH_PERMISSION_MODE=danger-full-access` and has no approval channel, so it may only
     * run in a project the person explicitly set to « Auto ». Unknown wiring fails closed (« Demander » = refused).
     */
    private val approvalModeFor: (projectId: String) -> ProjectApprovalMode = { ProjectApprovalMode.DEMANDER },
) : RuntimeBridge {
    private val installer = RuntimeInstaller(context)
    private val checkpoints = WorkspaceCheckpoints(context.filesDir, context)
    private val eventBus = MutableSharedFlow<RuntimeEvent>(extraBufferCapacity = 64)
    override val events: Flow<RuntimeEvent> = eventBus
    private val finishedSessions = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var activeProcess: Process? = null
    @Volatile private var activeSessionId: String? = null
    @Volatile private var userStopRequested: Boolean = false
    @Volatile private var activeProjectSlug: String? = null
    @Volatile private var taskStartedAtElapsedRealtime: Long = 0L
    @Volatile private var lastForegroundProgressAt: Long = 0L
    @Volatile private var foregroundResultPosted: Boolean = false
    @Volatile private var lastThinkingUpdateAt: Long = 0L

    /** v21 (critic v2k R3 S4): TEST-ONLY spawn seam ([CliBridgeTestSeam]); always null in the app. */
    @androidx.annotation.VisibleForTesting
    @Volatile internal var testSeam: CliBridgeTestSeam? = null

    /** v2k: the dsh SDK process kept warm between messages of one chat (UNVERIFIED on a real phone). */

    private val warmPool = CliWarmPool<ProcessWarmSession>(WARM_ENGINE).also { pool ->
        pool.rememberVerdicts(
            PrefsCliWarmVerdicts(context.getSharedPreferences(PrefsCliWarmVerdicts.FILE, Context.MODE_PRIVATE), WARM_ENGINE),
        ) { installer.installedAgentVersions()[com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS].orEmpty() }
        WarmCliSessions.register(pool, this)
    }

    /** v2k: ends the warm dsh process, if any (engine switch, sign-out, key delete, memory trim). */
    fun shutdownWarmSession() = warmPool.shutdown()

    /** v2k (Android 14+ BACKGROUND): ends the warm process only if idle for at least [idleMillis]. */
    fun shutdownWarmSessionIfIdle(idleMillis: Long): Boolean = warmPool.shutdownIfIdleFor(idleMillis)

    override suspend fun startSession(projectId: String, projectSlug: String, projectKind: ProjectKind, prompt: String, conversationHistory: List<ChatMessage>, provider: ProviderProfile): String = StoppableStart.io(onStop = { userStopRequested = true; activeProcess?.destroy() }, onBegin = { userStopRequested = false }) {
        // v2k (critic R1 M1, R2 S2): read before any secret is: a shutdown (sign-out, key delete, engine switch…) landing
        // anywhere in this turn means its process is never parked.
        val warmEpoch = warmPool.turnEpoch()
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
        lastThinkingUpdateAt = 0L
        eventBus.emit(RuntimeEvent.SessionStarted(sessionId))
        pushForegroundProgress(R.string.rt_bridge_starting, "DeepSeek Harness")
        val secret = secretFor(provider).orEmpty().ifBlank { localServerPlaceholderKey(provider) }
        if (secret.isBlank()) {
            eventBus.emit(RuntimeEvent.SessionFailed(sessionId, "No API key is saved for ${provider.kind.title}."))
            return@io sessionId
        }
        if (provider.kind == ProviderKind.CLAUDE) {
            eventBus.emit(
                RuntimeEvent.SessionFailed(
                    sessionId,
                    DshFailure.CLAUDE_UNSUPPORTED.message,
                ),
            )
            return@io sessionId
        }
        // HF126 SEC-DSH: never in « Demander » or « Plan » — dsh would act without asking. Refused before any launch.
        if (approvalModeFor(projectId) != ProjectApprovalMode.AUTO) {
            eventBus.emit(RuntimeEvent.SessionFailed(sessionId, DshFailure.AUTO_ONLY.message))
            return@io sessionId
        }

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
            val seam = testSeam
            val installed = seam?.installed ?: installer.installedRuntime()
            if (seam == null) {
                check(installer.isAgentInstalled(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS)) {
                    DshFailure.NOT_INSTALLED.message
                }
                installer.ensureDshAndroidCompatibility()
            }
            val workspace = checkpoints.ensureWorkspace(projectId)
            checkpoints.createCheckpoint(projectId, workspace)
            val before = checkpoints.snapshot(workspace)
            val baseRoute = DshRouteMapper.forProfile(provider)
            val environment = linkedMapOf(
                "DSH_HOME" to DSH_HOME_GUEST_PATH,
                // dsh has no approval channel here: this mode is only reached in an « Auto » project
                // (checked at the top of startSession, HF126 SEC-DSH), never in « Demander » or « Plan ».
                "DSH_PERMISSION_MODE" to "danger-full-access",
                baseRoute.keyEnv to secret,
            )
            if (baseRoute.keyEnv != FALLBACK_KEY_ENV) environment.remove(FALLBACK_KEY_ENV)
            val guestWorkspacePath = "/workspace/$projectSlug"
            val model = provider.model.ifBlank { baseRoute.defaultModel }

            // v2k: this chat's warm dsh, when it already holds exactly this chat's user side and runs with the same route,
            // key, model and project. It keeps its own settings and gateway: nothing is rewritten under it.
            val providerKey = "${provider.kind.name}|${provider.baseUrl}|$model"
            val warmKey = CliWarmPool.key(
                // Critic N7: "" — no effort setting reaches dsh's launch; anything that changes it is in the environment.
                projectId, model, "", ProjectApprovalMode.AUTO.name, environment,
                providerKey, baseRoute.toString(), provider.openRouterProviders.toString(), projectSlug,
            )
            val taken = warmPool.take(warmKey, ClaudeCliInvocation.fingerprintBefore(projectId, providerKey, conversationHistory))
            takenWarm = taken
            val warm = taken?.takeIf { session -> sendToWarm(session, prompt) }
            if (warm == null) takenWarm = null // a silent one was already shut by confirm()
            val keepAlive = warm != null || !warmPool.warmUnsupported
            var route = baseRoute
            if (warm == null) {
                openRouterGateway = if (
                    provider.kind == ProviderKind.LLM_ROUTER && provider.openRouterProviders.isNotEmpty()
                ) OpenRouterRoutingGateway(provider, secret).start() else null
                route = openRouterGateway?.takeIf { baseRoute.custom != null }?.let { gateway ->
                    baseRoute.copy(custom = baseRoute.custom?.copy(baseUrl = gateway.url))
                } ?: baseRoute
                writeDshSettings(installed.rootfs, route, provider)
            }

            // 0.2.6 item 4: the built-in UI/UX skill (flawless-ui-ux, offline copy) in ~/.dsh/skills.
            BuiltinUiSkill.forGuest(context, installed.rootfs, listOf("deepseek-harness"))
            val command = listOf("/usr/local/bin/dsh", "--profile", "sdk")
            Log.d("DshBridge", "Route: ${route.name}, Model: ${provider.model}, warm: ${warm != null}, keep-alive: $keepAlive")
            // A stop during the warm wait spawns nothing (AgyStoppedBeforeSpawn ends the turn as « Stopped by user »).
            val process = warm?.process ?: warmPool.freshUnlessStopped({ userStopRequested }) {
                seam?.spawn?.invoke(command, environment) ?: installer.process(
                    installed.proot,
                    installed.rootfs,
                    workspace,
                    environment,
                    command,
                    guestWorkspacePath = guestWorkspacePath,
                    // dsh's editor saves through an atomic temp-file rename. PRoot's
                    // hard-link emulation turns that rename into a dangling `.l2s`
                    // symlink after the temp file is removed, losing the real file.
                    emulateHardLinks = false,
                )
            }
            activeProcess = process
            if (userStopRequested) process.destroy()
            val sdkResult = runSdkSession(
                process = process,
                sessionId = sessionId,
                route = route,
                model = model,
                guestWorkspacePath = guestWorkspacePath,
                // A warm dsh session already holds the chat: only the new message goes (sent by sendToWarm).
                prompt = if (warm != null) prompt else buildContextPrompt(prompt, conversationHistory, guestWorkspacePath, projectKind),
                warm = warm,
                keepAlive = keepAlive,
            )
            if (sdkResult.kept && !userStopRequested && process.isAlive && !warmPool.warmUnsupported) {
                val session = warm ?: (process as FileOutputProcess).outputFile.let { log ->
                    ProcessWarmSession(
                        key = warmKey,
                        process = process,
                        outputFile = log,
                        offset = 0L,
                        conversation = null,
                        wireSessionId = sessionId,
                        // Critic N4: the parked process's output log (the chat's stream) goes with it.
                        resources = listOfNotNull(openRouterGateway).map { gateway -> AutoCloseable { gateway.close() } } +
                            AutoCloseable { log.delete() },
                    )
                }
                // The gateway now lives as long as the parked process.
                openRouterGateway = null
                session.offset = sdkResult.offset
                session.conversation = ClaudeCliInvocation.fingerprint(projectId, providerKey, ClaudeCliInvocation.userParts(conversationHistory))
                if (warm != null) {
                    warm.turns++
                    warmPool.markWorks()
                }
                activeProcess = null
                takenWarm = null
                warmPool.park(session, warmEpoch)
            } else if (sdkResult.kept) {
                // Kept by the turn but not parked (a stop landed, the process died): the SDK's own shutdown path.
                runCatching { process.outputStream.close() }
                process.destroy()
            }
            val exit = if (sdkResult.kept) 0 else process.waitFor()
            exitCode = exit
            Log.d("DshBridge", if (sdkResult.kept) "SDK turn ended; process kept for the chat" else "SDK process exited with code $exit")
            val changed = checkpoints.changedFiles(workspace, before)
            if (changed.isNotEmpty()) {
                Log.d("DshBridge", "Changed files: ${changed.size}")
                checkpoints.saveChangedPaths(projectId, changed)
                val details = checkpoints.buildChangeDetails(projectId, workspace, checkpoints.readChangedPaths(projectId))
                eventBus.emit(RuntimeEvent.FilesChanged(sessionId, details))
            } else if (!File(checkpoints.checkpointDir(projectId), "changes.json").isFile) {
                acceptLastChanges(projectId)
            }
            // `turn/end` is the authoritative result. Some Android/PRoot builds keep
            // the SDK wrapper alive after acknowledging shutdown, so cleanup may end
            // it with SIGKILL and produce 137 even though the turn completed normally.
            if (sdkResult.completed && sdkResult.failure.isBlank() && !userStopRequested) {
                emitCompletedOnce(sessionId)
                finishForegroundRuntime(
                    completed = true,
                    projectName = projectSlug,
                    detail = AppStrings.get(context, R.string.rt_bridge_finished_in, "DeepSeek Harness", projectSlug),
                )
            } else {
                if (userStopRequested) throw DshSessionException("Stopped by user")
                error(sdkResult.failure.ifBlank { "DeepSeek Harness stopped with exit code $exit" })
            }
        }.onFailure { error ->
            // SEC-P5e (RV-125 #6): never the throwable (its message is the SDK's failure text); class and exit code only.
            Log.e("DshBridge", "Session failed: ${error.javaClass.simpleName}, exit code ${exitCode ?: "none"}")
            val message = friendlyError(error)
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
     * One dsh SDK turn. Fresh: initialize, then session/prompt. [warm] (v2k): the prompt was already written by
     * [sendToWarm] to a process that answered it; this reads its turn from the warm offset. [keepAlive]: a turn that
     * completes sends no `shutdown` and returns `kept` with the offset the next turn starts from.
     */
    private suspend fun runSdkSession(
        process: Process,
        sessionId: String,
        route: DshRoute,
        model: String,
        guestWorkspacePath: String,
        prompt: String,
        warm: ProcessWarmSession? = null,
        keepAlive: Boolean = false,
    ): DshSdkRunResult {
        val outputFile = warm?.outputFile ?: (process as? FileOutputProcess)?.outputFile
            ?: error("Unsupported Android runtime process")
        val writer = process.outputStream.bufferedWriter()
        // The dsh-side session id is the one the process was started for (its first turn's); events go to this turn's.
        val wireSessionId = warm?.wireSessionId ?: sessionId
        val parser = DshSdkProtocolParser(wireSessionId, promptId = warm?.let { warmPromptId(it) } ?: SDK_PROMPT_ID)
        var outputOffset = warm?.offset ?: 0L
        val pendingOutput = StringBuilder()
        var kept = false
        var promptSent = warm != null
        var sawRunning = false
        var completed = false
        var sawActivity = false
        var shutdownSent = false
        var shutdownSentAt = 0L
        var forcedShutdown = false
        var inputClosed = false
        var discardingOversizedLine = false
        var failure = ""

        fun send(method: String, id: Int, params: JSONObject? = null) {
            val frame = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", id)
                .put("method", method)
            if (params != null) frame.put("params", params)
            writer.write(frame.toString())
            writer.newLine()
            writer.flush()
        }

        fun closeInput() {
            if (inputClosed) return
            inputClosed = true
            runCatching { writer.close() }
        }

        fun finishTurnAndShutdown() {
            if (shutdownSent || kept) return
            completed = sawActivity && failure.isBlank()
            if (!completed && failure.isBlank()) {
                failure = DshFailure.STOPPED_BEFORE_PROMPT.message
            }
            // v2k: a good turn of a kept-alive process ends here; dsh keeps its session for the chat's next message.
            if (keepAlive && completed && process.isAlive) {
                kept = true
                return
            }
            shutdownSent = true
            shutdownSentAt = android.os.SystemClock.elapsedRealtime()
            send("shutdown", SDK_SHUTDOWN_ID)
        }

        if (warm == null) {
            send(
                method = "initialize",
                id = SDK_INITIALIZE_ID,
                params = JSONObject()
                    .put("cwd", guestWorkspacePath)
                    .put("provider", route.name)
                    .put("model", model),
            )
        }

        suspend fun handle(protocolEvent: DshSdkProtocolEvent) {
            when (protocolEvent) {
                DshSdkProtocolEvent.Initialized -> if (!promptSent) {
                    send(
                        method = "session/prompt",
                        id = SDK_PROMPT_ID,
                        params = JSONObject()
                            .put("sessionId", wireSessionId)
                            .put(
                                "contentBlocks",
                                JSONArray().put(JSONObject().put("type", "text").put("text", prompt)),
                            ),
                    )
                    promptSent = true
                }
                DshSdkProtocolEvent.PromptAccepted -> Unit
                is DshSdkProtocolEvent.Status -> {
                    if (protocolEvent.running) {
                        sawRunning = true
                        pushForegroundProgress(R.string.rt_bridge_working, "DeepSeek Harness")
                    } else if (sawRunning && !shutdownSent) {
                        finishTurnAndShutdown()
                    }
                }
                is DshSdkProtocolEvent.Reasoning -> {
                    sawActivity = true
                    emitReasoningSummary(
                        sessionId = sessionId,
                        text = protocolEvent.text,
                        blockId = protocolEvent.blockId,
                        startsNewBlock = protocolEvent.startsNewBlock,
                        isFinal = protocolEvent.isFinal,
                        force = protocolEvent.startsNewBlock || protocolEvent.isFinal,
                    )
                }
                is DshSdkProtocolEvent.ToolStarted -> {
                    sawActivity = true
                    eventBus.emit(
                        RuntimeEvent.ToolStarted(sessionId, protocolEvent.name, protocolEvent.detail),
                    )
                }
                is DshSdkProtocolEvent.ToolCompleted -> {
                    sawActivity = true
                    eventBus.emit(
                        RuntimeEvent.ToolCompleted(sessionId, protocolEvent.name, protocolEvent.summary),
                    )
                }
                is DshSdkProtocolEvent.AssistantText -> if (protocolEvent.text.isNotEmpty()) {
                    sawActivity = true
                    eventBus.emit(RuntimeEvent.AssistantDelta(sessionId, protocolEvent.text))
                }
                is DshSdkProtocolEvent.Failed -> failure = protocolEvent.message
                is DshSdkProtocolEvent.HardDenied -> {
                    // CRITIC_F5 S3: dsh has no approval channel, so Outlaw's hard-deny list is enforced on its stream: the
                    // call is announced before it runs, and dsh is stopped there; the turn ends « bloqué ».
                    failure = DshFailure.BLOCKED.message
                    runCatching { activeProcess?.destroyForcibly() }
                }
                DshSdkProtocolEvent.TurnCompleted -> {
                    // Some dsh builds finish a turn without publishing the expected
                    // follow-up `session.status: idle` notification. Treat turn/end
                    // as authoritative so the UI cannot remain stuck in Running.
                    sawActivity = true
                    finishTurnAndShutdown()
                }
                DshSdkProtocolEvent.ShutdownAcknowledged -> closeInput()
                DshSdkProtocolEvent.Ignored -> Unit
            }
        }

        val utf8 = Utf8ChunkDecoder()
        outputLoop@ while (process.isAlive || outputFile.length() > outputOffset) {
            if (
                process.isAlive &&
                !forcedShutdown &&
                shutdownSentAt > 0L &&
                android.os.SystemClock.elapsedRealtime() - shutdownSentAt >= SDK_SHUTDOWN_TIMEOUT_MS
            ) {
                closeInput()
                forcedShutdown = true
                Log.w("DshBridge", "SDK acknowledged completion but did not exit; stopping its runtime wrapper")
                process.destroyForcibly()
            }
            val available = outputFile.length() - outputOffset
            if (available <= 0) {
                delay(50)
                continue
            }
            val bytes = ByteArray(minOf(available, 16L * 1024).toInt())
            val count = RandomAccessFile(outputFile, "r").use { file ->
                file.seek(outputOffset)
                file.read(bytes)
            }
            if (count <= 0) continue
            outputOffset += count
            var decoded = utf8.decode(bytes, count)
            if (discardingOversizedLine) {
                val end = decoded.indexOf('\n')
                if (end < 0) continue
                decoded = decoded.substring(end + 1)
                discardingOversizedLine = false
            }
            pendingOutput.append(decoded)
            var newline = pendingOutput.indexOf("\n")
            while (newline >= 0) {
                val line = pendingOutput.substring(0, newline).trimEnd('\r')
                pendingOutput.delete(0, newline + 1)
                if (line.isNotBlank() && !parser.consumeDuplicateAssistantMessage(line)) {
                    handle(parser.parseLine(line))
                }
                // v2k: the turn of a kept-alive process is over; what follows belongs to the next one.
                if (kept) break@outputLoop
                newline = pendingOutput.indexOf("\n")
            }
            if (pendingOutput.length > MAX_DSH_PROTOCOL_LINE_CHARS) {
                val duplicate = parser.consumeDuplicateAssistantMessage(pendingOutput)
                pendingOutput.clear()
                discardingOversizedLine = true
                if (!duplicate) {
                    handle(DshSdkProtocolEvent.Failed(DshFailure.OVERSIZED.message))
                }
            }
        }
        if (kept) {
            // Bytes already read past the turn's end belong to the next turn (read again from this offset).
            val unread = pendingOutput.toString().toByteArray(Charsets.UTF_8).size
            return DshSdkRunResult(completed = completed, failure = failure, kept = true, offset = outputOffset - unread)
        }
        pendingOutput.toString().trim().takeIf(String::isNotBlank)?.let {
            if (!parser.consumeDuplicateAssistantMessage(it)) handle(parser.parseLine(it))
        }
        closeInput()
        return DshSdkRunResult(completed = completed, failure = failure)
    }

    /** v2k: the session/prompt id of a warm turn (one per turn, never the fresh 1/2/3 ids). */
    private fun warmPromptId(session: ProcessWarmSession): Int = SDK_WARM_PROMPT_BASE_ID + session.turns

    /**
     * v2k: writes this message as a session/prompt to a warm dsh process, on the session it already holds. True when dsh
     * answered that request (its `{messageId}` admission, sent at once) within the first-answer timeout; otherwise the
     * warm process is shut down and the turn runs in a fresh process, as before v2k ([CliWarmPool.confirm]).
     */
    private fun sendToWarm(session: ProcessWarmSession, prompt: String): Boolean {
        val id = warmPromptId(session)
        val frame = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", "session/prompt")
            .put(
                "params",
                JSONObject()
                    .put("sessionId", session.wireSessionId)
                    .put("contentBlocks", JSONArray().put(JSONObject().put("type", "text").put("text", prompt))),
            )
        val baseline = session.outputFile.length()
        val written = runCatching {
            session.process.outputStream.write((frame.toString() + "\n").toByteArray(Charsets.UTF_8))
            session.process.outputStream.flush()
        }.isSuccess
        val answered = written && CliWarmPool.awaitLine(
            session.process, session.outputFile, baseline, warmPool.firstAnswerTimeoutMillis,
            isAnswer = { line -> isAnswerTo(line, id) },
            stopped = { userStopRequested },
        )
        if (!warmPool.confirm(session, answered, stopped = userStopRequested)) return false
        // The turn reads from here, the admission line included (an error answer is this turn's failure).
        session.offset = baseline
        return true
    }

    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {
        // Headless one-shot runs expose no approval channel, which is why dsh only runs in « Auto » projects (HF126 SEC-DSH).
    }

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

    fun configureProjectRoot(projectId: String, rootPath: String) {
        checkpoints.configureProjectRoot(projectId, rootPath)
    }

    private suspend fun acceptLastChanges(projectId: String) {
        withContext(Dispatchers.IO) {
            checkpoints.checkpointDir(projectId).deleteRecursively()
        }
    }

    private fun writeDshSettings(rootfs: File, route: DshRoute, provider: ProviderProfile) = DshSettingsFile.write(rootfs, route, provider)

    private suspend fun emitReasoningSummary(
        sessionId: String,
        text: String,
        blockId: Long,
        startsNewBlock: Boolean,
        isFinal: Boolean,
        force: Boolean = false,
    ) {
        val now = android.os.SystemClock.elapsedRealtime()
        // Reasoning arrives as a cumulative value. Skip throttled frames before doing
        // any text work so a long-running agent cannot repeatedly scan a multi-MB string.
        if (!force && now - lastThinkingUpdateAt < 400) return
        val summary = compactDshText(text, MAX_DSH_REASONING_BUFFER, MAX_DSH_REASONING_SUMMARY)
        if (summary.isBlank()) return
        lastThinkingUpdateAt = now
        eventBus.emit(
            RuntimeEvent.ReasoningSummary(
                sessionId = sessionId,
                summary = summary,
                blockId = blockId,
                startsNewBlock = startsNewBlock,
                isFinal = isFinal,
            ),
        )
        pushForegroundProgress(R.string.rt_bridge_thinking)
    }

    private suspend fun emitCompletedOnce(sessionId: String) {
        if (finishedSessions.add(sessionId)) {
            eventBus.emit(RuntimeEvent.SessionCompleted(sessionId))
            finishForegroundRuntime(
                completed = true,
                projectName = activeProjectSlug ?: AppStrings.get(context, R.string.rt_exec_default_project),
                detail = AppStrings.get(context, R.string.rt_bridge_finished, "DeepSeek Harness"),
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

    private fun friendlyError(error: Throwable): String {
        val message = error.message.orEmpty()
        return when {
            error is DshSessionException && message.isMeaningfulDshText() -> message
            message.contains("authentication", true) ||
                message.contains("invalid api key", true) ||
                message.contains("autherror", true) ||
                message.contains("expired", true) ||
                message.contains("quota", true) ||
                message.contains("rate limit", true) ||
                listOf("401", "403", "429").any { code ->
                    message.contains(code) && (message.contains("auth", true) || message.contains("HTTP", true))
                } ->
                "The provider rejected the saved API key."
            message.contains("missing_credential", true) ->
                DshFailure.NO_KEY.message
            message.contains("not installed", true) -> message.take(300)
            !message.isMeaningfulDshText() -> DshFailure.COULD_NOT_START.message
            else -> message.take(500)
        }
    }

    private fun buildContextPrompt(currentPrompt: String, history: List<ChatMessage>, guestWorkspacePath: String, projectKind: ProjectKind): String {
        val priorMessages = history
            .filter { msg ->
                (msg.fromUser || !msg.welcome) &&
                !msg.text.startsWith("Failed to") &&
                !msg.text.startsWith("Error:") &&
                !msg.text.contains("API Error")
            }
            .dropLast(1)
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
        if (installer.isStackInstalled(DevStack.ANDROID)) {
            sb.appendLine("If this is an Android project, the phone already provides JDK 17, Android SDK 36, ARM64 Build Tools 35.0.0, Gradle 8.14.3, and an offline Maven repository.")
            sb.appendLine("For newly created Android projects, use AGP 8.11.0, Kotlin 1.9.22, compileSdk 36, and Java 17 so the preinstalled offline toolchain can build immediately.")
            sb.appendLine("The bundled Maven cache handles the base toolchain; Gradle may download project-specific libraries normally. Set android.useAndroidX=true for AndroidX or Compose projects.")
            sb.appendLine("Outlaw globally configures Gradle to use the SDK's ARM64 aapt2. Do not use the x86_64 Maven aapt2, investigate its architecture, or add android.aapt2FromMavenOverride to the project.")
            sb.appendLine("Use the installed `gradle` command for Android builds; do not ask the user to install Android Studio, an SDK, Gradle, ADB, or Termux.")
        } else {
            sb.appendLine("The optional Android build toolchain is not installed in this Outlaw runtime. You may create Android project files, but do not claim that Gradle, the Android SDK, or aapt2 is available and do not present build or install commands as verified. Tell the user to add the Android development stack in Outlaw Settings before building.")
        }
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
                    sb.appendLine("- ${attachment.displayName}: $guestWorkspacePath/${attachment.relativePath} (${attachment.mimeType})")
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

    private fun startForegroundRuntime(projectName: String) {
        // Android 12+ refuses a foreground-service start while the app is in the background
        // (ForegroundServiceStartNotAllowedException): run the turn anyway instead of failing it.
        runCatching {
            ContextCompat.startForegroundService(
                context,
                android.content.Intent(context, RuntimeExecutionService::class.java)
                    .setAction(RuntimeExecutionService.ACTION_START)
                    .putExtra(RuntimeExecutionService.EXTRA_PROJECT_NAME, projectName),
            )
        }.onFailure { android.util.Log.w("RuntimeBridge", "Foreground service not started: ${it.javaClass.simpleName}") }
    }

    private fun finishForegroundRuntime(completed: Boolean, projectName: String, detail: String) {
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
            Log.w("DshBridge", "Could not post task result notification: ${error.javaClass.simpleName}")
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

    private class DshSessionException(message: String) : IllegalStateException(message)

    companion object {
        const val DSH_HOME_GUEST_PATH = "/root/.dsh"
        const val FALLBACK_KEY_ENV = "MH_DSH_API_KEY"
        private const val FOREGROUND_PROGRESS_MIN_INTERVAL_MS = 750L
        private const val MAX_CONVERSATION_HISTORY_CHARACTERS = 160_000
        private const val SDK_INITIALIZE_ID = 1
        private const val SDK_PROMPT_ID = 2
        private const val SDK_SHUTDOWN_ID = 3
        private const val SDK_SHUTDOWN_TIMEOUT_MS = 3_000L
        /** v2k: warm turns' session/prompt ids start here (100 + the turns the process already ran). */
        private const val SDK_WARM_PROMPT_BASE_ID = 100
        /** v2k: this engine's id in the warm pool and its saved verdicts. */
        internal const val WARM_ENGINE = "dsh"

        /** v2k: a complete JSON-RPC answer (result or error) to request [id]: the warm liveness answer. */
        @JvmStatic
        internal fun isAnswerTo(line: String, id: Int): Boolean {
            val text = line.trim()
            if (!text.startsWith("{") || !text.endsWith("}")) return false
            return runCatching {
                val frame = JSONObject(text)
                frame.optInt("id", -1) == id && (frame.has("result") || frame.has("error"))
            }.getOrDefault(false)
        }
    }
}

/** [kept] (v2k): the turn completed and the process stays for the chat's next message, read from [offset]. */
private data class DshSdkRunResult(val completed: Boolean, val failure: String, val kept: Boolean = false, val offset: Long = 0L)

/**
 * dsh's `settings.yaml` under DSH_HOME (default model + the custom provider route; the key itself is never written:
 * only the NAME of the env variable that carries it). UXV1: shared by the SDK bridge and the web interface ([DshWebServer]).
 */
internal object DshSettingsFile {
    fun write(rootfs: File, route: DshRoute, provider: ProviderProfile) {
        val home = File(rootfs, DshRuntimeBridge.DSH_HOME_GUEST_PATH.removePrefix("/")).apply { mkdirs() }
        val body = buildString {
            appendLine("agent-default-model:")
            appendLine("  provider: ${route.name}")
            appendLine("  model: ${yamlQuote(provider.model.ifBlank { route.defaultModel })}")
            if (route.custom != null) {
                appendLine("llm-pi-ai:")
                appendLine("  providers:")
                appendLine("    ${route.name}:")
                appendLine("      apiKeyEnv: ${route.keyEnv}")
                appendLine("      api: ${route.custom.api}")
                appendLine("      baseURL: ${yamlQuote(route.custom.baseUrl)}")
                appendLine("      models:")
                appendLine("        - id: ${yamlQuote(provider.model.ifBlank { route.defaultModel })}")
            }
        }
        File(home, "settings.yaml").writeText(body)
    }

    private fun yamlQuote(value: String): String = "'${value.replace("'", "''")}'"
}

/** dsh provider route resolved from our saved provider profile. */
internal data class DshRoute(
    val name: String,
    val keyEnv: String,
    val defaultModel: String,
    val custom: DshCustomRoute? = null,
)

internal data class DshCustomRoute(val api: String, val baseUrl: String)

internal object DshRouteMapper {
    fun forProfile(profile: ProviderProfile): DshRoute {
        val model = profile.model.ifBlank { profile.kind.defaultModel }
        return when (profile.kind) {
            ProviderKind.DEEPSEEK -> DshRoute(
                name = "deepseek-official",
                keyEnv = "DEEPSEEK_API_KEY",
                defaultModel = model,
            )
            ProviderKind.ANTHROPIC -> DshRoute(
                name = "mh-anthropic",
                keyEnv = DshRuntimeBridge.FALLBACK_KEY_ENV,
                defaultModel = model,
                custom = DshCustomRoute("anthropic-messages", profile.resolvedBaseUrl),
            )
            ProviderKind.LLM_ROUTER -> DshRoute(
                name = "mh-openrouter",
                keyEnv = DshRuntimeBridge.FALLBACK_KEY_ENV,
                defaultModel = model,
                custom = DshCustomRoute("anthropic-messages", profile.resolvedBaseUrl),
            )
            ProviderKind.KIMI -> DshRoute(
                name = "mh-kimi",
                keyEnv = DshRuntimeBridge.FALLBACK_KEY_ENV,
                defaultModel = model,
                custom = DshCustomRoute(profile.dshApi.ifBlank { "anthropic-messages" }, profile.resolvedBaseUrl),
            )
            ProviderKind.OPENCODE_ZEN -> DshRoute(
                name = "opencode-zen",
                keyEnv = DshRuntimeBridge.FALLBACK_KEY_ENV,
                defaultModel = model,
                custom = DshCustomRoute("openai-responses", profile.resolvedBaseUrl),
            )
            ProviderKind.NVIDIA_NIM -> DshRoute(
                name = "nvidia-nim",
                keyEnv = DshRuntimeBridge.FALLBACK_KEY_ENV,
                defaultModel = model,
                custom = DshCustomRoute("openai-completions", profile.resolvedBaseUrl),
            )
            ProviderKind.CUSTOM -> DshRoute(
                name = "mh-custom",
                keyEnv = DshRuntimeBridge.FALLBACK_KEY_ENV,
                defaultModel = model,
                custom = DshCustomRoute(profile.dshApi.ifBlank { "anthropic-messages" }, profile.resolvedBaseUrl),
            )
            ProviderKind.CLAUDE -> throw IllegalArgumentException("Claude subscription login is not supported by DeepSeek Harness")
        }
    }
}

/** One classified line of merged headless output (stdout+stderr share a capture file). */
internal sealed interface DshLine {
    data object ReasoningHeading : DshLine
    data class Reasoning(val text: String) : DshLine
    data class Diagnostic(val text: String) : DshLine
    data class Answer(val text: String) : DshLine
}

internal object DshHeadlessParser {
    fun parseLine(rawLine: String): DshLine {
        val line = rawLine.trim()
        if (line.startsWith("dsh:")) {
            val body = line.removePrefix("dsh:").trim()
            if (body.startsWith("reasoning:")) {
                val rest = body.removePrefix("reasoning:").trim()
                return if (rest.isBlank()) DshLine.ReasoningHeading else DshLine.Reasoning(rest)
            }
            return DshLine.Diagnostic(body.ifBlank { line })
        }
        return DshLine.Answer(line)
    }
}

internal sealed interface DshSdkProtocolEvent {
    data object Initialized : DshSdkProtocolEvent
    data object PromptAccepted : DshSdkProtocolEvent
    data class Status(val running: Boolean) : DshSdkProtocolEvent
    data class Reasoning(
        val blockId: Long,
        val text: String,
        val startsNewBlock: Boolean,
        val isFinal: Boolean,
    ) : DshSdkProtocolEvent
    data class ToolStarted(val callId: String, val name: String, val detail: String) : DshSdkProtocolEvent

    /** CRITIC_F5 S3: a call on Outlaw's hard-deny list (every level, Libre included); the bridge stops dsh at once. */
    data class HardDenied(val name: String) : DshSdkProtocolEvent
    data class ToolCompleted(val callId: String, val name: String, val summary: String) : DshSdkProtocolEvent
    data class AssistantText(val text: String) : DshSdkProtocolEvent
    data class Failed(val message: String) : DshSdkProtocolEvent
    data object TurnCompleted : DshSdkProtocolEvent
    data object ShutdownAcknowledged : DshSdkProtocolEvent
    data object Ignored : DshSdkProtocolEvent
}

private fun String.isMeaningfulDshText(): Boolean =
    isNotBlank() && !trim().equals("null", ignoreCase = true)

/** Stateful parser for the pinned dsh SDK's newline-delimited JSON-RPC stream. */
/** [promptId] (v2k): the JSON-RPC id this turn's session/prompt went out with (2 for a fresh process). */
internal class DshSdkProtocolParser(private val expectedSessionId: String, private val promptId: Int = 2) {
    private val reasoningByBlock = mutableMapOf<Long, StringBuilder>()
    private val textByBlock = mutableMapOf<Long, StringBuilder>()
    private var streamedTextSinceMessage = false
    private val toolNames = mutableMapOf<String, String>()

    /** The SDK repeats the entire final assistant message after streaming its deltas.
     * Recognize that frame before JSONObject allocates another full object graph. */
    fun consumeDuplicateAssistantMessage(line: CharSequence): Boolean {
        if (!streamedTextSinceMessage) return false
        if (!line.contains("\"method\":\"session.event\"") ||
            !line.contains("\"type\":\"assistant/message\"")) return false
        streamedTextSinceMessage = false
        return true
    }

    fun parseLine(line: String): DshSdkProtocolEvent {
        val frame = runCatching { JSONObject(line) }.getOrNull()
            ?: return if (line.startsWith("dsh:", ignoreCase = true)) {
                DshSdkProtocolEvent.Failed(
                    line.removePrefix("dsh:").trim().meaningfulDshText(
                        DshFailure.UNSPECIFIED.message,
                    ),
                )
            } else {
                DshSdkProtocolEvent.Ignored
            }

        if (frame.has("id")) {
            val id = frame.optInt("id", -1)
            frame.optJSONObject("error")?.let { error ->
                return DshSdkProtocolEvent.Failed(
                    error.optString("message").meaningfulDshText("DeepSeek Harness SDK request $id failed"),
                )
            }
            return when (id) {
                1 -> DshSdkProtocolEvent.Initialized
                promptId -> DshSdkProtocolEvent.PromptAccepted
                3 -> DshSdkProtocolEvent.ShutdownAcknowledged
                else -> DshSdkProtocolEvent.Ignored
            }
        }

        val params = frame.optJSONObject("params") ?: return DshSdkProtocolEvent.Ignored
        return when (frame.optString("method")) {
            "session.status" -> {
                if (params.optString("sessionId") != expectedSessionId) DshSdkProtocolEvent.Ignored
                else DshSdkProtocolEvent.Status(params.optString("status") == "running")
            }
            "session.event" -> parseSessionEvent(params)
            else -> DshSdkProtocolEvent.Ignored
        }
    }

    private fun parseSessionEvent(params: JSONObject): DshSdkProtocolEvent {
        if (params.optString("sessionId") != expectedSessionId) return DshSdkProtocolEvent.Ignored
        val event = params.optJSONObject("event") ?: return DshSdkProtocolEvent.Ignored
        val data = event.optJSONObject("data") ?: return DshSdkProtocolEvent.Ignored
        return when (event.optString("type")) {
            "assistant/chunk" -> parseAssistantChunk(data)
            "assistant/message" -> {
                val content = data.optJSONObject("message")?.optJSONArray("content")
                val text = contentText(content)
                if (text.isBlank()) {
                    DshSdkProtocolEvent.Ignored
                } else if (streamedTextSinceMessage) {
                    // `assistant/message` repeats the completed content after the SDK has
                    // already delivered its text deltas. The UI has appended those deltas.
                    streamedTextSinceMessage = false
                    DshSdkProtocolEvent.Ignored
                } else {
                    DshSdkProtocolEvent.AssistantText(text)
                }
            }
            "tool/call" -> {
                val callId = data.optString("callId")
                val rawName = data.optString("name").ifBlank { "Tool" }
                val arguments = data.optString("arguments")
                val displayName = displayToolName(rawName, arguments)
                toolNames[callId] = displayName
                if (dshHardDenied(rawName, arguments)) DshSdkProtocolEvent.HardDenied(displayName)
                else DshSdkProtocolEvent.ToolStarted(callId, displayName, toolDetail(arguments))
            }
            "tool/result" -> {
                val message = data.optJSONObject("message")
                val resultBlock = message?.optJSONArray("content")?.optJSONObject(0)
                val callId = resultBlock?.optString("toolCallId").orEmpty()
                val name = toolNames.remove(callId) ?: "Tool"
                val error = data.optJSONObject("error")
                val text = contentText(resultBlock?.optJSONArray("content"))
                val summary = error?.optString("message").orEmpty()
                    .meaningfulDshText(text)
                    .let { compactDshText(it, MAX_DSH_TOOL_RAW_TEXT, 180) }
                    .ifBlank { "$name completed" }
                DshSdkProtocolEvent.ToolCompleted(callId, name, summary)
            }
            "turn/end" -> {
                val reason = data.optJSONObject("reason")
                when (reason?.optString("kind")) {
                    "error" -> DshSdkProtocolEvent.Failed(
                        reason.optJSONObject("error")?.optString("message").orEmpty()
                            .meaningfulDshText(DshFailure.TURN_FAILED.message),
                    )
                    "blocked" -> DshSdkProtocolEvent.Failed(DshFailure.BLOCKED.message)
                    else -> DshSdkProtocolEvent.TurnCompleted
                }
            }
            else -> DshSdkProtocolEvent.Ignored
        }
    }

    private fun String.meaningfulDshText(fallback: String): String =
        if (isMeaningfulDshText()) trim() else fallback

    private fun parseAssistantChunk(data: JSONObject): DshSdkProtocolEvent {
        val chunk = data.optJSONObject("chunk") ?: return DshSdkProtocolEvent.Ignored
        val index = chunk.optInt("index", 0)
        val blockId = data.optInt("turn", 0) * 1_000_000L + data.optInt("step", 0) * 1_000L + index
        return when (chunk.optString("type")) {
            "text-delta" -> {
                val delta = chunk.optString("text")
                if (delta.isEmpty()) return DshSdkProtocolEvent.Ignored
                textByBlock.getOrPut(blockId) { StringBuilder() }
                    .appendBounded(delta, MAX_DSH_TEXT_BLOCK_BUFFER)
                streamedTextSinceMessage = true
                DshSdkProtocolEvent.AssistantText(delta)
            }
            "reasoning-delta" -> {
                val buffer = reasoningByBlock.getOrPut(blockId) { StringBuilder() }
                val starts = buffer.isEmpty()
                buffer.appendBounded(chunk.optString("text"), MAX_DSH_REASONING_BUFFER)
                DshSdkProtocolEvent.Reasoning(blockId, buffer.toString(), starts, isFinal = false)
            }
            "block-end" -> {
                val block = chunk.optJSONObject("block")
                if (block?.optString("type") == "text") {
                    val streamed = textByBlock.remove(blockId)?.toString().orEmpty()
                    val complete = block.optString("text")
                    // Text deltas are already delivered directly. The completed block normally
                    // repeats them, so avoid retaining or comparing the full response.
                    val missingSuffix = if (streamed.isEmpty()) complete.takeLast(MAX_DSH_TEXT_BLOCK_BUFFER) else ""
                    if (missingSuffix.isBlank()) return DshSdkProtocolEvent.Ignored
                    streamedTextSinceMessage = true
                    return DshSdkProtocolEvent.AssistantText(missingSuffix)
                }
                if (block?.optString("type") != "reasoning") return DshSdkProtocolEvent.Ignored
                val text = block.optString("text")
                    .ifBlank { reasoningByBlock[blockId]?.toString().orEmpty() }
                    .takeLast(MAX_DSH_REASONING_BUFFER)
                val starts = blockId !in reasoningByBlock
                reasoningByBlock.remove(blockId)
                if (text.isBlank()) DshSdkProtocolEvent.Ignored
                else DshSdkProtocolEvent.Reasoning(blockId, text, starts, isFinal = true)
            }
            else -> DshSdkProtocolEvent.Ignored
        }
    }

    private fun displayToolName(rawName: String, arguments: String): String {
        val operation = runCatching { JSONObject(arguments).optString("command") }.getOrDefault("")
        return when (rawName.lowercase()) {
            "bash", "shell" -> "Bash"
            "read", "view" -> "Read"
            "glob" -> "Glob"
            "grep", "search" -> "Grep"
            "write", "create" -> "Write"
            "edit", "str_replace_editor" -> when (operation.lowercase()) {
                "view" -> "Read"
                "create" -> "Write"
                else -> "Edit"
            }
            else -> rawName.replaceFirstChar { it.uppercase() }
        }
    }

    private fun toolDetail(arguments: String): String {
        val parsed = runCatching { JSONObject(arguments) }.getOrNull()
        val detail = parsed?.let { json ->
            listOf("path", "file_path", "command", "pattern", "query")
                .firstNotNullOfOrNull { key -> json.optString(key).takeIf(String::isNotBlank) }
        }.orEmpty()
        return compactDshText(detail.ifBlank { arguments }, MAX_DSH_TOOL_RAW_TEXT, 240)
            .ifBlank { "Working in the project" }
    }

    private fun contentText(content: JSONArray?): String {
        if (content == null) return ""
        val result = StringBuilder()
        for (index in 0 until content.length()) {
            val block = content.optJSONObject(index) ?: continue
            val text = when (block.optString("type")) {
                "text" -> block.optString("text")
                "tool-result" -> contentText(block.optJSONArray("content"))
                else -> ""
            }
            if (text.isBlank()) continue
            if (result.isNotEmpty()) result.append('\n')
            result.appendBounded(text, MAX_DSH_CONTENT_TEXT)
        }
        return result.toString()
    }
}

private const val MAX_DSH_REASONING_BUFFER = 8_000
private const val MAX_DSH_REASONING_SUMMARY = 2_000
private const val MAX_DSH_TOOL_RAW_TEXT = 4_000
private const val MAX_DSH_TEXT_BLOCK_BUFFER = 8_000
private const val MAX_DSH_CONTENT_TEXT = 16_000
private const val MAX_DSH_PROTOCOL_LINE_CHARS = 256 * 1024

private fun StringBuilder.appendBounded(value: String, maxChars: Int) {
    if (value.length >= maxChars) {
        clear()
        append(value.takeLast(maxChars))
        return
    }
    append(value)
    val overflow = length - maxChars
    if (overflow > 0) delete(0, overflow)
}

/** Collapses whitespace while inspecting only a bounded tail of untrusted agent output. */
internal fun compactDshText(value: String, rawLimit: Int, outputLimit: Int): String {
    if (value.isEmpty() || rawLimit <= 0 || outputLimit <= 0) return ""
    val start = (value.length - rawLimit).coerceAtLeast(0)
    val result = StringBuilder(value.length - start)
    var pendingSpace = false
    for (index in start until value.length) {
        val char = value[index]
        if (char.isWhitespace()) {
            pendingSpace = result.isNotEmpty()
        } else {
            if (pendingSpace) result.append(' ')
            pendingSpace = false
            result.append(char)
        }
    }
    return result.toString().takeLast(outputLimit)
}

/**
 * CRITIC_F5 S3: true when [ApprovalPolicy] puts this dsh tool call on the hard-deny list ([PolicyVerdict.DENY] holds in
 * every level, Libre included). Unreadable arguments are not judged here (dsh then runs them as before).
 */
internal fun dshHardDenied(tool: String, arguments: String): Boolean {
    val args = runCatching { org.json.JSONObject(arguments) }.getOrNull() ?: return false
    val d = runCatching {
        com.jarves.mh.hooks.ApprovalPolicy.decide(com.jarves.mh.hooks.ApprovalLevel.LIBRE, tool, args, com.jarves.mh.hooks.ApprovalPolicy.Context(null))
    }.getOrNull() ?: return false
    // 0.2.1 gauntlet R1 M1: dsh has no approval channel, so a call the policy says must ASK even in Libre (a payment,
    // phone data) cannot be asked — it is refused like a hard deny, never run unasked.
    return d.verdict != com.jarves.mh.hooks.PolicyVerdict.ALLOW
}
