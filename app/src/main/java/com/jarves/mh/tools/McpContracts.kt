package com.jarves.mh.tools

import kotlinx.coroutines.flow.StateFlow

/** How agy reaches an MCP server: a local process over stdio, or Streamable HTTP (legacy SSE is unsupported by agy). */
enum class McpTransport { STDIO, HTTP }

/**
 * Where a server is configured. agy 1.3.4 only has a global file (`~/.gemini/config/mcp_config.json`
 * inside the Linux home), so [USER] is what `agy mcp add` writes; [PROJECT] means a server shipped by a
 * project plugin (`.agents/plugins/<name>/mcp_config.json`) and is read-only in the UI unless the backend
 * supports editing it.
 */
enum class McpScope { USER, PROJECT }

/** Last known health of a server. [UNKNOWN] until a test or a run has touched it. */
enum class McpStatus { CONNECTED, ERROR, UNKNOWN }

/**
 * One MCP server as shown in the list and edited in the add/edit sheet.
 *
 * @property id stable key; agy keys servers by name, so a backend may use [name] as the id.
 * @property command stdio only: the executable (e.g. "npx"). [args] and [env] go with it.
 * @property url http only: the Streamable HTTP endpoint. [headers] go with it (e.g. Authorization).
 * @property toolCount tools the server exposed on its last successful test, or null if never tested.
 * @property lastError raw text of the last failure (shown behind "Détails").
 */
data class McpServer(
    val id: String,
    val name: String,
    val transport: McpTransport,
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val url: String = "",
    val headers: Map<String, String> = emptyMap(),
    val scope: McpScope = McpScope.USER,
    val enabled: Boolean = true,
    val status: McpStatus = McpStatus.UNKNOWN,
    val toolCount: Int? = null,
    val lastError: String? = null,
    /** MCPX-A7-a (RV-MCPX3 MUST-1): set ONLY by RemotePresets.servers (app code); no config file parser can set it. */
    val appPreset: String? = null,
    /**
     * v22-mcp R3 (critic R2 S-2): an [McpTransport.HTTP] server declared `"type": "sse"` (Claude's older HTTP+SSE
     * transport). Read from the config files only; Claude's generated config writes it back as `sse`, not `http`.
     */
    val sse: Boolean = false,
) {
    /** Lane MCP1: tokens live in [headers]/[env] (GitHub Bearer, keys); a log or crash line never prints their values. */
    override fun toString(): String =
        "McpServer(id=$id, name=$name, transport=$transport, command=$command, args=$args, env=${env.keys}, url=$url, headers=${headers.keys}, scope=$scope, enabled=$enabled, status=$status)"

    /**
     * FL4 minor 10: a stdio server started through a package runner (npx, pnpm dlx, bunx, uvx, pipx run) may
     * download the server on its first start or "Tester" (up to 90 s, mobile data). The UI shows
     * R.string.fl4_mcp_may_download next to "Tester" when true (lane D).
     */
    val mayDownload: Boolean
        get() {
            if (transport != McpTransport.STDIO) return false
            val tool = command.trim().substringAfterLast('/').substringBefore(' ')
            val first = args.firstOrNull().orEmpty()
            return tool in setOf("npx", "bunx", "uvx") || (tool == "pnpm" && first == "dlx") ||
                (tool == "pipx" && first == "run") || (tool == "npm" && first == "exec") ||
                (tool == "yarn" && first == "dlx")
        }
}

/** The list screen's whole state. */
data class McpListState(
    val loading: Boolean = false,
    val servers: List<McpServer> = emptyList(),
    /** Failure to read the configuration at all (e.g. Linux not installed). */
    val error: ToolError? = null,
    /** Ids with a test in flight. */
    val testing: Set<String> = emptySet(),
)

/** Result of "Tester": the tools the server exposed, or why it failed. */
sealed interface McpTestResult {
    data class Ok(val toolNames: List<String>, val millis: Long) : McpTestResult
    data class Failed(val error: ToolError) : McpTestResult

    companion object {
        /** NET11-i: the answer to a second « Tester » while the first test of that server still runs (no second probe). */
        const val ALREADY_RUNNING = "Un test est déjà en cours pour ce serveur."
    }
}

/**
 * Backend for the MCP servers screen. All suspend functions are main-safe; [state] is the single
 * source of truth for the list and is updated by every mutating call.
 */
interface McpRepository {
    val state: StateFlow<McpListState>

    /** Re-reads the configuration (and, if cheap, the status) and returns the list. */
    suspend fun list(): ToolResult<List<McpServer>>

    /** Adds a server; fails with [ToolErrorKind.INVALID_INPUT] when the name is taken. */
    suspend fun add(server: McpServer): ToolResult<McpServer>

    /** Replaces the server with the same [McpServer.id]. */
    suspend fun update(server: McpServer): ToolResult<McpServer>

    suspend fun remove(id: String): ToolResult<Unit>

    /** `agy mcp enable|disable <name>`. */
    suspend fun setEnabled(id: String, enabled: Boolean): ToolResult<Unit>

    /** Starts the server once, lists its tools, stops it; updates [McpServer.status] and [McpServer.toolCount]. */
    suspend fun test(id: String): McpTestResult
}

/** A field the add/edit sheet must flag. */
enum class McpField { NAME, COMMAND, URL, ENV, HEADERS }

/** Why a field is invalid; the UI turns it into a sentence. */
enum class McpFieldProblem { REQUIRED, NAME_FORMAT, NAME_TAKEN, URL_FORMAT, KEY_VALUE_FORMAT }

/** Pure validation and parsing for the add/edit sheet, shared by the UI and the backend. */
object McpValidation {
    private val NAME = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$")

    /** Problems per field for a draft; empty means the draft can be saved. [takenNames] excludes the server being edited. */
    fun validate(draft: McpServer, takenNames: Set<String> = emptySet()): Map<McpField, McpFieldProblem> {
        val out = linkedMapOf<McpField, McpFieldProblem>()
        val name = draft.name.trim()
        when {
            name.isEmpty() -> out[McpField.NAME] = McpFieldProblem.REQUIRED
            !NAME.matches(name) -> out[McpField.NAME] = McpFieldProblem.NAME_FORMAT
            name in takenNames -> out[McpField.NAME] = McpFieldProblem.NAME_TAKEN
        }
        when (draft.transport) {
            McpTransport.STDIO -> if (draft.command.isBlank()) out[McpField.COMMAND] = McpFieldProblem.REQUIRED
            McpTransport.HTTP -> {
                val url = draft.url.trim()
                if (url.isEmpty()) out[McpField.URL] = McpFieldProblem.REQUIRED
                else if (!(url.startsWith("https://") || url.startsWith("http://")) || url.length < 10 || ' ' in url) {
                    out[McpField.URL] = McpFieldProblem.URL_FORMAT
                }
            }
        }
        return out
    }

    /** Splits a command line typed in one field into the executable and its arguments (quotes respected). */
    fun splitCommandLine(line: String): Pair<String, List<String>> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var any = false
        for (ch in line.trim()) {
            when {
                quote != null && ch == quote -> quote = null
                quote != null -> cur.append(ch)
                ch == '"' || ch == '\'' -> { quote = ch; any = true }
                ch.isWhitespace() -> { if (cur.isNotEmpty() || any) { parts += cur.toString(); cur.clear(); any = false } }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty() || any) parts += cur.toString()
        return (parts.firstOrNull() ?: "") to parts.drop(1)
    }

    /** Parses "KEY=value" lines (env) or "Name: value" lines (headers); null when a non-blank line is malformed. */
    fun parsePairs(text: String, separator: Char): Map<String, String>? {
        val out = linkedMapOf<String, String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val at = line.indexOf(separator)
            if (at <= 0) return null
            out[line.substring(0, at).trim()] = line.substring(at + 1).trim()
        }
        return out
    }
}
