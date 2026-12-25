package com.jarves.mh.mcp

import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import org.json.JSONObject

/**
 * "Tester" for an MCP server: the real handshake (initialize, notifications/initialized, tools/list).
 * stdio servers run inside Linux through [STDIO_SCRIPT] (a FIFO keeps stdin open while waiting, so
 * a slow first `npx` download still gets its answer); HTTP servers are called from the app.
 */
object McpProbe {
    const val INIT = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"outlaw","version":"0.4"}}}"""
    const val INITIALIZED = """{"jsonrpc":"2.0","method":"notifications/initialized"}"""
    const val LIST = """{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}"""

    /** env for [STDIO_SCRIPT]; MCP_START_WAIT is in half-seconds (90 s: a first npx install on 4G). */
    fun stdioEnv(startWaitHalfSeconds: Int = 180): Map<String, String> =
        mapOf("MCP_INIT" to INIT, "MCP_INITED" to INITIALIZED, "MCP_LIST" to LIST, "MCP_START_WAIT" to startWaitHalfSeconds.toString())

    /** Reads [STDIO_SCRIPT]'s output: stdout, then RS "OUTLAW-STDERR" RS stderr, then RS "EXIT n". */
    fun parseStdio(output: String, millis: Long): McpTestResult {
        val errAt = output.indexOf("\u001eOUTLAW-STDERR\u001e")
        val stdout = if (errAt >= 0) output.substring(0, errAt) else output
        val rest = if (errAt >= 0) output.substring(errAt + 15) else ""
        val exitAt = rest.lastIndexOf("\u001eEXIT ")
        val stderr = (if (exitAt >= 0) rest.substring(0, exitAt) else rest).trim()
        val exit = if (exitAt >= 0) rest.substring(exitAt + 6).trim().toIntOrNull() else null
        val messages = stdout.lineSequence().mapNotNull { l -> l.trim().takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() } }.toList()
        val init = messages.firstOrNull { it.optInt("id", -1) == 1 }
        val list = messages.firstOrNull { it.optInt("id", -1) == 2 }
        val tail = stderr.lines().filter { it.isNotBlank() }.takeLast(4).joinToString("\n").ifBlank { null }
        return when {
            init == null && (exit == 127 || stderr.contains("not found")) -> failed(ToolErrorKind.COMMAND_NOT_FOUND, tail)
            init == null && exit != null && exit != 0 -> failed(ToolErrorKind.OTHER, tail ?: "exit $exit")
            init == null -> failed(ToolErrorKind.TIMEOUT, tail)
            init.has("error") -> failed(ToolErrorKind.OTHER, init.optJSONObject("error")?.optString("message") ?: tail)
            list?.optJSONObject("result") != null -> McpTestResult.Ok(toolNames(list.getJSONObject("result")), millis)
            else -> failed(ToolErrorKind.OTHER, list?.optJSONObject("error")?.optString("message") ?: tail)
        }
    }

    private fun toolNames(result: JSONObject): List<String> {
        val tools = result.optJSONArray("tools") ?: return emptyList()
        return (0 until tools.length()).mapNotNull { tools.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
    }

    private fun failed(kind: ToolErrorKind, detail: String?) =
        McpTestResult.Failed(ToolError(kind, detail?.lineSequence()?.lastOrNull().orEmpty(), detail))

    /** Streamable HTTP: POST JSON-RPC, answer as JSON or as an SSE stream; keeps Mcp-Session-Id. */
    fun probeHttp(url: String, headers: Map<String, String>, timeoutMs: Int = 20_000, clock: () -> Long = System::currentTimeMillis): McpTestResult {
        val start = clock()
        return try {
            var session: String? = null
            val init = post(url, headers, INIT, null, timeoutMs).also { session = it.session }
            if (init.code == 401 || init.code == 403) return failed(ToolErrorKind.AUTH_REQUIRED, "HTTP ${init.code}")
            if (init.code !in 200..299) return failed(ToolErrorKind.OTHER, "HTTP ${init.code} ${init.body.take(200)}")
            val initMsg = jsonRpcMessage(init.body, 1) ?: return failed(ToolErrorKind.OTHER, init.body.take(200))
            if (initMsg.has("error")) return failed(ToolErrorKind.OTHER, initMsg.optJSONObject("error")?.optString("message"))
            post(url, headers, INITIALIZED, session, timeoutMs)
            val list = post(url, headers, LIST, session, timeoutMs)
            if (list.code == 401 || list.code == 403) return failed(ToolErrorKind.AUTH_REQUIRED, "HTTP ${list.code}")
            val msg = jsonRpcMessage(list.body, 2) ?: return failed(ToolErrorKind.OTHER, "HTTP ${list.code} ${list.body.take(200)}")
            msg.optJSONObject("result")?.let { McpTestResult.Ok(toolNames(it), clock() - start) }
                ?: failed(ToolErrorKind.OTHER, msg.optJSONObject("error")?.optString("message"))
        } catch (e: SocketTimeoutException) {
            failed(ToolErrorKind.TIMEOUT, e.message)
        } catch (e: UnknownHostException) {
            failed(ToolErrorKind.NETWORK, e.message)
        } catch (e: IOException) {
            failed(ToolErrorKind.NETWORK, e.message)
        } catch (e: IllegalArgumentException) {
            failed(ToolErrorKind.INVALID_INPUT, e.message)
        }
    }

    private class Reply(val code: Int, val body: String, val session: String?)

    private fun post(url: String, headers: Map<String, String>, body: String, session: String?, timeoutMs: Int): Reply {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.doOutput = true
            val bytes = body.toByteArray()
            // MCPFIX-d: streamed, so the HTTP stack never silently re-POSTs it (same fix as HttpChannel, MCPFIX-a).
            c.setFixedLengthStreamingMode(bytes.size)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "application/json, text/event-stream")
            c.setRequestProperty("MCP-Protocol-Version", "2025-06-18")
            session?.let { c.setRequestProperty("Mcp-Session-Id", it) }
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            val stream = if (code >= 400) c.errorStream else c.inputStream
            val text = stream?.bufferedReader()?.use { r -> readUntilAnswer(r) }.orEmpty()
            return Reply(code, text, c.getHeaderField("Mcp-Session-Id") ?: session)
        } finally {
            c.disconnect()
        }
    }

    /** Reads a JSON body whole, or an SSE stream only until its first data event (the stream may stay open). */
    private fun readUntilAnswer(r: java.io.BufferedReader): String {
        val sb = StringBuilder()
        while (true) {
            val line = r.readLine() ?: break
            sb.append(line).append('\n')
            if (line.startsWith("data:") && line.removePrefix("data:").trim().startsWith("{\"")) {
                if (line.contains("\"id\"")) break
            }
        }
        return sb.toString()
    }

    /** The JSON-RPC message with [id] from a JSON body or SSE "data:" lines. */
    fun jsonRpcMessage(body: String, id: Int): JSONObject? {
        val candidates = if (body.trimStart().startsWith("{")) listOf(body.trim())
        else body.lines().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }
        return candidates.mapNotNull { runCatching { JSONObject(it) }.getOrNull() }.firstOrNull { it.optInt("id", -1) == id }
    }

    /** Runs inside Linux as `sh -c STDIO_SCRIPT sh <command> <args…>`; tested with real sh on the build box. */
    val STDIO_SCRIPT: String = """
trap '' PIPE
d=${'$'}(mktemp -d) || exit 1
mkfifo "${'$'}d/in" || exit 1
"${'$'}@" < "${'$'}d/in" > "${'$'}d/out" 2> "${'$'}d/err" &
pid=${'$'}!
exec 3> "${'$'}d/in"
printf '%s\n' "${'$'}MCP_INIT" >&3
i=0
while [ "${'$'}i" -lt "${'$'}{MCP_START_WAIT:-180}" ]; do
  grep -Eq '"id" ?: ?1[,} ]' "${'$'}d/out" && break
  kill -0 "${'$'}pid" 2>/dev/null || break
  sleep 0.5; i=${'$'}((i + 1))
done
printf '%s\n%s\n' "${'$'}MCP_INITED" "${'$'}MCP_LIST" >&3 2>/dev/null
i=0
grep -Eq '"id" ?: ?1[,} ]' "${'$'}d/out" || i=40
while [ "${'$'}i" -lt 40 ]; do
  grep -Eq '"id" ?: ?2[,} ]' "${'$'}d/out" && break
  kill -0 "${'$'}pid" 2>/dev/null || break
  sleep 0.5; i=${'$'}((i + 1))
done
exec 3>&-
alive=0; kill -0 "${'$'}pid" 2>/dev/null && alive=1
kill "${'$'}pid" 2>/dev/null; sleep 0.2; kill -9 "${'$'}pid" 2>/dev/null
wait "${'$'}pid" 2>/dev/null; code=${'$'}?
[ "${'$'}alive" = 1 ] && code=0
cat "${'$'}d/out"; printf '\036OUTLAW-STDERR\036'; tail -c 2000 "${'$'}d/err"; printf '\036EXIT %s' "${'$'}code"
rm -rf "${'$'}d"
""".trimStart()
}
