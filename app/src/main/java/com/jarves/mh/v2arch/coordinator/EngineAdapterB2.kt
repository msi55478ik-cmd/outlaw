package com.jarves.mh.v2arch.coordinator

import com.jarves.mh.model.AgentKind

/**
 * v2e: the tool vocabularies of Hermes Agent and OpenClaw as their ACP bridges title the calls.
 *
 * - Hermes Agent v0.22.5, acp_adapter/tools.py: title « <tool_name>: <preview> » (build_tool_title) and the ACP kind from
 *   TOOL_KIND_MAP (read_file read; write_file, patch, skill_manage edit; search_files search; terminal, process,
 *   execute_code, delegate_task execute; web_search, web_extract, browser_navigate fetch; todo other).
 * - OpenClaw 2026.10.7, src/acp/event-mapper.ts: title « <name>: key: value, … » (formatToolTitle); its core tools are
 *   read, write, edit, apply_patch, exec, process, web_search, web_fetch (the kind is a regex guess, inferToolKind).
 *
 * The bare ACP kinds stay mapped too (a title can be missing: the bridge then names the call by its kind).
 */
object EngineAdapterB2 {
    private val ACP_KINDS = mapOf(
        "read" to ToolKind.READ, "edit" to ToolKind.WRITE, "delete" to ToolKind.WRITE, "move" to ToolKind.WRITE,
        "execute" to ToolKind.SHELL, "search" to ToolKind.SEARCH, "fetch" to ToolKind.WEB, "think" to ToolKind.OTHER,
    )

    private val HERMES = mapOf(
        "read_file" to ToolKind.READ, "skill_view" to ToolKind.READ, "skills_list" to ToolKind.READ,
        "write_file" to ToolKind.WRITE, "patch" to ToolKind.WRITE, "skill_manage" to ToolKind.WRITE,
        "search_files" to ToolKind.SEARCH, "session_search" to ToolKind.SEARCH,
        "terminal" to ToolKind.SHELL, "process" to ToolKind.SHELL, "execute_code" to ToolKind.SHELL,
        "web_search" to ToolKind.WEB, "web_extract" to ToolKind.WEB, "browser_navigate" to ToolKind.WEB,
        "delegate_task" to ToolKind.AGENT, "todo" to ToolKind.OTHER, "memory" to ToolKind.OTHER, "_thinking" to ToolKind.OTHER,
    )

    private val OPENCLAW = mapOf(
        "read" to ToolKind.READ, "write" to ToolKind.WRITE, "edit" to ToolKind.WRITE, "apply_patch" to ToolKind.WRITE,
        "exec" to ToolKind.SHELL, "process" to ToolKind.SHELL, "web_search" to ToolKind.WEB, "web_fetch" to ToolKind.WEB,
        "browser" to ToolKind.WEB, "memory_search" to ToolKind.SEARCH, "sessions_spawn" to ToolKind.AGENT,
    )

    fun forEngine(kind: AgentKind): EngineAdapter = when (kind) {
        AgentKind.HERMES_AGENT -> EngineAdapter(
            kind,
            ACP_KINDS + HERMES,
            listOf("path", "command", "pattern", "query", "url", "code", "goal", "title"),
            titleSeparator = ":",
        )
        else -> EngineAdapter(
            kind,
            ACP_KINDS + OPENCLAW,
            listOf("path", "file_path", "command", "query", "url", "title"),
            titleSeparator = ":",
        )
    }
}
