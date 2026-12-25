package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.mcp.McpErrors
import com.jarves.mh.outlaw.tool.mcp.McpException
import java.io.IOException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertEquals
import org.junit.Test

/** NET11-c/d (RV-FINALB SHOULD-5, NIT-3): the one rule every MCP failure detail uses, ProjectMcpRepository's included. */
class McpErrorsTest {
    @Test fun aBlankOrMissingMessageFallsBackToTheClassNameAndARealMessageIsKept() {
        assertEquals("SSLPeerUnverifiedException", McpErrors.detail(SSLPeerUnverifiedException("")))
        assertEquals("IOException", McpErrors.detail(IOException()))
        assertEquals("IllegalStateException", McpErrors.detail(IllegalStateException(" \t ")))
        assertEquals("McpException", McpErrors.detail(McpException("")))
        assertEquals("HTTP 500 from the MCP server", McpErrors.detail(McpException("HTTP 500 from the MCP server")))
    }
}
