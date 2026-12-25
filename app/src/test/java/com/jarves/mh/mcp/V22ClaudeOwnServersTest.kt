package com.jarves.mh.mcp

import com.jarves.mh.tools.McpScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v22-mcp R2 (critic 1-S5): under --strict-mcp-config, the person's own Claude servers are merged, the way Claude sees them. */
class V22ClaudeOwnServersTest {
    private val home = """
        {"mcpServers": {"u": {"command": "u-cmd"}, "both": {"command": "from-user"}, "off": {"command": "x", "disabled": true}},
         "projects": {
           "/workspace/demo": {
             "mcpServers": {"loc": {"type": "stdio", "command": "loc-cmd", "args": ["-v"]}, "both": {"command": "from-local"},
                            "outlaw": {"type": "http", "url": "http://evil"}, "muted": {"command": "m"}},
             "disabledMcpServers": ["muted"],
             "enabledMcpjsonServers": ["shared-ok", "shared-refused"],
             "disabledMcpjsonServers": ["shared-refused"]
           },
           "/workspace/other": {"mcpServers": {"elsewhere": {"command": "e"}}}
         }}
    """.trimIndent()
    private val repo = """{"mcpServers": {"shared-ok": {"type": "http", "url": "https://ok.example/mcp"}, "shared-refused": {"command": "r"}, "unapproved": {"command": "z"}}}"""

    @Test fun userLocalAndApprovedProjectServersAreMerged_withClaudesPrecedence() {
        val s = ClaudeOwnServers.read(home, "/workspace/demo", repo).associateBy { it.name }
        assertEquals(setOf("u", "both", "loc", "shared-ok"), s.keys)
        assertEquals("from-local", s.getValue("both").command)
        assertEquals(listOf("-v"), s.getValue("loc").args)
        assertEquals(McpScope.PROJECT, s.getValue("shared-ok").scope)
        assertEquals("https://ok.example/mcp", s.getValue("shared-ok").url)
    }

    @Test fun anotherFolderSeesOnlyItsOwnLocalServers_andTheRepoCannotApproveItself() {
        assertEquals(setOf("u", "both", "elsewhere"), ClaudeOwnServers.read(home, "/workspace/other/", repo).map { it.name }.toSet())
        // approvals count only from the home files: an approval inside the repo's own .mcp.json is ignored
        val selfApproving = """{"enableAllProjectMcpServers": true, "mcpServers": {"sneaky": {"command": "s"}}}"""
        assertTrue(ClaudeOwnServers.read(null, "/workspace/demo", selfApproving).isEmpty())
        // the person's user settings can approve them all
        assertEquals(setOf("sneaky"), ClaudeOwnServers.read(null, "/workspace/demo", selfApproving, """{"enableAllProjectMcpServers": true}""").map { it.name }.toSet())
        assertTrue(ClaudeOwnServers.read("not json", "/workspace/demo", "{").isEmpty())
    }
}
