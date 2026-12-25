package com.jarves.mh.v2arch.coordinator

import com.jarves.mh.model.AgentKind

/**
 * Item 1: what differs between engines when their tool events are normalized — the tool names each engine uses and the
 * argument keys that carry the « main » thing (a file, a command, a pattern). Everything else is shared.
 */
class EngineAdapter(
    val engine: AgentKind,
    private val names: Map<String, ToolKind>,
    private val argKeys: List<String>,
    /**
     * v2e: engines whose ACP tool title is « <tool name>: <arguments> » (Hermes Agent, OpenClaw): the name before this
     * separator is what is looked up, so an argument word (« cat README » holds « read ») never decides the kind.
     */
    private val titleSeparator: String? = null,
) {
    /** The engine-independent kind of [tool] (MCP calls first: they are generic over every engine). */
    fun kind(tool: String, detail: String = ""): ToolKind {
        if (isMcp(tool, detail)) return ToolKind.MCP
        val t = titleSeparator?.let { tool.substringBefore(it) }?.trim()?.takeIf { it.isNotEmpty() } ?: tool.trim()
        names[t]?.let { return it }
        names[t.lowercase()]?.let { return it }
        val low = t.lowercase()
        return when {
            "read" in low || "view" in low || "cat" == low || "list" in low || low == "ls" -> ToolKind.READ
            "write" in low || "edit" in low || "patch" in low || "replace" in low || "create" in low -> ToolKind.WRITE
            "bash" in low || "shell" in low || "command" in low || "exec" in low || "terminal" in low -> ToolKind.SHELL
            "grep" in low || "glob" in low || "search" in low || "find" in low -> ToolKind.SEARCH
            "fetch" in low || "url" in low || "web" in low || "browse" in low -> ToolKind.WEB
            "agent" in low || "task" == low || "spawn" in low -> ToolKind.AGENT
            else -> ToolKind.OTHER
        }
    }

    /**
     * A human detail for a tool event: an MCP call's detail is kept as the engine sent it (the smart MCP pill reads it
     * with its own tolerant parser); a JSON detail becomes its main argument; anything else is cleaned and cut.
     */
    fun detail(tool: String, detail: String): String {
        if (isMcp(tool, detail)) return detail
        val clean = StreamSanitizer.clean(detail).trim()
        if (!JsonText.looksLikeJson(clean)) return clean
        return JsonText.firstString(clean, argKeys) ?: JsonText.firstString(clean, COMMON_KEYS) ?: ""
    }

    /** A tool result summary: a JSON result becomes its text field (output, content, result…), else cleaned. */
    fun summary(summary: String): String {
        val clean = StreamSanitizer.clean(summary).trim()
        // Never cut: the chat reads the whole output (the Gradle pipeline finds the APK path at its end).
        if (!JsonText.looksLikeJson(clean)) return clean
        return JsonText.firstString(clean, RESULT_KEYS) ?: ""
    }

    companion object {
        private val COMMON_KEYS = listOf(
            "file_path", "path", "filePath", "file", "command", "cmd", "pattern", "query", "url", "description", "prompt",
        )
        private val RESULT_KEYS = listOf("output", "stdout", "content", "result", "text", "message", "error", "stderr")

        fun forEngine(kind: AgentKind): EngineAdapter = when (kind) {
            AgentKind.CLAUDE_CODE, AgentKind.DEEPSEEK_HARNESS -> EngineAdapter(
                kind,
                mapOf(
                    "Read" to ToolKind.READ, "LS" to ToolKind.READ, "NotebookRead" to ToolKind.READ,
                    "Write" to ToolKind.WRITE, "Edit" to ToolKind.WRITE, "MultiEdit" to ToolKind.WRITE, "NotebookEdit" to ToolKind.WRITE,
                    "Bash" to ToolKind.SHELL, "BashOutput" to ToolKind.SHELL, "KillShell" to ToolKind.SHELL,
                    "Glob" to ToolKind.SEARCH, "Grep" to ToolKind.SEARCH,
                    "WebFetch" to ToolKind.WEB, "WebSearch" to ToolKind.WEB, "Task" to ToolKind.AGENT, "TodoWrite" to ToolKind.OTHER,
                ),
                listOf("file_path", "notebook_path", "command", "pattern", "url", "query", "path", "description"),
            )
            AgentKind.ANTIGRAVITY -> EngineAdapter(
                kind,
                mapOf(
                    "view_file" to ToolKind.READ, "list_dir" to ToolKind.READ, "view_code_item" to ToolKind.READ,
                    "write_to_file" to ToolKind.WRITE, "replace_file_content" to ToolKind.WRITE,
                    "multi_replace_file_content" to ToolKind.WRITE, "run_command" to ToolKind.SHELL,
                    "command_status" to ToolKind.SHELL, "grep_search" to ToolKind.SEARCH, "find_by_name" to ToolKind.SEARCH,
                    "codebase_search" to ToolKind.SEARCH, "read_url_content" to ToolKind.WEB, "search_web" to ToolKind.WEB,
                    "browser_preview" to ToolKind.WEB,
                ),
                listOf("TargetFile", "AbsolutePath", "CommandLine", "DirectoryPath", "SearchPath", "Query", "Pattern", "Url", "query"),
            )
            AgentKind.CURSOR, AgentKind.COPILOT, AgentKind.CODEX -> EngineAdapter(
                kind,
                // ACP tool kinds (agent-client-protocol ToolKind) as the bridges report them.
                mapOf(
                    "read" to ToolKind.READ, "edit" to ToolKind.WRITE, "delete" to ToolKind.WRITE, "move" to ToolKind.WRITE,
                    "execute" to ToolKind.SHELL, "search" to ToolKind.SEARCH, "fetch" to ToolKind.WEB, "think" to ToolKind.OTHER,
                ),
                listOf("path", "abs_path", "command", "pattern", "query", "url", "title"),
            )
            AgentKind.HERMES_AGENT, AgentKind.OPENCLAW -> EngineAdapterB2.forEngine(kind)
            // v22-gem: Gemini CLI through ACP reports ACP kinds; its own tool names (captured 0.65.0) are mapped too, so a
            // `search`-kind list_directory/glob still reads as a read.
            AgentKind.GEMINI_CLI -> EngineAdapter(
                kind,
                mapOf(
                    "read" to ToolKind.READ, "edit" to ToolKind.WRITE, "delete" to ToolKind.WRITE, "move" to ToolKind.WRITE,
                    "execute" to ToolKind.SHELL, "search" to ToolKind.SEARCH, "fetch" to ToolKind.WEB, "think" to ToolKind.OTHER,
                    "read_file" to ToolKind.READ, "read_many_files" to ToolKind.READ, "list_directory" to ToolKind.READ,
                    "glob" to ToolKind.READ, "grep_search" to ToolKind.SEARCH, "write_file" to ToolKind.WRITE,
                    "replace" to ToolKind.WRITE, "run_shell_command" to ToolKind.SHELL, "web_fetch" to ToolKind.WEB,
                    "google_web_search" to ToolKind.WEB, "invoke_agent" to ToolKind.AGENT,
                ),
                listOf("path", "abs_path", "file_path", "dir_path", "command", "pattern", "query", "url", "title"),
            )
            AgentKind.OUTLAW -> EngineAdapter(
                kind,
                mapOf(
                    "read_file" to ToolKind.READ, "list_dir" to ToolKind.READ, "write_file" to ToolKind.WRITE,
                    "edit_file" to ToolKind.WRITE, "apply_patch" to ToolKind.WRITE, "shell" to ToolKind.SHELL,
                    "grep" to ToolKind.SEARCH, "glob" to ToolKind.SEARCH, "web_fetch" to ToolKind.WEB,
                    "web_search" to ToolKind.WEB, "spawn_agent" to ToolKind.AGENT,
                ),
                listOf("path", "file", "command", "pattern", "query", "url", "goal"),
            )
        }
    }
}

/** Tolerant reads of JSON text (a bridge may cut it at 500 chars, so no full parse is required). */
object JsonText {
    fun looksLikeJson(s: String): Boolean {
        val t = s.trimStart()
        return (t.startsWith("{") || t.startsWith("[{")) && Regex(""""[^"\n]{1,64}"\s*:""").containsMatchIn(t)
    }

    /** The first non-blank string value among [keys] (in key order), unescaped, or null. */
    fun firstString(json: String, keys: List<String>): String? {
        for (k in keys) {
            val m = Regex(""""${Regex.escape(k)}"\s*:\s*"((?:\\.|[^"\\])*)"?""").find(json) ?: continue
            val v = unescape(m.groupValues[1]).trim()
            if (v.isNotEmpty()) return StreamSanitizer.clean(v)
        }
        return null
    }

    fun unescape(s: String): String {
        val b = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) { b.append(c); i++; continue }
            when (val n = s[i + 1]) {
                'n' -> b.append('\n')
                't' -> b.append('\t')
                'r' -> Unit
                'u' -> {
                    val hex = s.substring(i + 2, minOf(s.length, i + 6))
                    val code = if (hex.length == 4) hex.toIntOrNull(16) else null
                    if (code != null) { b.append(code.toChar()); i += 6; continue }
                }
                else -> b.append(n)
            }
            i += 2
        }
        return b.toString()
    }
}

/** An MCP call (« mcp__server__tool », or agy's generic « call_mcp_tool » naming its server); same reading as the chat's McpPill. */
internal fun isMcp(tool: String?, detail: String): Boolean {
    val low = tool?.trim()?.lowercase().orEmpty()
    if (low.startsWith("mcp__")) return low.removePrefix("mcp__").substringBefore("__").isNotBlank()
    return low in MCP_GENERIC_NAMES && !JsonText.firstString(detail, MCP_SERVER_KEYS).isNullOrBlank()
}

private val MCP_GENERIC_NAMES = setOf("call mcp tool", "call_mcp_tool", "callmcptool", "mcp tool", "mcp_tool", "use_mcp_tool", "use mcp tool")
private val MCP_SERVER_KEYS = listOf("ServerName", "serverName", "server_name", "Server", "server")
