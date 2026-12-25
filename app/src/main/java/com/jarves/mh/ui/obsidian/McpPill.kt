package com.jarves.mh.ui.obsidian

/**
 * beta3 (Guest 2026-10-24 15:54 PDT, chantier 1d): the smart pill of an MCP tool call. Never the raw
 * « Call mcp tool · {"A...n \"b » again: « Outlaw Studio · theme.json (write file) · 2,1 s › ».
 *
 * Generic over the engines: agy's `call_mcp_tool` (display « Call mcp tool », detail = its parameters JSON, cut at 500
 * chars by the bridge — so fields are read with tolerant regexes, never a JSON parse that a cut breaks), Claude Code's
 * `mcp__<server>__<tool>`, and Gemini's `<server>__<tool>`. Pure, for the tests.
 */
object McpPill {
    data class Parsed(
        /** The server id as the engine named it (`outlaw_config`). */
        val server: String,
        /** Its display name (« Outlaw Studio » for Outlaw's own config server, else the id made readable). */
        val serverLabel: String,
        /** The MCP tool, readable (« write file »), or null when the call did not say. */
        val tool: String?,
        /** The main argument, short (a file's base name, a query), or null. */
        val mainArg: String?,
    ) {
        /** « theme.json (write file) », « theme.json », « write file » or empty. */
        val target: String
            get() = when {
                mainArg != null && tool != null -> "$mainArg ($tool)"
                mainArg != null -> mainArg
                tool != null -> tool
                else -> ""
            }

        /** True for Outlaw's own server (the palette icon). */
        val isOutlawStudio: Boolean get() = serverLabel == OUTLAW_STUDIO
    }

    const val OUTLAW_STUDIO = "Outlaw Studio"
    private val STUDIO_IDS = setOf("outlaw_config", "outlaw-config", "outlawconfig", "outlaw_studio", "outlaw-studio", "outlaw")
    private val GENERIC_NAMES = setOf("call mcp tool", "call_mcp_tool", "callmcptool", "mcp tool", "mcp_tool", "use_mcp_tool", "use mcp tool")
    private val SERVER_KEYS = listOf("ServerName", "serverName", "server_name", "Server", "server")
    private val TOOL_KEYS = listOf("ToolName", "toolName", "tool_name", "Tool", "tool", "name", "Name")
    private val ARG_KEYS = listOf(
        "path", "Path", "file", "File", "file_path", "filePath", "FilePath", "TargetFile", "target", "relativePath", "rel",
        "uri", "url", "query", "Query", "pattern", "key", "id",
    )

    /** The pill for [tool] + [detail], or null when this is not an MCP call (the normal card then). */
    fun parse(tool: String?, detail: String): Parsed? {
        val t = tool?.trim().orEmpty()
        val low = t.lowercase()
        val (server, mcpTool) = when {
            low in GENERIC_NAMES -> (field(detail, SERVER_KEYS) ?: return null) to field(detail, TOOL_KEYS)
            low.startsWith("mcp__") -> {
                val parts = t.removePrefix("mcp__").removePrefix("MCP__").split("__", limit = 2)
                parts[0].takeIf { it.isNotBlank() }?.let { it to parts.getOrNull(1) } ?: return null
            }
            else -> return null
        }
        // The tool's own arguments: agy carries them as an "Arguments" string of JSON (escaped quotes) or an object.
        val args = detail.substringAfter("\"Arguments\"", detail.substringAfter("\"arguments\"", detail)).replace("\\\"", "\"")
        val main = field(args, ARG_KEYS)?.let(::shortArg)
        return Parsed(server, label(server), mcpTool?.let(::readable)?.takeIf { it.isNotBlank() }, main)
    }

    /** « Outlaw Studio » for Outlaw's config server; otherwise the id with `_`/`-` as spaces, first letter up. */
    fun label(server: String): String {
        val s = server.trim()
        if (s.lowercase() in STUDIO_IDS) return OUTLAW_STUDIO
        return s.replace('_', ' ').replace('-', ' ').trim().replaceFirstChar { it.uppercase() }
    }

    private fun readable(tool: String): String = tool.trim().replace('_', ' ').replace('-', ' ').replace(Regex("\\s+"), " ")

    /** A path becomes its base name (never a raw /root or /workspace path in the chat); anything else is cut to 40. */
    internal fun shortArg(value: String): String? {
        val v = value.trim().trim('"').takeIf { it.isNotBlank() } ?: return null
        val base = if ('/' in v && !v.startsWith("http")) v.trimEnd('/').substringAfterLast('/') else v
        val one = base.lineSequence().firstOrNull().orEmpty().trim()
        return if (one.length <= 40) one.ifBlank { null } else one.take(39) + "…"
    }

    /** The first `"key": "value"` (or `"key": value`) among [keys], tolerant of a text cut anywhere after it. */
    internal fun field(text: String, keys: List<String>): String? {
        for (k in keys) {
            val r = Regex("\"" + Regex.escape(k) + "\"\\s*:\\s*(?:\"((?:[^\"\\\\]|\\\\.)*)\"|([A-Za-z0-9_.:/-]+))")
            val m = r.find(text) ?: continue
            val v = (m.groupValues[1].ifEmpty { m.groupValues[2] }).replace("\\/", "/").trim()
            if (v.isNotEmpty() && v != "null") return v
        }
        return null
    }
}
