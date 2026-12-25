package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.ui.obsidian.ApprovalRiskLevel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AUDIT A P1 #14: every tool that was neither a command nor a file (ApprovalKind.OTHER: MCP tools…) got a green « Risque
 * faible », an email send or a Notion write included. Red on beta 3: of() had no tool name and returned LOW for OTHER.
 */
class F5McpRiskTest {
    @After fun tearDown() = McpReadOnlyRegistry.clear()

    private fun other(tool: String) = ApprovalRiskLevel.of(ApprovalKind.OTHER, "", tool)

    @Test fun sendingPayingOrDeletingIsHigh() {
        assertEquals(ApprovalRiskLevel.HIGH, other("mcp__gmail__send_email"))
        assertEquals(ApprovalRiskLevel.HIGH, other("mcp__slack__postMessage"))
        assertEquals(ApprovalRiskLevel.HIGH, other("mcp__stripe__create_refund"))
        assertEquals(ApprovalRiskLevel.HIGH, other("mcp__notion__delete_block"))
    }

    @Test fun writingOrUnknownIsMediumNeverLow() {
        assertEquals(ApprovalRiskLevel.MEDIUM, other("mcp__notion__update_page"))
        assertEquals(ApprovalRiskLevel.MEDIUM, other("mcp__gmail__list_messages"))
        assertEquals(ApprovalRiskLevel.MEDIUM, other("mcp__shop__list_orders"))
        assertEquals(ApprovalRiskLevel.MEDIUM, other(""))
    }

    @Test fun onlyAServerMarkedReadOnlyIsLow() {
        McpReadOnlyRegistry.record("mcp__gmail__list_messages", readOnly = true)
        assertEquals(ApprovalRiskLevel.LOW, other("mcp__gmail__list_messages"))
    }

    @Test fun theOtherKindsKeepTheirLevel() {
        assertEquals(ApprovalRiskLevel.LOW, ApprovalRiskLevel.of(ApprovalKind.NETWORK, "https://example.com", "read_url_content"))
        assertEquals(ApprovalRiskLevel.MEDIUM, ApprovalRiskLevel.of(ApprovalKind.COMMAND, "npm test", "run_command"))
        assertEquals(ApprovalRiskLevel.HIGH, ApprovalRiskLevel.of(ApprovalKind.COMMAND, "rm -rf build", "run_command"))
    }

    /**
     * CRITIC_F5 S2: a tool name holding web/http/url/fetch was typed NETWORK by kindOf and fell to LOW before the MCP
     * rule. Red on 3bc1252e: all four were « Risque faible ».
     */
    @Test fun anMcpToolWithANetworkWordIsJudgedByItsVerbNotLow() {
        fun real(tool: String) = ApprovalRiskLevel.of(ApprovalProtocol.kindOf(tool), "", tool)
        assertEquals(ApprovalKind.NETWORK, ApprovalProtocol.kindOf("mcp__zapier__webhook_send"))
        assertEquals(ApprovalRiskLevel.HIGH, real("mcp__zapier__webhook_send"))
        assertEquals(ApprovalRiskLevel.HIGH, real("mcp__x__http_post"))
        assertEquals(ApprovalRiskLevel.MEDIUM, real("mcp__browser__fetch_page"))
        assertEquals(ApprovalRiskLevel.MEDIUM, real("mcp__site__web_update"))
        McpReadOnlyRegistry.record("mcp__browser__fetch_page", readOnly = true)
        assertEquals(ApprovalRiskLevel.LOW, real("mcp__browser__fetch_page"))
    }
}
