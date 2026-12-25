package com.jarves.mh.mcp

import com.jarves.mh.outlaw.vault.VaultHeaders
import com.jarves.mh.tools.McpServer
import java.io.File
import org.json.JSONObject

/**
 * v22-mcp: agy's view of the agent tool set, written into agy's ONE config file (`~/.gemini/config/mcp_config.json`,
 * checked with the real agy 1.3.4: `agy mcp add` writes exactly this path and shape) right before agy starts:
 *
 * 1. the app's bridge as a managed http entry `outlaw` (serverUrl + the project's token + the tool-set signature) —
 *    connectors, « En ligne » presets and handle-carrying servers reach agy through it;
 * 2. an entry whose header/env carries a Coffre handle is kept `"disabled": true` for agy (it would send `vault:…` as
 *    written and get a 401); the person's switch moves to [McpConfig.MARK] and the bridge carries that server.
 *
 * The file stays the person's list for everything else (Réglages › MCP reads it, [McpConfig.servers] hides the managed
 * entry). Idempotent: same inputs, same bytes; the returned text feeds agy's warm key (a change restarts a warm agy).
 */
object AgyMcpRender {
    fun render(root: JSONObject, bridge: McpServer?): JSONObject {
        val all = root.optJSONObject("mcpServers") ?: JSONObject().also { root.put("mcpServers", it) }
        for (name in all.keys().asSequence().toList()) {
            val o = all.optJSONObject(name) ?: continue
            if (McpConfig.isManaged(o)) continue
            val carries = o.optJSONObject("headers")?.let { h -> h.keys().asSequence().any { VaultHeaders.hasHandle(h.optString(it)) } } == true
            if (carries && o.optJSONObject(McpConfig.MARK)?.has("enabled") != true) {
                o.put(McpConfig.MARK, JSONObject().put("enabled", !o.optBoolean("disabled", false)))
                o.put("disabled", true)
            } else if (carries) {
                o.put("disabled", true)
            }
        }
        val existing = all.optJSONObject(AgentToolSet.BRIDGE)
        if (existing != null && !McpConfig.isManaged(existing)) {
            // A person's own entry under the reserved name is kept, under a free name, never overwritten.
            var n = 1
            while (all.has("${AgentToolSet.BRIDGE}-$n")) n++
            all.put("${AgentToolSet.BRIDGE}-$n", existing)
            all.remove(AgentToolSet.BRIDGE)
        }
        if (bridge == null) {
            all.remove(AgentToolSet.BRIDGE)
        } else {
            all.put(
                AgentToolSet.BRIDGE,
                JSONObject().put("serverUrl", bridge.url).put("headers", JSONObject(bridge.headers.toSortedMap() as Map<*, *>))
                    .put("disabled", false).put(McpConfig.MARK, JSONObject().put("managed", true)),
            )
        }
        return root
    }

    /** Renders agy's file under [guestHome] (owner-only, written only when it changes); returns its text ("" on failure). */
    fun apply(guestHome: File, bridge: McpServer?): String = runCatching {
        val f = File(guestHome, McpConfig.HOME_PATH)
        val before = f.takeIf { it.isFile }?.readText()
        if (before == null && bridge == null) return@runCatching ""
        val text = McpConfig.write(render(McpConfig.read(before), bridge))
        // v22-mcp R2: owner-only from the first byte (it carries this project's agy-session bridge token).
        if (text != before) OwnerOnlyFiles.write(f.parentFile!!, f.name, text)
        else OwnerOnlyFiles.privateFile(f)
        text
    }.getOrDefault("")
}
