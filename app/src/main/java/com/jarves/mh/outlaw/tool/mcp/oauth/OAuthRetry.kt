package com.jarves.mh.outlaw.tool.mcp.oauth

import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.tools.McpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * MCPX-A6-b (RV-MCPX2 MUST-2): the transport's 401 answer. Only the person's OWN OAuth preset server is answered —
 * [McpScope.USER], the preset's server name and the preset's URL — never a project `.mcp.json` server that merely
 * points at the preset's URL (no refresh runs for it either). The answer is a handle, resolved through the binding.
 */
object OAuthRetry {
    // MCPX-A7-a: the same app-side preset mapping as VaultBinding (provenance marker + exact preset URL).
    fun presetFor(owner: McpServer?): RemotePresets.Preset? = owner?.let { RemotePresets.oauthPresetOf(it) }

    fun handler(
        after401: (presetId: String, sentAuthorization: String?) -> Map<String, String>?,
        onGiveUp: () -> Unit = {},
    ): suspend (McpServer?, String, String?) -> Map<String, String>? = { owner, _, sent ->
        presetFor(owner)?.let { p -> withContext(Dispatchers.IO) { after401(p.id, sent) }.also { if (it == null) onGiveUp() } }
    }
}
