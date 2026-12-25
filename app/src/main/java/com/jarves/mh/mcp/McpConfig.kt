package com.jarves.mh.mcp

import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import org.json.JSONArray
import org.json.JSONObject

/**
 * agy's `~/.gemini/config/mcp_config.json` (global; agy has no per-project MCP config):
 * `{"mcpServers": {"<name>": {"command", "args", "env"} | {"serverUrl" or "url", "headers"}, "disabled": bool}}`.
 * Parsing is tolerant (missing or odd fields are skipped); rewriting keeps unknown keys.
 */
object McpConfig {
    const val HOME_PATH = ".gemini/config/mcp_config.json"

    /**
     * v22-mcp: the app's own key in an entry (agy ignores keys it does not know). `{"managed": true}` = the app's bridge
     * entry (never listed, never edited by the person); `{"enabled": b}` = an entry carrying a Coffre handle, kept
     * `"disabled": true` FOR AGY (agy would send the handle as written) while the person's switch lives here and the
     * app's bridge carries the server.
     */
    const val MARK = "x-outlaw"

    private fun marked(o: JSONObject): JSONObject? = o.optJSONObject(MARK)
    fun isManaged(o: JSONObject): Boolean = marked(o)?.optBoolean("managed", false) == true

    fun read(text: String?): JSONObject =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    fun servers(root: JSONObject): List<McpServer> {
        val all = root.optJSONObject("mcpServers") ?: return emptyList()
        return all.keys().asSequence().toList().sorted().mapNotNull { name ->
            val o = all.optJSONObject(name) ?: return@mapNotNull null
            if (isManaged(o)) return@mapNotNull null
            val url = o.optString("url", "").ifBlank { o.optString("serverUrl", "") }.ifBlank { o.optString("httpUrl", "") }
            val http = url.isNotBlank() && o.optString("command", "").isBlank()
            McpServer(
                id = name,
                name = name,
                transport = if (http) McpTransport.HTTP else McpTransport.STDIO,
                command = o.optString("command", ""),
                args = o.optJSONArray("args")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
                env = o.optJSONObject("env")?.let(::stringMap).orEmpty(),
                url = url,
                headers = o.optJSONObject("headers")?.let(::stringMap).orEmpty(),
                scope = McpScope.USER,
                enabled = marked(o)?.takeIf { it.has("enabled") }?.optBoolean("enabled", true) ?: !o.optBoolean("disabled", false),
                // v22-mcp R3: Claude's `"type": "sse"` (the older HTTP+SSE transport) is kept, so it is written back as sse.
                sse = http && o.optString("type", "").equals("sse", ignoreCase = true),
            )
        }
    }

    private fun stringMap(o: JSONObject): Map<String, String> =
        o.keys().asSequence().associateWith { o.optString(it) }

    /** Writes [server] under its name, keeping keys this app doesn't know. Returns false for a bad name. */
    fun put(root: JSONObject, server: McpServer) {
        val all = root.optJSONObject("mcpServers") ?: JSONObject().also { root.put("mcpServers", it) }
        val o = all.optJSONObject(server.name) ?: JSONObject()
        listOf("command", "args", "env", "url", "serverUrl", "httpUrl", "headers").forEach { o.remove(it) }
        when (server.transport) {
            McpTransport.STDIO -> {
                o.put("command", server.command)
                o.put("args", JSONArray(server.args))
                if (server.env.isNotEmpty()) o.put("env", JSONObject(server.env))
            }
            McpTransport.HTTP -> {
                o.put("serverUrl", server.url)
                if (server.headers.isNotEmpty()) o.put("headers", JSONObject(server.headers))
            }
        }
        if (AgentToolSet.carriesHandle(server)) {
            o.put("disabled", true)
            o.put(MARK, JSONObject().put("enabled", server.enabled))
        } else {
            o.remove(MARK)
            o.put("disabled", !server.enabled)
        }
        all.put(server.name, o)
    }

    fun remove(root: JSONObject, name: String): Boolean {
        val all = root.optJSONObject("mcpServers") ?: return false
        if (all.optJSONObject(name)?.let(::isManaged) == true) return false
        return all.remove(name) != null
    }

    /** Whether the stored entry [name] keeps its switch in [MARK] (a Coffre-handle entry): `agy mcp enable` must not touch it. */
    fun keepsSwitchInMark(root: JSONObject, name: String): Boolean =
        root.optJSONObject("mcpServers")?.optJSONObject(name)?.let { marked(it)?.has("enabled") } == true

    fun setEnabled(root: JSONObject, name: String, enabled: Boolean): Boolean {
        val o = root.optJSONObject("mcpServers")?.optJSONObject(name) ?: return false
        if (isManaged(o)) return false
        val m = marked(o)
        if (m != null && m.has("enabled")) m.put("enabled", enabled) else o.put("disabled", !enabled)
        return true
    }

    fun write(root: JSONObject): String = root.toString(2) + "\n"

    /** `agy mcp add` argv for [server] (flags before the name; `--` so a command may start with '-'). */
    fun addArgs(agy: String, server: McpServer): List<String> = buildList {
        addAll(listOf(agy, "mcp", "add"))
        if (server.transport == McpTransport.HTTP) {
            addAll(listOf("-t", "http"))
            server.headers.forEach { (k, v) -> addAll(listOf("-H", "$k: $v")) }
        }
        server.env.forEach { (k, v) -> addAll(listOf("-e", "$k=$v")) }
        add(server.name)
        when (server.transport) {
            McpTransport.HTTP -> add(server.url)
            McpTransport.STDIO -> { add("--"); add(server.command); addAll(server.args) }
        }
    }
}
