package com.jarves.mh.runtime.acp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import org.json.JSONArray
import org.json.JSONObject

/** One option of a `session/request_permission` (ACP PermissionOption). [kind] is the raw ACP kind string. */
data class AcpPermissionOption(val id: String, val name: String, val kind: String)

/** A `session/request_permission` from the agent, flattened. [content] keeps diffs for the approval card. */
data class AcpPermissionRequest(
    val sessionId: String,
    val toolCallId: String,
    val title: String,
    val kind: String?,
    val rawInput: JSONObject?,
    val locations: List<String>,
    val diffs: List<AcpDiff>,
    val options: List<AcpPermissionOption>,
) {
    /** Refusal: the agent's reject-once option, else its reject-always option, else the « cancelled » outcome. */
    fun refusal(): AcpPermissionOutcome =
        (options.firstOrNull { it.kind == AcpOptionKinds.REJECT_ONCE } ?: options.firstOrNull { it.kind == AcpOptionKinds.REJECT_ALWAYS })
            ?.let { AcpPermissionOutcome.Selected(it.id) }
            ?: AcpPermissionOutcome.Cancelled
}

data class AcpDiff(val path: String, val oldText: String?, val newText: String)

sealed interface AcpPermissionOutcome {
    data class Selected(val optionId: String) : AcpPermissionOutcome
    data object Cancelled : AcpPermissionOutcome
}

/** Decides a permission request. Only [AcpPermissionGate] implements it in the app. */
fun interface AcpPermissionHandler {
    suspend fun decide(request: AcpPermissionRequest): AcpPermissionOutcome
}

/** The non-allow option kinds (the allow kinds are named only by [AcpPermissionGate]). */
object AcpOptionKinds {
    const val REJECT_ONCE = "reject_once"
    const val REJECT_ALWAYS = "reject_always"
}

/** A streamed `session/update`, reduced to what the chat shows. */
sealed interface AcpUpdate {
    data class MessageChunk(val text: String) : AcpUpdate
    data class ThoughtChunk(val text: String) : AcpUpdate
    data class ToolCall(
        val id: String,
        val title: String?,
        val kind: String?,
        val status: String?,
        val text: String?,
        val locations: List<String>,
        /** true for `tool_call` (first report), false for `tool_call_update`. */
        val isNew: Boolean,
    ) : AcpUpdate
    data class Plan(val entries: List<String>) : AcpUpdate
    /**
     * v22-gem: `usage_update` (Gemini CLI 0.65.0): [used] = the tokens of the agent's last model call (prompt + answer),
     * [size] = the model's context window, both as the CLI reports them — the pill's only source for this engine.
     */
    data class Usage(val used: Long, val size: Long) : AcpUpdate
    data class Other(val type: String) : AcpUpdate
}

data class AcpInitResult(val protocolVersion: Int, val authMethods: List<String>, val loadSession: Boolean)

data class AcpSessionInfo(val sessionId: String, val modes: List<String>, val currentMode: String?)

/**
 * Generic ACP client (agentclientprotocol.com): `initialize`, `authenticate`, `session/new`, `session/set_mode`,
 * `session/prompt` with streamed `session/update`, `session/cancel`, and the agent's `session/request_permission`
 * routed to [permissions]. Any failure of the handler (error, crash, malformed answer) answers the agent with a
 * refusal; an option id the agent did not offer is never sent.
 *
 * We advertise no client file system and no terminal: the agent uses its own tools, which it must ask for.
 */
class AcpClient(
    transport: AcpTransport,
    scope: CoroutineScope,
    private val permissions: AcpPermissionHandler,
    private val onUpdate: suspend (AcpUpdate) -> Unit,
    onNoise: (String) -> Unit = {},
    onClosed: (String) -> Unit = {},
    private val clientVersion: String = "0.6",
    /** Bound on each start-up call (initialize, authenticate, session/new, session/set_mode); 0 = unbounded. */
    private val handshakeTimeoutMs: Long = HANDSHAKE_TIMEOUT_MS,
) {
    private val connection = AcpConnection(
        transport = transport,
        scope = scope,
        onNotification = { method, params -> notification(method, params) },
        onRequest = { method, params -> request(method, params) },
        onNoise = onNoise,
        onClosed = onClosed,
        cancelledAnswer = { method ->
            if (method == "session/request_permission") JSONObject().put("outcome", JSONObject().put("outcome", "cancelled")) else null
        },
    )

    val closedReason: String? get() = connection.closedReason

    fun start() = connection.start()

    suspend fun initialize(): AcpInitResult {
        val result = connection.request(
            "initialize",
            JSONObject()
                .put("protocolVersion", PROTOCOL_VERSION)
                .put(
                    "clientCapabilities",
                    JSONObject()
                        .put("fs", JSONObject().put("readTextFile", false).put("writeTextFile", false))
                        .put("terminal", false),
                )
                .put("clientInfo", JSONObject().put("name", "outlaw").put("version", clientVersion)),
            handshakeTimeoutMs,
        )
        val methods = result.optJSONArray("authMethods").objects().map { it.optString("id") }.filter { it.isNotBlank() }
        return AcpInitResult(
            protocolVersion = result.optInt("protocolVersion", 0),
            authMethods = methods,
            loadSession = result.optJSONObject("agentCapabilities")?.optBoolean("loadSession", false) == true,
        )
    }

    suspend fun authenticate(methodId: String) {
        connection.request("authenticate", JSONObject().put("methodId", methodId), handshakeTimeoutMs)
    }

    /** [mcpServers]: ACP McpServer objects (lane MX: the project's MCP servers, McpEngineServers.acpServers). */
    suspend fun newSession(cwd: String, mcpServers: JSONArray = JSONArray()): AcpSessionInfo {
        val result = connection.request("session/new", JSONObject().put("cwd", cwd).put("mcpServers", mcpServers), handshakeTimeoutMs)
        val id = result.optString("sessionId").ifBlank { throw AcpRpcException(AcpConnection.INTERNAL_ERROR, "session/new returned no sessionId") }
        val modes = result.optJSONObject("modes")
        return AcpSessionInfo(
            sessionId = id,
            modes = modes?.optJSONArray("availableModes").objects().map { it.optString("id") }.filter { it.isNotBlank() },
            currentMode = modes?.optString("currentModeId")?.takeIf { it.isNotBlank() },
        )
    }

    suspend fun setMode(sessionId: String, modeId: String) {
        connection.request("session/set_mode", JSONObject().put("sessionId", sessionId).put("modeId", modeId), handshakeTimeoutMs)
    }

    /** Sends one prompt and suspends until the turn ends; returns the agent's stopReason. */
    suspend fun prompt(sessionId: String, text: String): String = promptAnswer(sessionId, text).optString("stopReason", "end_turn")

    /** B4.4 gap #5: the whole `session/prompt` answer (its stopReason, and the turn's `usage` where the agent sends it). */
    suspend fun promptAnswer(sessionId: String, text: String): JSONObject {
        return connection.request(
            "session/prompt",
            JSONObject()
                .put("sessionId", sessionId)
                .put("prompt", JSONArray().put(JSONObject().put("type", "text").put("text", text))),
        )
    }

    /**
     * v2k: whether the agent still reads and answers: a request no agent implements (an ACP extension name) gets a
     * JSON-RPC answer, normally « method not found », within [timeoutMs]. False on no answer in time or a closed stream.
     */
    suspend fun ping(timeoutMs: Long): Boolean = try {
        connection.request(PING_METHOD, JSONObject(), timeoutMs)
        true
    } catch (e: AcpRpcException) {
        e.code != AcpConnection.REQUEST_TIMEOUT
    } catch (_: AcpClosedException) {
        false
    }

    @Volatile private var cancelled = false

    /**
     * `session/cancel`: the agent ends the turn with stopReason `cancelled`. Every open permission is answered
     * « cancelled » (ACP requires it) and any permission asked after this point is answered « cancelled » too.
     */
    fun cancel(sessionId: String) {
        cancelled = true
        connection.notify("session/cancel", JSONObject().put("sessionId", sessionId))
        connection.cancelIncoming()
    }

    fun close(reason: String) = connection.close(reason)

    private suspend fun notification(method: String, params: JSONObject) {
        if (method != "session/update") return
        val update = params.optJSONObject("update") ?: return
        onUpdate(parseUpdate(update))
    }

    private suspend fun request(method: String, params: JSONObject): JSONObject = when (method) {
        "session/request_permission" -> JSONObject().put("outcome", permissionAnswer(params))
        // Cursor's blocking extensions: we never accept a plan or answer a question on the person's behalf.
        "cursor/ask_question" -> JSONObject().put(
            "outcome",
            JSONObject().put("outcome", "skipped").put("reason", "Outlaw does not answer questions for the user; ask in the chat."),
        )
        "cursor/create_plan" -> JSONObject().put(
            "outcome",
            JSONObject().put("outcome", "rejected").put("reason", "Outlaw shows plans in the chat; the user runs them from there."),
        )
        else -> throw AcpRpcException(AcpConnection.METHOD_NOT_FOUND, "Method not supported by this client: $method")
    }

    private suspend fun permissionAnswer(params: JSONObject): JSONObject {
        val request = parsePermission(params)
        if (cancelled) return JSONObject().put("outcome", "cancelled")
        val outcome = try {
            permissions.decide(request)
        } catch (_: CancellationException) {
            // The turn was cancelled (or the stream closed): ACP requires the « cancelled » outcome.
            AcpPermissionOutcome.Cancelled
        } catch (_: Throwable) {
            request.refusal()
        }
        val safe = when (outcome) {
            is AcpPermissionOutcome.Selected -> if (request.options.any { it.id == outcome.optionId }) outcome else request.refusal()
            AcpPermissionOutcome.Cancelled -> outcome
        }
        return when (safe) {
            is AcpPermissionOutcome.Selected -> JSONObject().put("outcome", "selected").put("optionId", safe.optionId)
            AcpPermissionOutcome.Cancelled -> JSONObject().put("outcome", "cancelled")
        }
    }

    companion object {
        const val PROTOCOL_VERSION = 1
        /** v2k: [ping]'s method, in ACP's extension namespace (a leading underscore): no agent implements it. */
        const val PING_METHOD = "_outlaw/ping"
        /** A first start inside the phone's Linux guest (PRoot, cold caches) is slow; two minutes per call. */
        const val HANDSHAKE_TIMEOUT_MS = 120_000L

        fun parsePermission(params: JSONObject): AcpPermissionRequest {
            val call = params.optJSONObject("toolCall") ?: JSONObject()
            val content = call.optJSONArray("content").objects()
            return AcpPermissionRequest(
                sessionId = params.optString("sessionId"),
                toolCallId = call.optString("toolCallId"),
                title = call.optString("title").ifBlank { call.optString("toolCallId") },
                kind = call.optString("kind").takeIf { it.isNotBlank() },
                rawInput = call.optJSONObject("rawInput"),
                locations = call.optJSONArray("locations").objects().map { it.optString("path") }.filter { it.isNotBlank() },
                diffs = content.filter { it.optString("type") == "diff" }.map {
                    AcpDiff(it.optString("path"), if (it.isNull("oldText")) null else it.optString("oldText"), it.optString("newText"))
                },
                options = params.optJSONArray("options").objects().map {
                    AcpPermissionOption(it.optString("optionId"), it.optString("name"), it.optString("kind"))
                }.filter { it.id.isNotBlank() },
            )
        }

        fun parseUpdate(update: JSONObject): AcpUpdate = when (val type = update.optString("sessionUpdate")) {
            "agent_message_chunk" -> AcpUpdate.MessageChunk(update.optJSONObject("content")?.textOf().orEmpty())
            "agent_thought_chunk" -> AcpUpdate.ThoughtChunk(update.optJSONObject("content")?.textOf().orEmpty())
            "tool_call", "tool_call_update" -> AcpUpdate.ToolCall(
                id = update.optString("toolCallId"),
                title = update.optString("title").takeIf { it.isNotBlank() },
                kind = update.optString("kind").takeIf { it.isNotBlank() },
                status = update.optString("status").takeIf { it.isNotBlank() },
                text = update.optJSONArray("content").objects()
                    .mapNotNull { block -> block.optJSONObject("content")?.textOf()?.takeIf { it.isNotBlank() } }
                    .joinToString("\n").takeIf { it.isNotBlank() },
                locations = update.optJSONArray("locations").objects().map { it.optString("path") }.filter { it.isNotBlank() },
                isNew = type == "tool_call",
            )
            "plan" -> AcpUpdate.Plan(update.optJSONArray("entries").objects().map { it.optString("content") }.filter { it.isNotBlank() })
            "usage_update" -> {
                val used = update.optLong("used", -1L)
                val size = update.optLong("size", -1L)
                // Only a coherent report counts; anything else is ignored (the pill then stays hidden).
                if (used >= 0L && size > 0L && used <= size) AcpUpdate.Usage(used, size) else AcpUpdate.Other(type)
            }
            else -> AcpUpdate.Other(type)
        }

        private fun JSONObject.textOf(): String? = if (optString("type") == "text") optString("text") else null

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    }
}
