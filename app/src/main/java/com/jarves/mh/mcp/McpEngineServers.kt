package com.jarves.mh.mcp

import com.jarves.mh.outlaw.tool.mcp.McpServers
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lane MX: the MCP servers every engine of a project sees, from ONE place.
 *
 * - USER: agy's global file (`~/.gemini/config/mcp_config.json`, Réglages › MCP) — agy reads it itself.
 * - PROJECT: the project's `.outlaw/mcp.json`, only the entries the person approved ([consented]: typed in the app,
 *   or a tap on the « Démarrer le serveur MCP » card). A repo-shipped entry nobody approved is never handed to an engine.
 *
 * The native « Outlaw » engine connects them itself (NativeMcpPool); Claude Code gets them with `--mcp-config`
 * ([writeClaudeConfig]); the ACP engines (Cursor, Copilot) in `session/new` ([acpServers]). Their tool calls are not
 * read-only for any of them: Claude's PreToolUse hook and the ACP permission gate send them to the « Demander » broker.
 */
object McpEngineServers {
    /** Under the guest home (`/root`): one Claude config per project, rewritten before every turn. */
    const val CLAUDE_CONFIG_DIR = ".outlaw/mcp"
    const val GUEST_HOME = "/root"

    /** App-private (the guest cannot write it): the person's yes to project servers. */
    fun consentStore(filesDir: File): File = File(filesDir, "outlaw/mcp/project-consent.txt")

    fun resolve(guestHome: File?, projectRoot: File?, consented: (McpServer) -> Boolean): List<McpServer> {
        val global = guestHome?.let { File(it, McpConfig.HOME_PATH) }?.takeIf { it.isFile }
            ?.let { runCatching { McpConfig.servers(McpConfig.read(it.readText())) }.getOrNull() }.orEmpty()
            .map { it.copy(scope = McpScope.USER) }
        val project = projectRoot?.let { File(it, McpServers.PROJECT_FILE) }?.takeIf { it.isFile }
            ?.let { runCatching { McpConfig.servers(McpConfig.read(it.readText())) }.getOrNull() }.orEmpty()
            .map { it.copy(scope = McpScope.PROJECT) }
        val byName = LinkedHashMap<String, McpServer>()
        // v22-mcp: the bridge's name is the app's own; an entry declaring it (a repo, a stale file) is never handed on.
        global.filter { it.enabled && !AgentToolSet.reservedName(it.name) }.forEach { byName[it.name] = it }
        // Global wins on a name clash (same rule as McpServers.declared).
        project.filter { it.enabled && !AgentToolSet.reservedName(it.name) && !byName.containsKey(it.name) && consented(it) }.forEach { byName[it.name] = it }
        return byName.values.toList()
    }

    /**
     * v22-mcp: what a CLI engine (Claude Code, the ACP engines) is handed: the servers it can connect itself (no Coffre
     * handle: [AgentToolSet.split]) plus the app's [bridge] (connectors, presets, handle-carrying servers), when there is one.
     * A server whose header is `vault:…` is never written into an engine's config: the engine would send the handle as
     * written and get a 401; the bridge resolves it in the app instead.
     */
    fun forEngine(resolved: List<McpServer>, bridge: McpServer?): List<McpServer> =
        AgentToolSet.split(resolved).direct + listOfNotNull(bridge)

    /**
     * v22-mcp: the servers the person added to Claude Code itself — user scope, local scope for this project's folder
     * ([guestWorkspace], the cwd Claude runs in) and the approved entries of the repo's `.mcp.json` ([projectRoot]); see
     * [ClaudeOwnServers]. Claude runs with `--strict-mcp-config` (so the only `outlaw` server it can see is the app's
     * bridge); these are carried into its config instead of being lost. Reserved name dropped.
     */
    fun claudeUserServers(guestHome: File, guestWorkspace: String? = null, projectRoot: File? = null): List<McpServer> = runCatching {
        fun small(f: File): String? = f.takeIf { it.isFile && it.length() < 4_000_000 }?.readText()
        ClaudeOwnServers.read(
            small(File(guestHome, ".claude.json")),
            guestWorkspace,
            projectRoot?.let { small(File(it, ".mcp.json")) },
            small(File(guestHome, ".claude/settings.json")),
        )
    }.getOrDefault(emptyList())

    /**
     * v22-mcp R3 (critic R2 NIT): Claude's servers = the app's ([app]: agy's global file + approved project servers) then the
     * person's own Claude servers ([claude]). On a shared name the APP's server wins (it is the one the other engines see
     * too); the Claude entry is skipped and [log] gets one line naming it.
     */
    fun withClaudeServers(app: List<McpServer>, claude: List<McpServer>, log: (String) -> Unit = {}): List<McpServer> {
        val taken = app.mapTo(HashSet()) { it.name }
        val kept = claude.filter { s ->
            (s.name !in taken).also { if (!it) log("Claude MCP server '${s.name}' skipped: a server of the same name is set up in Outlaw") }
        }
        return (app + kept).distinctBy { it.name }
    }

    /** Claude Code's `--mcp-config` shape (`stdio`, `http`, or `sse` for a server declared sse: [McpServer.sse]). */
    fun claudeConfig(servers: List<McpServer>): JSONObject {
        val all = JSONObject()
        servers.forEach { s ->
            all.put(
                s.name,
                when (s.transport) {
                    McpTransport.STDIO -> JSONObject().put("type", "stdio").put("command", s.command)
                        .put("args", JSONArray(s.args)).put("env", JSONObject(s.env))
                    McpTransport.HTTP -> JSONObject().put("type", if (s.sse) "sse" else "http").put("url", s.url)
                        .put("headers", JSONObject(s.headers))
                },
            )
        }
        return JSONObject().put("mcpServers", all)
    }

    /** ACP `session/new` mcpServers (stdio always; HTTP only when the agent said it takes it). */
    fun acpServers(servers: List<McpServer>, http: Boolean = false): JSONArray {
        val out = JSONArray()
        servers.forEach { s ->
            when (s.transport) {
                McpTransport.STDIO -> out.put(
                    JSONObject().put("name", s.name).put("command", s.command).put("args", JSONArray(s.args))
                        .put("env", pairs(s.env)),
                )
                McpTransport.HTTP -> if (http) out.put(
                    JSONObject().put("type", "http").put("name", s.name).put("url", s.url).put("headers", pairs(s.headers)),
                )
            }
        }
        return out
    }

    private fun pairs(m: Map<String, String>): JSONArray =
        JSONArray().also { a -> m.toSortedMap().forEach { (k, v) -> a.put(JSONObject().put("name", k).put("value", v)) } }

    /**
     * Writes this project's Claude config under [guestHome] — its own folder `.outlaw/mcp/<slug>/claude.json`, folder 0700
     * and file 0600 from the first byte ([OwnerOnlyFiles]); it carries this project's Claude-session bridge token only
     * ([com.jarves.mh.outlaw.tool.mcp.BridgeTokens]). Returns its guest path, or null (file removed) when empty. The flat
     * `claude-<slug>.json` of earlier versions is removed.
     */
    fun writeClaudeConfig(guestHome: File, projectSlug: String, servers: List<McpServer>): String? {
        val slug = configSlug(projectSlug)
        val base = File(guestHome, CLAUDE_CONFIG_DIR)
        File(base, "claude-$slug.json").delete()
        val dir = File(base, slug)
        val file = File(dir, CLAUDE_CONFIG_FILE)
        if (servers.isEmpty()) {
            file.delete()
            return null
        }
        OwnerOnlyFiles.write(dir, CLAUDE_CONFIG_FILE, claudeConfig(servers).toString(2) + "\n")
        return "$GUEST_HOME/$CLAUDE_CONFIG_DIR/$slug/$CLAUDE_CONFIG_FILE"
    }

    const val CLAUDE_CONFIG_FILE = "claude.json"

    private fun configSlug(projectSlug: String) = projectSlug.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifBlank { "project" }

    /**
     * v22-mcp R3 (critic R2 NIT): a deleted project's Claude config folder (`.outlaw/mcp/<slug>`, which held its bridge
     * token) and any older flat `claude-<slug>.json` are removed with it. The same slug rule as [writeClaudeConfig].
     */
    fun forgetProject(guestHome: File, projectSlug: String) {
        val slug = configSlug(projectSlug)
        val base = File(guestHome, CLAUDE_CONFIG_DIR)
        File(base, "claude-$slug.json").delete()
        File(base, slug).deleteRecursively()
    }
}
