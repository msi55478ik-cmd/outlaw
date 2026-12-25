package com.jarves.mh.outlaw.tool.mcp

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

open class McpException(message: String, val code: Int? = null) : Exception(message)

/**
 * A Model Context Protocol client (spec 2025-06-18) over any [McpChannel]: `initialize` → `notifications/initialized`
 * → `tools/list` (paginated with nextCursor) → `tools/call`. It answers the server's own requests (`ping`; anything else
 * is "method not found": no sampling, no roots — the server gets nothing it was not given), tracks
 * `notifications/tools/list_changed` (the next [tools] call re-lists), and on a call timeout or cancel sends
 * `notifications/cancelled` so the server stops working. Shapes follow the MCP Kotlin SDK's client
 * (modelcontextprotocol/kotlin-sdk, Apache-2.0), written here on org.json to stay dependency-free.
 */
class McpClient(
    val serverName: String,
    private val channel: McpChannel,
    private val requestTimeoutMs: Long = 60_000,
    private val clientVersion: String = "1.0.0",
) {
    data class ToolInfo(val name: String, val description: String, val inputSchema: String, val readOnlyHint: Boolean, val destructiveHint: Boolean)

    /** A tools/call result: text parts joined, image parts as base64 (mime, data), [isError] as the server set it. */
    data class CallResult(val text: String, val images: List<Pair<String, String>>, val isError: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JSONObject>>()
    private val ids = AtomicLong(1)
    @Volatile private var cachedTools: List<ToolInfo>? = null
    @Volatile var listChanged = false
        private set
    @Volatile var serverInfo: JSONObject? = null
        private set
    @Volatile var closed = false
        private set
    private var pump: Job? = null

    /** Progress notifications (`notifications/progress`): progressToken, progress, total, message. */
    var onProgress: ((JSONObject) -> Unit)? = null

    suspend fun connect(timeoutMs: Long = requestTimeoutMs): JSONObject {
        pump = scope.launch {
            for (msg in channel.incoming) handle(msg)
            closed = true
            pending.values.forEach { it.completeExceptionally(McpException("the MCP server $serverName closed the connection")) }
            pending.clear()
        }
        val params = JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION)
            .put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "outlaw").put("version", clientVersion))
        val result = request("initialize", params, timeoutMs)
        serverInfo = result
        notify("notifications/initialized", null)
        return result
    }

    private suspend fun handle(msg: JSONObject) {
        when {
            msg.has("id") && (msg.has("result") || msg.has("error")) -> {
                val id = msg.optLong("id", -1)
                pending.remove(id)?.complete(msg)
            }
            msg.has("method") && msg.has("id") -> {
                // A request from the server.
                val reply = JSONObject().put("jsonrpc", "2.0").put("id", msg.get("id"))
                if (msg.optString("method") == "ping") reply.put("result", JSONObject())
                else reply.put("error", JSONObject().put("code", -32601).put("message", "Method not found"))
                runCatching { channel.send(reply) }
            }
            msg.has("method") -> when (msg.optString("method")) {
                "notifications/tools/list_changed" -> { listChanged = true; cachedTools = null }
                "notifications/progress" -> msg.optJSONObject("params")?.let { p -> onProgress?.invoke(p) }
                else -> Unit
            }
        }
    }

    /** Sends a request and waits for its response; a JSON-RPC error becomes [McpException]; timeout/cancel notifies the server. */
    suspend fun request(method: String, params: JSONObject?, timeoutMs: Long = requestTimeoutMs): JSONObject {
        if (closed) throw McpException("the MCP server $serverName is not running")
        val id = ids.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred
        val msg = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method)
        if (params != null) msg.put("params", params)
        var done = false
        try {
            channel.send(msg)
            val response = withTimeoutOrNull(timeoutMs) { deferred.await() }
                ?: throw McpException("$serverName did not answer $method within ${timeoutMs / 1000}s")
            done = true
            response.optJSONObject("error")?.let { e -> throw McpException(e.optString("message", "error"), e.optInt("code")) }
            return response.optJSONObject("result") ?: JSONObject()
        } finally {
            pending.remove(id)
            channel.abandon(id) // RV-H3 MUST 6: a timed-out/stopped HTTP exchange is cut, never left reading
            if (!done && method != "initialize" && !closed) {
                val cancel = JSONObject().put("requestId", id).put("reason", "cancelled by Outlaw")
                scope.launch { runCatching { notify("notifications/cancelled", cancel) } }
            }
        }
    }

    suspend fun notify(method: String, params: JSONObject?) {
        val msg = JSONObject().put("jsonrpc", "2.0").put("method", method)
        if (params != null) msg.put("params", params)
        channel.send(msg)
    }

    /** The server's tools, all pages; cached until the server says list_changed. */
    suspend fun tools(): List<ToolInfo> {
        cachedTools?.let { return it }
        val out = ArrayList<ToolInfo>()
        var cursor: String? = null
        var pages = 0
        do {
            val params = JSONObject()
            cursor?.let { params.put("cursor", it) }
            val result = request("tools/list", params)
            val arr = result.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val name = t.optString("name").takeIf { it.isNotBlank() } ?: continue
                val ann = t.optJSONObject("annotations")
                out += ToolInfo(
                    name = name,
                    description = t.optString("description", "").ifBlank { t.optString("title", "") },
                    inputSchema = (t.optJSONObject("inputSchema") ?: JSONObject().put("type", "object")).toString(),
                    readOnlyHint = ann?.optBoolean("readOnlyHint", false) == true,
                    // SHOULD 5: per the MCP spec destructiveHint defaults to TRUE when absent (no « Toujours » then).
                    destructiveHint = ann?.optBoolean("destructiveHint", true) ?: true,
                )
            }
            cursor = result.optString("nextCursor", "").takeIf { it.isNotBlank() }
            pages++
        } while (cursor != null && pages < MAX_PAGES)
        listChanged = false
        cachedTools = out
        return out
    }

    suspend fun callTool(name: String, arguments: JSONObject, timeoutMs: Long = requestTimeoutMs): CallResult {
        val result = request("tools/call", JSONObject().put("name", name).put("arguments", arguments), timeoutMs)
        val content = result.optJSONArray("content") ?: JSONArray()
        val text = StringBuilder()
        val images = ArrayList<Pair<String, String>>()
        for (i in 0 until content.length()) {
            val part = content.optJSONObject(i) ?: continue
            when (part.optString("type")) {
                "text" -> text.append(part.optString("text")).append('\n')
                "image" -> images += part.optString("mimeType", "image/png") to part.optString("data")
                "resource" -> part.optJSONObject("resource")?.let { r -> text.append(r.optString("text", r.optString("uri"))).append('\n') }
                "resource_link" -> text.append("[resource] ").append(part.optString("uri")).append('\n')
                else -> text.append(part.toString()).append('\n')
            }
        }
        result.optJSONObject("structuredContent")?.let { if (text.isEmpty()) text.append(it.toString()) }
        return CallResult(text.toString().trimEnd(), images, result.optBoolean("isError", false))
    }

    fun close() {
        closed = true
        pending.values.forEach { it.completeExceptionally(McpException("closed")) }
        pending.clear()
        channel.close()
        scope.cancel()
    }

    companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        const val MAX_PAGES = 50
    }
}
