package com.jarves.mh.hooks

import java.util.concurrent.ConcurrentHashMap

/**
 * Approvals rework: MCP tools their server marked read-only (`annotations.readOnlyHint = true` in tools/list), by the
 * name the engine shows the hook (`mcp__<server>__<tool>` for Claude Code, the native wire name for Outlaw). « Auto »
 * lets only these through; any other MCP tool asks. Filled by whoever lists a server's tools (the MCP lane wires
 * [record] where tools/list is parsed); empty = every MCP tool asks, the safe side.
 */
object McpReadOnlyRegistry {
    private val names = ConcurrentHashMap.newKeySet<String>()

    fun record(name: String, readOnly: Boolean) {
        if (readOnly) names += name else names -= name
    }

    fun isReadOnly(name: String): Boolean = name in names

    fun clear() = names.clear()
}
