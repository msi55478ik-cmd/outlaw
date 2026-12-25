package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope

/** What one ACP turn shows in the chat (mapped to RuntimeEvent by the bridge). */
sealed interface AcpTurnEvent {
    data class Text(val delta: String) : AcpTurnEvent
    data class Thought(val delta: String) : AcpTurnEvent
    data class ToolStarted(val name: String, val detail: String) : AcpTurnEvent
    data class ToolFinished(val name: String, val summary: String, val failed: Boolean) : AcpTurnEvent
    data class Log(val title: String, val detail: String) : AcpTurnEvent
    data class Usage(val used: Long, val size: Long) : AcpTurnEvent
    /** B4.4 gap #5: the `session/prompt` answer, read by the bridge for the turn's tokens and cost (EngineUsage.acpPrompt). */
    data class TurnUsage(val answer: org.json.JSONObject) : AcpTurnEvent
}

/** How the turn ended. [failure] null = the agent answered the prompt (possibly with stopReason `cancelled`). */
data class AcpTurnResult(
    val stopReason: String?,
    val failure: String?,
    val cancelled: Boolean,
    val stoppedUnasked: String? = null,
    /** beta-4 F3: a provider refusal the bridge names in the person's language (a refused key, a spent quota). */
    val providerError: AcpProviderError? = null,
) {
    val completed: Boolean get() = failure == null && !cancelled && stoppedUnasked == null
}

/**
 * One prompt turn against an ACP agent: initialize → (authenticate) → session/new → (session/set_mode plan) →
 * session/prompt, streaming session/update into [emit]. Permissions go to [gate]; [AcpUnaskedToolGuard] stops a
 * turn whose agent runs a changing tool the gate did not let through. A crash (stream closed) ends the turn as a
 * failure with the agent's last log lines.
 */
class AcpTurnRunner(
    private val profile: AcpEngineProfile,
    private val transport: AcpTransport,
    private val gate: AcpPermissionGate,
    private val mode: () -> ProjectApprovalMode,
    private val emit: suspend (AcpTurnEvent) -> Unit,
    private val handshakeTimeoutMs: Long = AcpClient.HANDSHAKE_TIMEOUT_MS,
    /** The agent's stderr, kept apart from the JSON-RPC stdout (RV-ACP S4): its last lines explain a crash. */
    private val stderrTail: () -> String = { "" },
    /** Lane MX: the project's MCP servers for `session/new`; their tool calls come back as request_permission. */
    private val mcpServers: () -> org.json.JSONArray = { org.json.JSONArray() },
    /** v22-mcp: the app's bridge in its stdio relay form (always sent, it gates itself). */
    private val bridgeServers: () -> org.json.JSONArray = { org.json.JSONArray() },
    /** v2k: a completed turn keeps the agent and its ACP session for the chat's next message ([keptLink]). */
    private val keepAlive: Boolean = false,
) {
    /** v2k: after [run] / [runWarm], the agent connection to keep warm (a completed keep-alive turn), else null. */
    @Volatile var keptLink: AcpWarmLink? = null
        private set

    @Volatile private var client: AcpClient? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var cancelRequested = false
    @Volatile private var unasked: String? = null
    private val guard = AcpUnaskedToolGuard(gate, mode)
    private val tools = HashMap<String, String>()
    private val noise = ArrayDeque<String>()

    /** Stop button: `session/cancel` (the agent ends the turn, open permissions are refused). */
    fun cancel() {
        cancelRequested = true
        val c = client
        val s = sessionId
        if (c != null && s != null) c.cancel(s) else c?.close("Stopped by user")
    }

    suspend fun run(cwd: String, prompt: String): AcpTurnResult = coroutineScope {
        // v2k: a keep-alive agent's connection outlives this turn, so it runs in the link's own scope, not this one.
        val link = if (keepAlive) AcpWarmLink(transport) else null
        val updates: suspend (AcpUpdate) -> Unit = { update -> onUpdate(update) }
        val noiseSink: (String) -> Unit = { line -> keepNoise(line) }
        val c = if (link == null) {
            AcpClient(transport, this, gate, updates, noiseSink, handshakeTimeoutMs = handshakeTimeoutMs)
        } else {
            AcpClient(transport, link.scope, link.permissionRoute(), link.updateRoute(), link.noiseRoute(), handshakeTimeoutMs = handshakeTimeoutMs)
        }
        link?.attach(c, permissions = gate, updates = updates, noise = noiseSink)
        client = c
        c.start()
        var result: AcpTurnResult? = null
        try {
            val init = c.initialize()
            // RV-ACP S5: the client must not go on with a protocol version it does not speak (ACP initialize).
            if (init.protocolVersion != AcpClient.PROTOCOL_VERSION) {
                return@coroutineScope AcpTurnResult(
                    null,
                    "${profile.displayName} speaks ACP protocol version ${init.protocolVersion}; Outlaw supports version ${AcpClient.PROTOCOL_VERSION}.",
                    cancelled = cancelRequested,
                )
            }
            profile.authMethodId?.takeIf { it in init.authMethods }?.let { method ->
                // Pre-authenticated CLIs (login or token) accept this at once; a failure surfaces at session/new.
                runCatching { c.authenticate(method) }
            }
            val session = c.newSession(cwd, sessionMcpServers(profile, mode(), mcpServers, bridgeServers))
            sessionId = session.sessionId
            link?.sessionId = session.sessionId
            if (mode() == ProjectApprovalMode.PLAN) {
                profile.planModeId?.takeIf { it in session.modes }?.let { runCatching { c.setMode(session.sessionId, it) } }
            }
            promptOnce(c, session.sessionId, prompt).also { result = it }
        } catch (e: AcpClosedException) {
            failure(e)
        } catch (e: AcpRpcException) {
            failure(e)
        } catch (e: CancellationException) {
            throw e
        } finally {
            finishTurn(c, link, result)
        }
    }

    /**
     * v2k: the next message of the chat on a warm agent ([AcpWarmLink], from an earlier keep-alive turn): the same ACP
     * session, so only the new message is sent. This turn's gate, chat stream and guard take over the connection.
     */
    suspend fun runWarm(link: AcpWarmLink, prompt: String): AcpTurnResult {
        val c = link.client
        val id = link.sessionId
        link.attach(c, permissions = gate, updates = { update -> onUpdate(update) }, noise = { line -> keepNoise(line) })
        client = c
        sessionId = id
        var result: AcpTurnResult? = null
        try {
            return promptOnce(c, id, prompt).also { result = it }
        } finally {
            finishTurn(c, link, result)
        }
    }

    private suspend fun promptOnce(c: AcpClient, id: String, prompt: String): AcpTurnResult = try {
        if (cancelRequested) c.cancel(id)
        val answer = c.promptAnswer(id, planPrompt(profile, mode(), prompt))
        val stop = answer.optString("stopReason", "end_turn")
        // B4.4 gap #5: the answer's usage goes to the gauge (the bridge prices it with reportTurnCost); never fails the turn.
        if (answer.has("usage")) try { emit(AcpTurnEvent.TurnUsage(answer)) } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        AcpTurnResult(stop, null, cancelled = stop == "cancelled" || cancelRequested, stoppedUnasked = unasked)
    } catch (e: AcpClosedException) {
        failure(e)
    } catch (e: AcpRpcException) {
        failure(e)
    }

    /** A crash (stream closed) or an RPC error, as the turn's result (unchanged from before v2k). */
    private fun failure(e: Exception): AcpTurnResult = when (e) {
        is AcpClosedException -> {
            val why = if (unasked != null || cancelRequested) null else crashText(e.message)
            AcpTurnResult(null, why, cancelled = cancelRequested, stoppedUnasked = unasked)
        }
        // beta-4 F3: Google's JSON (passed through by Gemini CLI) becomes its sentence, and its kind is kept for the bridge.
        else -> AcpTurnResult(
            null,
            "${profile.displayName}: ${AcpProviderError.message(e.message) ?: e.message}",
            cancelled = cancelRequested,
            stoppedUnasked = unasked,
            providerError = AcpProviderError.classify(e.message, (e as? AcpRpcException)?.code),
        )
    }

    /** A completed keep-alive turn parks its connection ([keptLink]); anything else closes it, as before v2k. */
    private fun finishTurn(c: AcpClient, link: AcpWarmLink?, result: AcpTurnResult?) {
        if (link != null && result?.completed == true && !cancelRequested && c.closedReason == null) {
            link.detach()
            keptLink = link
        } else {
            c.close("Turn ended")
            link?.close("Turn ended")
        }
        client = null
        gate.dropLateReplies()
    }

    private fun keepNoise(line: String) {
        synchronized(noise) { noise.addLast(line.take(400)); while (noise.size > 8) noise.removeFirst() }
    }

    private fun crashText(reason: String?): String {
        val err = runCatching { stderrTail() }.getOrDefault("").lines().map { it.take(400) }.filter { it.isNotBlank() }.takeLast(8)
        val tail = (synchronized(noise) { noise.toList() } + err).joinToString("\n").trim()
        val base = "${profile.displayName} stopped unexpectedly" + (reason?.let { " ($it)" } ?: "")
        return if (tail.isEmpty()) base else "$base:\n$tail"
    }

    private suspend fun onUpdate(update: AcpUpdate) {
        when (update) {
            is AcpUpdate.MessageChunk -> if (update.text.isNotEmpty()) emit(AcpTurnEvent.Text(update.text))
            is AcpUpdate.ThoughtChunk -> if (update.text.isNotEmpty()) emit(AcpTurnEvent.Thought(update.text))
            is AcpUpdate.ToolCall -> {
                guard.violation(update)?.let { what ->
                    if (unasked == null) {
                        unasked = what
                        emit(AcpTurnEvent.Log(profile.displayName, "Stopped: the agent ran \"$what\" without asking."))
                        // Close at once: a cancel is a request the agent may ignore, the closed pipe is not.
                        client?.close("Stopped: tool ran without asking")
                    }
                    return
                }
                val name = update.title ?: tools[update.id] ?: update.kind ?: "tool"
                if (update.isNew || update.id !in tools) {
                    tools[update.id] = name
                    emit(AcpTurnEvent.ToolStarted(name, update.locations.firstOrNull() ?: update.text.orEmpty()))
                }
                when (update.status) {
                    "completed" -> emit(AcpTurnEvent.ToolFinished(name, update.text.orEmpty().take(400), failed = false))
                    "failed" -> emit(AcpTurnEvent.ToolFinished(name, update.text.orEmpty().take(400), failed = true))
                }
            }
            is AcpUpdate.Plan -> if (update.entries.isNotEmpty()) emit(AcpTurnEvent.Log("Plan", update.entries.joinToString("\n") { "• $it" }))
            is AcpUpdate.Usage -> emit(AcpTurnEvent.Usage(update.used, update.size))
            is AcpUpdate.Other -> Unit
        }
    }

    companion object {
        /**
         * B4.4 gap #6: a Plan turn on an engine with a [AcpEngineProfile.planTurnNote] (Gemini CLI) is sent with that
         * note first, so the plan comes back in the answer (« Exécuter ce plan » runs it); the chat shows only [prompt].
         */
        fun planPrompt(profile: AcpEngineProfile, mode: ProjectApprovalMode, prompt: String): String {
            val note = profile.planTurnNote?.takeIf { mode == ProjectApprovalMode.PLAN && it.isNotBlank() } ?: return prompt
            return note + "\n\n" + prompt
        }

        /**
         * PB2-1 (RV-S3 S2, safety): an ACP agent decides by itself whether an MCP tool call raises
         * session/request_permission. Until an engine is proven to ask for a write tool ([AcpEngineProfile.mcpWriteAsksVerified]),
         * a « Demander » or « Plan » session starts with NO MCP servers, so no MCP write can run unasked. « Auto » keeps them.
         */
        fun sessionMcpServers(
            profile: AcpEngineProfile,
            mode: ProjectApprovalMode,
            servers: () -> org.json.JSONArray,
            /**
             * v22-mcp: the app's bridge. Same rule as the other servers (critic 1-M1): in « Demander » / Plan an unproven
             * engine either asks once more on top of the bridge's own card or is stopped by [AcpUnaskedToolGuard] at its
             * first bridge call, so the bridge goes only where MCP already goes (Auto, or an engine proven to ask).
             */
            bridge: () -> org.json.JSONArray = { org.json.JSONArray() },
        ): org.json.JSONArray {
            if (mode != ProjectApprovalMode.AUTO && !profile.mcpWriteAsksVerified) return org.json.JSONArray()
            val out = org.json.JSONArray(runCatching { servers() }.getOrDefault(org.json.JSONArray()).toString())
            runCatching { bridge() }.getOrNull()?.let { b -> for (i in 0 until b.length()) out.put(b.get(i)) }
            return out
        }
    }
}
