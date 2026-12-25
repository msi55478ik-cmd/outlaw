package com.jarves.mh.hooks

import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v22-mcp R2, item 6 (critic 1-S1, agy double card). Claude's exemption (`mcp__outlaw__*`) is verified on the real binary
 * (V22ClaudeBridgeE2eTest). agy's name for an MCP tool in a PreToolUse payload is NOT verified: the real agy CLI (x86-64,
 * run here) needs a Google sign-in for any turn, and its binary only shows that MCP tools can reach the model either under
 * a prefixed name (GetMcpToolNameWithPrefix, e.g. `mcp_chrome_devtools_…`) or through the on-demand dispatcher tool
 * `call_mcp_tool`, and that plugin servers are renamed `<plugin>_<server>`. A prefix rule like `mcp_outlaw_*` would then
 * also match a plugin named `outlaw` (`mcp_outlaw_<server>_<tool>`), i.e. a server the app does not control would skip
 * the hook. So the agy hook keeps NO exemption: an outlaw tool costs agy's card plus the bridge's card (two cards, never
 * zero). This test pins that safe state until the name is checked on a signed-in agy.
 */
class V22AgyBridgeNamesTest {
    private val candidates = listOf("mcp_outlaw_connecteurs_github_get", "mcp__outlaw__connecteurs_github_get", "outlaw_connecteurs_github_get", "call_mcp_tool", "mcp_outlaw_x_echo")

    @Test fun agyHookHasNoOutlawExemption_soNoUnverifiedNameSkipsTheCard() {
        candidates.forEach { assertFalse(it, ApprovalProtocol.isReadOnly(it)) }
        val script = ApprovalProtocol.script(1)
        listOf("mcp_outlaw", "mcp__outlaw", "call_mcp_tool").forEach { assertFalse("agy hook must not exempt $it", script.contains(it)) }
        candidates.forEach { name ->
            val body = JSONObject().put("toolCall", JSONObject().put("name", name).put("args", JSONObject().put("server_name", "outlaw").put("tool_name", "connecteurs_github_get"))).toString()
            assertNull(name, SafeAutoAllow.verdict(name, body, "demo"))
        }
    }
}
