package com.jarves.mh.mcp

import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v22-mcp R3 (critic R2 NIT): deleting a project removes its Claude config folder (and its token) under the guest home. */
class V22ClaudeConfigForgetTest {
    @Test fun aDeletedProjectsConfigFolderGoes_anotherProjectsStays() {
        val home = Files.createTempDirectory("v22forget").toFile()
        try {
            val s = listOf(McpServer("outlaw", "outlaw", McpTransport.HTTP, url = "http://127.0.0.1:1/mcp", headers = mapOf("Authorization" to "Bearer t")))
            McpEngineServers.writeClaudeConfig(home, "demo", s)
            McpEngineServers.writeClaudeConfig(home, "other", s)
            File(home, ".outlaw/mcp/claude-demo.json").writeText("{}") // an older flat copy
            val demo = File(home, ".outlaw/mcp/demo")
            assertTrue(File(demo, "claude.json").isFile)
            McpEngineServers.forgetProject(home, "demo")
            assertFalse(demo.exists())
            assertFalse(File(home, ".outlaw/mcp/claude-demo.json").exists())
            assertTrue(File(home, ".outlaw/mcp/other/claude.json").isFile)
            // a slug that sanitises to nothing never removes the whole folder
            McpEngineServers.forgetProject(home, "../..")
            assertTrue(File(home, ".outlaw/mcp/other/claude.json").isFile)
        } finally { home.deleteRecursively() }
    }
}
