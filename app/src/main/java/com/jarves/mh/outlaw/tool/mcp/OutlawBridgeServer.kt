package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.mcp.AgentToolSet
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.vault.VaultMask
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * v22-mcp: one project's view of the bridge. [tools] is read on every tools/list and tools/call, so a connector connected
 * mid-session is there at the next list; [gate] + [mode] are the native engine's own approval rule (ToolPolicy): READ runs,
 * NETWORK always asks, WRITE/EXEC ask in « Demander » and are refused in Plan. Nothing here allows on its own.
 */
class BridgeSession(
    val context: ToolContext,
    val mode: () -> ProjectApprovalMode,
    val gate: ToolGate,
    val tools: suspend () -> List<Tool>,
)

/**
 * v22-mcp: Outlaw's own MCP server for the CLI engines (Claude Code, agy, the ACP engines): MCP « Streamable HTTP »
 * (JSON answers, no SSE) on 127.0.0.1 only, a fresh port per app process. Every request must carry the project's bearer
 * token ([sessions] maps a token to its project; unknown or missing = 401, compared in constant time), so another app on
 * the phone that finds the port reaches nothing. The tools are the app's own (connectors, « Intégrés », bridged servers);
 * their secrets stay in the app: a token never crosses this socket, a result is scrubbed ([VaultMask]) before it leaves.
 */
class OutlawBridgeServer(
    private val sessions: (String) -> BridgeSession?,
    private val version: String = "1.0.0",
    private val maxBodyBytes: Int = 1 shl 20,
) : Closeable {
    private val socket = ServerSocket(0, 32, InetAddress.getLoopbackAddress())
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "outlaw-bridge").apply { isDaemon = true } }
    private val ids = AtomicLong()
    @Volatile private var closed = false

    val port: Int get() = socket.localPort
    val url: String get() = "http://127.0.0.1:$port/mcp"

    init {
        Thread({ acceptLoop() }, "outlaw-bridge-accept").apply { isDaemon = true }.start()
    }

    private fun acceptLoop() {
        while (!closed) {
            val s = try { socket.accept() } catch (e: Exception) { if (closed) return else continue }
            pool.execute { runCatching { s.use(::serve) } }
        }
    }

    override fun close() {
        closed = true
        runCatching { socket.close() }
        pool.shutdownNow()
    }

    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    private fun serve(s: Socket) {
        s.soTimeout = 30_000
        val input = BufferedInputStream(s.getInputStream())
        val req = readRequest(input) ?: return respond(s, 400, null)
        if (req.path.substringBefore('?') != "/mcp") return respond(s, 404, null)
        val session = bearer(req.headers["authorization"])?.let(sessions)
        if (session == null) return respond(s, 401, null)
        if (req.method == "DELETE") return respond(s, 200, null)
        if (req.method != "POST") return respond(s, 405, null)
        s.soTimeout = 0 // a tools/call may wait for the person's answer (the gate's own timeout bounds it)
        val msg = runCatching { JSONObject(String(req.body, Charsets.UTF_8)) }.getOrNull()
            ?: return respond(s, 400, error(null, -32700, "parse error").toString())
        val answer = runBlocking { handle(session, msg) }
        if (answer == null) respond(s, 202, null) else respond(s, 200, answer.toString())
    }

    /** One JSON-RPC message → its answer (null for a notification). Public for tests. */
    suspend fun handle(session: BridgeSession, msg: JSONObject): JSONObject? {
        val id = msg.opt("id")
        val method = msg.optString("method")
        if (id == null || id == JSONObject.NULL) return null
        val p = msg.optJSONObject("params") ?: JSONObject()
        return try {
            when (method) {
                "initialize" -> ok(id, JSONObject()
                    .put("protocolVersion", p.optString("protocolVersion").ifBlank { McpClient.PROTOCOL_VERSION })
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", AgentToolSet.BRIDGE).put("version", version)))
                "ping" -> ok(id, JSONObject())
                "tools/list" -> ok(id, JSONObject().put("tools", JSONArray().also { a ->
                    named(session).forEach { (name, t) ->
                        a.put(JSONObject().put("name", name).put("description", t.spec.description)
                            .put("inputSchema", runCatching { JSONObject(t.spec.parametersSchema) }.getOrDefault(JSONObject().put("type", "object")))
                            .put("annotations", JSONObject().put("readOnlyHint", t.spec.access == ToolAccess.READ)))
                    }
                }))
                "tools/call" -> ok(id, call(session, p.optString("name"), p.optJSONObject("arguments") ?: JSONObject()))
                else -> error(id, -32601, "Method not found")
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error(id, -32603, safe(McpErrors.detail(e)).take(300))
        }
    }

    private suspend fun named(session: BridgeSession): List<Pair<String, Tool>> =
        session.tools().map { AgentToolSet.bridgeName(it.spec.name) to it }.distinctBy { it.first }

    private suspend fun call(session: BridgeSession, name: String, args: JSONObject): JSONObject {
        val tool = named(session).firstOrNull { it.first == name }?.second
            ?: return text("unknown tool: $name", true)
        val call = ToolCall("bridge-${ids.incrementAndGet()}", tool.spec.name, args.toString())
        val ctx = session.context
        return when (val g = session.gate.clearCall(session.mode(), tool, call, { ApprovalAsk(ctx.runId, ctx.projectSlug, call, tool.preview(call, ctx)) })) {
            is GateResult.Blocked -> text("refused (${g.reason.name.lowercase()}): the person did not allow this call; it was not run", true)
            is GateResult.Cleared -> {
                val out = try { tool.run(call, ctx) } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    return text("error: " + safe(McpErrors.detail(e)).take(300), true)
                }
                text(safe(out.content), out.isError)
            }
        }
    }

    private fun text(t: String, isError: Boolean) =
        JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", t))).put("isError", isError)

    private fun ok(id: Any, result: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)
    private fun error(id: Any?, code: Int, message: String) = JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", message))

    private fun bearer(h: String?): String? = h?.trim()?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)?.trim()?.takeIf { it.isNotEmpty() }

    private fun readRequest(input: InputStream): Request? {
        fun line(): String? {
            val b = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (b.isEmpty()) null else b.toString()
                if (c == '\n'.code) return b.toString().trimEnd('\r')
                if (b.length > 8192) return null
                b.append(c.toChar())
            }
        }
        val start = line()?.split(' ') ?: return null
        if (start.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val l = line() ?: return null
            if (l.isEmpty()) break
            val i = l.indexOf(':')
            if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
            if (headers.size > 64) return null
        }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len < 0 || len > maxBodyBytes) return null
        val body = ByteArray(len)
        var read = 0
        while (read < len) { val n = input.read(body, read, len - read); if (n < 0) return null; read += n }
        return Request(start[0].uppercase(), start[1], headers, body)
    }

    private fun respond(s: Socket, code: Int, body: String?) {
        val reason = when (code) { 200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"; else -> "Method Not Allowed" }
        val bytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            if (body != null) append("Content-Type: application/json\r\n")
            append("Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
        }
        val out = s.getOutputStream()
        out.write(head.toByteArray(Charsets.US_ASCII)); out.write(bytes); out.flush()
    }

    companion object {
        /** A constant-time token check for [sessions] implementations. */
        fun sameToken(a: String, b: String): Boolean = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}

/** A result or error leaving the bridge: known Coffre values masked, and no `vault:` handle either (the engine needs neither). */
private val VAULT_HANDLE = Regex("vault:[A-Za-z0-9._~/-]+")
private fun safe(s: String): String = VaultMask.scrub(s).replace(VAULT_HANDLE, VaultMask.MASK)
