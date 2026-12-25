package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.builtin.RequestSecretTool
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore
import com.jarves.mh.outlaw.vault.McpKeyOrigins
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import com.jarves.mh.outlaw.vault.VaultHeaders
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer

/**
 * RV-MCPX MUST-1 (MCPX-A4-a): a `vault:` handle is resolved only for a server the PERSON configured ([McpScope.USER]:
 * presets switched on in « En ligne », entries added in Réglages / the agy config) and only when the handle was issued for
 * THAT server: `vault:mcp/<slotFor(name)>` (request_secret with mcp_server) or an OAuth token slot `oauth.<id|name>.*`
 * (MCPX-B). A project `.mcp.json` server, or any other handle, is refused fail-closed before a request leaves.
 * Bound in the callers: the frozen vault API (fbd10e0) is unchanged.
 */
object VaultBinding {
    fun handlesIn(server: McpServer): List<SecretHandle> =
        server.headers.values.flatMap { v -> SecretHandle.IN_TEXT.findAll(v).map { SecretHandle(it.value) }.toList() }.distinct()

    fun allowed(server: McpServer, h: SecretHandle): Boolean {
        if (server.scope != McpScope.USER) return false
        // MCPX-A7-a (RV-MCPX3 MUST-1): an OAuth token slot is bound ONLY through the preset mapping (app-side provenance +
        // exact preset URL), and only its access token ever goes on the wire — never `.refresh`. The old name-only rule
        // (`oauth.<name>.*` for any USER server of that name) is gone: a guest-written agy entry could claim it.
        if (h.namespace == OAuthStore.NS || h.slot.startsWith("oauth.")) {
            val preset = RemotePresets.oauthPresetOf(server) ?: return false
            return h.namespace == OAuthStore.NS && h.slot == "oauth.${preset.id}.access"
        }
        return h.namespace == "mcp" && listOf(server.name, server.id).filter { it.isNotBlank() }.any { h.slot == RequestSecretTool.slotFor(it) }
    }

    fun refused(server: McpServer): List<SecretHandle> = handlesIn(server).filterNot { allowed(server, it) }

    /**
     * The transport-edge header resolver for [server] (MCPX-A6-b): a value with no handle passes as typed; every handle
     * in a value — the configured headers AND the header the OAuth layer hands back after a 401 — is checked against
     * [allowed] first (refused fail-closed), then resolved from [vault] right before the request.
     */
    fun resolver(server: McpServer, vault: () -> SecretVault?): (String) -> String = { v ->
        if (!VaultHeaders.hasHandle(v)) v else {
            val vt = vault()
            // MCPX-A7-c (RV-MCPX3 SHOULD-1): a request_secret key (`vault:mcp/<slot>`) is also bound to the server URL the
            // app recorded for that slot (McpKeyOrigins); another URL under the same name is refused before a request leaves.
            val bad = SecretHandle.IN_TEXT.findAll(v).map { SecretHandle(it.value) }
                .filterNot { allowed(server, it) && (vt == null || it.namespace != "mcp" || McpKeyOrigins.bindOrCheck(vt, it, server.url)) }.toList()
            if (bad.isNotEmpty()) throw Refused(server, bad)
            vt?.let { VaultHeaders.resolveValue(v, it) } ?: v
        }
    }

    class Refused(server: McpServer, handles: List<SecretHandle>) : McpException(
        "${server.name}: ${handles.joinToString { it.ref }} is not bound to this server, so it was not sent " +
            "(a vault key goes only to the server you added in Réglages it was requested for)",
    )
}
