package com.jarves.mh.mcp

import org.junit.Assert.assertEquals
import org.junit.Test

/** v22-mcp R3 (critic R2 S-2): a Claude server declared `"type": "sse"` is written back to Claude as sse, not http. */
class V22ClaudeSseTest {
    private val home = """
        {"mcpServers": {
          "old-sse": {"type": "sse", "url": "https://sse.example/sse", "headers": {"X-Key": "k"}},
          "streamable": {"type": "http", "url": "https://http.example/mcp"},
          "local": {"type": "stdio", "command": "srv"}
        },
         "projects": {"/workspace/demo": {"mcpServers": {"proj-sse": {"type": "sse", "url": "https://p.example/sse"}}}}}
    """.trimIndent()

    private fun types(): Map<String, String> {
        val servers = ClaudeOwnServers.read(home, "/workspace/demo")
        val all = McpEngineServers.claudeConfig(servers).getJSONObject("mcpServers")
        return all.keys().asSequence().associateWith { all.getJSONObject(it).getString("type") }
    }

    @Test fun sseServersStaySse_httpStaysHttp_stdioStaysStdio() {
        assertEquals(
            mapOf("old-sse" to "sse", "streamable" to "http", "local" to "stdio", "proj-sse" to "sse"),
            types(),
        )
        val all = McpEngineServers.claudeConfig(ClaudeOwnServers.read(home, null)).getJSONObject("mcpServers")
        assertEquals("https://sse.example/sse", all.getJSONObject("old-sse").getString("url"))
        assertEquals("k", all.getJSONObject("old-sse").getJSONObject("headers").getString("X-Key"))
    }

    @Test fun anAgyStyleUrlEntryWithNoTypeIsHttp() {
        val s = McpConfig.servers(McpConfig.read("""{"mcpServers": {"a": {"serverUrl": "https://a.example/mcp"}}}"""))
        assertEquals("http", McpEngineServers.claudeConfig(s).getJSONObject("mcpServers").getJSONObject("a").getString("type"))
    }
}
