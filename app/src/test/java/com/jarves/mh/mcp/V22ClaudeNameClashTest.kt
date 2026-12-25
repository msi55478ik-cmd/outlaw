package com.jarves.mh.mcp

import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v22-mcp R3 (critic R2 NIT): when a server set up in the app and one the person added to Claude itself share a name, the
 * app's server is the one Claude gets; the person's Claude entry is skipped, and a log line says so.
 */
class V22ClaudeNameClashTest {
    @Test fun theAppsServerWins_theClaudeOneIsSkippedWithALogLine() {
        val app = listOf(
            McpServer("github", "github", McpTransport.HTTP, url = "https://app.example/mcp", scope = McpScope.USER),
            McpServer("files", "files", McpTransport.STDIO, command = "app-files", scope = McpScope.PROJECT),
        )
        val claude = listOf(
            McpServer("github", "github", McpTransport.STDIO, command = "claude-github"),
            McpServer("notes", "notes", McpTransport.STDIO, command = "claude-notes"),
        )
        val log = ArrayList<String>()
        val merged = McpEngineServers.withClaudeServers(app, claude, log::add)
        assertEquals(listOf("github", "files", "notes"), merged.map { it.name })
        assertEquals("https://app.example/mcp", merged.first { it.name == "github" }.url)
        assertEquals(1, log.size)
        assertEquals(true, log.single().contains("github"))
        assertEquals(emptyList<String>(), ArrayList<String>().also { McpEngineServers.withClaudeServers(app, emptyList(), it::add) })
    }
}
