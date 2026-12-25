package com.jarves.mh.outlaw.tool.mcp

import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * MCP « Streamable HTTP » (spec 2025-06-18): every client message is a POST to the one endpoint with
 * `Accept: application/json, text/event-stream`. The server answers 202 (notification accepted), a JSON body (one
 * message or a batch) or an SSE stream whose `data:` events are messages. The `Mcp-Session-Id` it returns on
 * initialize is sent on every later request; DELETE ends the session on close. Headers the person typed for this
 * server (an Authorization token) are sent only to it. NETWORK: every call through it asks in every mode.
 */
class HttpChannel(
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 120_000,
    private val protocolVersion: String = McpClient.PROTOCOL_VERSION,
    /** MCPX-A7: turns a `vault:` handle into its value right before setRequestProperty, never stored. */
    private val headerResolver: (String) -> String = { it },
    /** MCPX-A4-b: the destination checked and resolved once by [McpDestination.pin]; every request goes to that address. */
    private val pin: McpDestination.Pinned? = null,
    /** MCPX-A6-b: the server this channel talks to (scope + id), handed to [McpHttpAuth.onUnauthorized]. */
    private val owner: com.jarves.mh.tools.McpServer? = null,
) : McpChannel {
    private val inbox = Channel<JSONObject>(Channel.UNLIMITED)
    override val incoming: ReceiveChannel<JSONObject> get() = inbox
    @Volatile var sessionId: String? = null
        private set
    @Volatile private var initialized = false
    /** MCPX-B: headers that replace [headers]' after a 401 was answered by [McpHttpAuth] (a refreshed token). */
    @Volatile private var authOverride: Map<String, String> = emptyMap()

    /** Owns every POST exchange (RV-H3 MUST 6): a request's stream runs in its own job, never inside the caller. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val exchanges = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /**
     * A request (`id` + `method`) is POSTed in a job of this channel and returns at once: its answer reaches [incoming]
     * (or an error answer for its id), so McpClient's timeout and the run's Stop cover the whole exchange, SSE included.
     * Notifications and responses wait for their (short) exchange, cancellably. [abandon] / [close] cut the connection.
     */
    override suspend fun send(message: JSONObject) {
        val id = if (message.has("id") && message.has("method")) message.opt("id")?.toString() else null
        val job = scope.async { exchange(message) }
        if (id == null) {
            try {
                job.await()
            } catch (e: CancellationException) {
                job.cancel()
                throw e
            }
            return
        }
        exchanges[id] = job
        job.invokeOnCompletion { cause ->
            exchanges.remove(id, job)
            if (cause != null && cause !is CancellationException) {
                inbox.trySend(
                    JSONObject().put("jsonrpc", "2.0").put("id", message.opt("id"))
                        .put("error", JSONObject().put("code", -32000).put("message", McpErrors.detail(cause))),
                )
            }
        }
    }

    /** Stops the exchange of request [id] (its timeout passed, or the run was stopped) and drops its connection. */
    override fun abandon(id: Any) {
        exchanges.remove(id.toString())?.cancel()
    }

    private suspend fun exchange(message: JSONObject, retried: Boolean = false): Unit = coroutineScope {
        var unauthorized = false
        // MCPX-A5-a: mcpx's pinned destination (MCPX-A4-b) and mcpxb's one retry after a 401 (MCPX-B) both survive.
        val body = message.toString().toByteArray()
        val conn = ((pin?.let { McpDestination.open(url, it) } ?: URL(url).openConnection()) as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            // MCPFIX-a: a streamed (not buffered) body is never re-sent by the HTTP stack. Without it the JDK's
            // HttpURLConnection silently POSTs a second time when the connection drops before the status line
            // (sun.net.http.retryPost), and Android's OkHttp-based one can replay a buffered body on a connection
            // failure: a tools/call (one that deletes, pays, sends…) could run twice. At most once, one clear error.
            setFixedLengthStreamingMode(body.size)
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            if (initialized) setRequestProperty("MCP-Protocol-Version", protocolVersion)
            sessionId?.let { setRequestProperty("Mcp-Session-Id", it) }
            // A5 (2.1): a Coffre key or an OAuth token never goes out in clear text to a public address.
            if (authOverride.isNotEmpty() || McpDestination.carriesSecret(headers)) McpDestination.requireTlsForSecrets(this@HttpChannel.url, pin)
            (headers + authOverride).forEach { (k, v) -> setRequestProperty(k, headerResolver(v)) }
        }
        // A blocking socket read ignores coroutine cancellation: this sibling drops the connection the moment the
        // exchange is cancelled, which makes the read fail at once.
        val closer = launch { try { awaitCancellation() } finally { conn.disconnect() } }
        try {
            withContext(Dispatchers.IO) {
                conn.outputStream.use { it.write(body) }
                val code = conn.responseCode
                conn.getHeaderField("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sessionId = it }
                if (message.optString("method") == "notifications/initialized") initialized = true
                if (code == 202 || code == 204) return@withContext
                if (code == 404 && sessionId != null) throw McpException("the MCP session expired (HTTP 404)")
                // MCPX-B: one retry after a 401 when an OAuth connection can answer it ([McpHttpAuth]).
                if (code == 401 && !retried && McpHttpAuth.onUnauthorized != null) { unauthorized = true; return@withContext }
                if (code !in 200..299) {
                    val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
                    throw McpException("HTTP $code from the MCP server${if (err.isNotBlank()) ": " + err.take(200) else ""}")
                }
                val type = conn.contentType.orEmpty().lowercase()
                conn.inputStream.bufferedReader().use { reader ->
                    if (type.startsWith("text/event-stream")) readSse(reader) else deliver(reader.readText())
                }
            }
        } catch (e: IOException) {
            // Cancelled (timeout, Stop, close): the closer cut the socket, so this is the cancellation, not an error.
            ensureActive()
            // MCPFIX-b: one clear error, never the exception's own text (it can carry the URL); the call is not repeated.
            throw McpException(
                "the connection to the MCP server failed before its full answer (${e.javaClass.simpleName}); " +
                    "the request was sent at most once and was not repeated",
            )
        } finally {
            closer.cancel()
            conn.disconnect()
        }
        if (unauthorized) {
            val sent = (headers + authOverride).entries.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value
            val fresh = McpHttpAuth.onUnauthorized?.invoke(owner, url, sent) ?: throw McpException("HTTP 401 from the MCP server: reconnect it in Réglages › Connecteurs")
            authOverride = fresh
            exchange(message, retried = true)
        }
    }

    private fun deliver(body: String) {
        val t = body.trim()
        if (t.isEmpty()) return
        if (t.startsWith("[")) {
            val arr = JSONArray(t)
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { inbox.trySend(it) }
        } else {
            inbox.trySend(JSONObject(t))
        }
    }

    /** SSE: events separated by a blank line; `data:` lines of one event are joined with newlines. */
    private fun readSse(reader: BufferedReader) {
        val data = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: break
            when {
                line.isEmpty() -> { if (data.isNotEmpty()) runCatching { deliver(data.toString()) }; data.setLength(0) }
                line.startsWith("data:") -> { if (data.isNotEmpty()) data.append('\n'); data.append(line.removePrefix("data:").removePrefix(" ")) }
                else -> Unit // id:, event:, retry:, comments
            }
        }
        if (data.isNotEmpty()) runCatching { deliver(data.toString()) }
    }

    override fun close() {
        scope.cancel()
        val sid = sessionId ?: return run { inbox.close() }
        Thread {
            runCatching {
                val c = ((pin?.let { McpDestination.open(url, it) } ?: URL(url).openConnection()) as HttpURLConnection)
                c.requestMethod = "DELETE"
                c.connectTimeout = 5_000
                c.readTimeout = 5_000
                c.setRequestProperty("Mcp-Session-Id", sid)
                if (McpDestination.carriesSecret(headers)) McpDestination.requireTlsForSecrets(this@HttpChannel.url, pin)
                headers.forEach { (k, v) -> c.setRequestProperty(k, headerResolver(v)) }
                c.responseCode
                c.disconnect()
            }
        }.apply { isDaemon = true; start() }
        inbox.close()
    }
}

/**
 * MCPX-B: the transport's one chance after a 401. Given the server URL and the Authorization value just sent, the
 * OAuth layer returns the headers to retry with (a newer or refreshed token, resolved here at the transport edge) or
 * null (the person reconnects). Installed once by the app; null in tests unless a test sets it.
 */
object McpHttpAuth {
    @Volatile var onUnauthorized: (suspend (owner: com.jarves.mh.tools.McpServer?, url: String, sentAuthorization: String?) -> Map<String, String>?)? = null
}
