package com.jarves.mh.mcp

import com.jarves.mh.outlaw.vault.VaultHeaders
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.security.MessageDigest

/**
 * v22-mcp (Guest 2026-10-26 10:55: « les agents n'arrivent pas à les utiliser, il ne les détecte même pas »): the ONE
 * list of what an agent may use beside its own tools, whatever the engine:
 *
 * - the MCP servers the person switched on (Réglages › MCP = agy's global file, the project's approved `.outlaw/mcp.json`);
 * - the « En ligne » presets (app-private switches, keys in the Coffre);
 * - the connected Connecteurs (tokens in the Coffre, tools in the app).
 *
 * An engine connects a server itself only when that server carries no Coffre handle ([direct]). Everything else — the
 * connectors, the presets, a server whose header is `vault:…` — goes through the app's own MCP server, [BRIDGE]
 * (OutlawBridgeServer: loopback HTTP, one random token per project, secrets resolved in the app at call time and never
 * written to a file). Each engine gets the same set rendered into its own config ([McpEngineServers], [AgyMcpRender]).
 */
object AgentToolSet {
    /** The app's bridge entry in every engine's config. A server the person or a repo declares under this name is ignored. */
    const val BRIDGE = "outlaw"

    /**
     * A person's or project's server may not take the bridge's name: not « outlaw » in any case, and nothing starting with
     * « outlaw_ » (Claude's `mcp__outlaw__` prefix would then also match it and the approval hook would let it through).
     */
    fun reservedName(name: String): Boolean = name.lowercase().let { it == BRIDGE || it.startsWith(BRIDGE + "_") }

    /** Carries the bridge's tool-set signature: a change rewrites the config, so a warm engine process restarts. */
    const val SIGNATURE_HEADER = "X-Outlaw-Tools"

    /**
     * Whether [s] needs the Coffre: a `vault:` handle in a header (an engine would send it as written). Env values are not
     * resolved by any client (stdio env handles are not supported anywhere; such a server is handed on as it is).
     */
    fun carriesHandle(s: McpServer): Boolean = s.headers.values.any(VaultHeaders::hasHandle)

    data class Split(val direct: List<McpServer>, val bridged: List<McpServer>)

    /**
     * [declared] (enabled servers from the global and project files) and [presets] (« En ligne » switched on) split into
     * what an engine connects itself and what the bridge carries. A handle-carrying PROJECT entry is dropped: a Coffre key
     * only ever goes to a server the person configured (VaultBinding refuses it anyway).
     */
    fun split(declared: List<McpServer>, presets: List<McpServer> = emptyList()): Split {
        val usable = declared.filter { it.enabled && !reservedName(it.name) }
        val direct = usable.filterNot(::carriesHandle)
        val bridged = (usable.filter { carriesHandle(it) && it.scope == McpScope.USER } + presets.filter { it.name != BRIDGE })
            .filter { b -> direct.none { it.name == b.name } }
            .distinctBy { it.name }
        return Split(direct, bridged)
    }

    /** The bridge as an engine sees it: HTTP to the app on 127.0.0.1, the project's token, the tool-set signature. */
    fun bridgeServer(url: String, token: String, signature: String): McpServer = McpServer(
        id = BRIDGE,
        name = BRIDGE,
        transport = McpTransport.HTTP,
        url = url,
        headers = linkedMapOf("Authorization" to "Bearer $token", SIGNATURE_HEADER to signature),
        scope = McpScope.USER,
    )

    /** A short stable digest of what the bridge offers (tool names), so the configs change exactly when the set does. */
    fun signature(toolNames: Collection<String>): String {
        val d = MessageDigest.getInstance("SHA-256").digest(toolNames.sorted().joinToString("\n").toByteArray(Charsets.UTF_8))
        return d.take(8).joinToString("") { "%02x".format(it) }
    }

    /**
     * The tool name an engine sees for a bridged tool (it adds `mcp__outlaw__` itself): `mcp__connecteurs__github_get`
     * → `connecteurs_github_get`. At most 48 characters, so the engine's full name stays within 64.
     */
    fun bridgeName(wireName: String): String =
        wireName.removePrefix("mcp__").replace("__", "_").replace(Regex("[^A-Za-z0-9_-]"), "_").take(48)

    /**
     * One line for an agent's brief, the same for every engine: which connectors and servers it has. Empty when none.
     * Names only (brands and server names), never a URL, a header or a key.
     */
    fun brief(connectors: List<String>, servers: List<String>): String {
        if (connectors.isEmpty() && servers.isEmpty()) return ""
        return buildString {
            append("Outils Outlaw disponibles :")
            if (connectors.isNotEmpty()) append(" connecteurs ").append(connectors.joinToString(", "))
            if (connectors.isNotEmpty() && servers.isNotEmpty()) append(" ;")
            if (servers.isNotEmpty()) append(" serveurs MCP ").append(servers.joinToString(", "))
            append(". Utilise-les directement (outils MCP « ").append(BRIDGE).append(" » ou du nom du serveur).")
        }
    }
}
