package com.jarves.mh.mcp

import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import org.json.JSONArray
import org.json.JSONObject

/**
 * v22-mcp R2 (critic 1-S5): Claude Code runs with `--strict-mcp-config` (so the only `outlaw` it can see is the app's
 * bridge), which makes it ignore every server it would otherwise load itself. The person's own Claude servers are read
 * here and merged into the generated config instead, the way Claude would see them in this project:
 *
 * - user scope: the top-level `mcpServers` of `~/.claude.json`;
 * - local scope: `projects["<cwd>"].mcpServers` of the same file (what `claude mcp add` writes by default);
 * - project scope: the repo's `.mcp.json`, ONLY the entries the person approved in Claude — `enabledMcpjsonServers` or
 *   `enableAllProjectMcpServers` read from the HOME files (`~/.claude.json` project entry, `~/.claude/settings.json`), never
 *   from a file inside the repo (a cloned repo cannot approve its own servers); `disabledMcpjsonServers` wins.
 *
 * Claude's precedence: local > project > user. Entries switched off in Claude (`disabledMcpServers`, `"disabled": true`) and
 * the reserved bridge name are dropped. Known limit: an approval Claude stored only in the repo's
 * `.claude/settings.local.json` is not honoured here (that file sits in the repo the agent can write).
 */
object ClaudeOwnServers {
    fun read(claudeJson: String?, guestWorkspace: String?, mcpJson: String? = null, userSettings: String? = null): List<McpServer> {
        val root = McpConfig.read(claudeJson)
        val project = guestWorkspace?.let { ws -> root.optJSONObject("projects")?.let { p -> p.optJSONObject(ws) ?: p.optJSONObject(ws.trimEnd('/')) ?: p.optJSONObject(ws.trimEnd('/') + "/") } }
        val settings = McpConfig.read(userSettings)
        val disabled = names(project?.optJSONArray("disabledMcpServers"))
        val user = McpConfig.servers(root)
        val local = project?.let(McpConfig::servers).orEmpty()
        val approvedAll = project?.optBoolean("enableAllProjectMcpServers", false) == true || settings.optBoolean("enableAllProjectMcpServers", false)
        val approved = names(project?.optJSONArray("enabledMcpjsonServers")) + names(settings.optJSONArray("enabledMcpjsonServers"))
        val refused = names(project?.optJSONArray("disabledMcpjsonServers")) + names(settings.optJSONArray("disabledMcpjsonServers"))
        val shared = McpConfig.servers(McpConfig.read(mcpJson))
            .filter { (approvedAll || it.name in approved) && it.name !in refused }
            .map { it.copy(scope = McpScope.PROJECT) }
        val byName = LinkedHashMap<String, McpServer>()
        // Lowest precedence first; a later scope replaces an earlier one of the same name.
        for (s in user.map { it.copy(scope = McpScope.USER) } + shared + local.map { it.copy(scope = McpScope.USER) }) byName[s.name] = s
        return byName.values.filter { it.enabled && it.name !in disabled && !AgentToolSet.reservedName(it.name) }
    }

    private fun names(a: JSONArray?): Set<String> = a?.let { (0 until it.length()).map(it::optString).filter(String::isNotBlank).toSet() }.orEmpty()
}
