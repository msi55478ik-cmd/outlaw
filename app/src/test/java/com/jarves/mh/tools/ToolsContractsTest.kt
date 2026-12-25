package com.jarves.mh.tools

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsContractsTest {
    @Test fun mcpValidationFlagsFieldsPerTransport() {
        val stdio = McpServer(id = "", name = "", transport = McpTransport.STDIO)
        assertEquals(mapOf(McpField.NAME to McpFieldProblem.REQUIRED, McpField.COMMAND to McpFieldProblem.REQUIRED), McpValidation.validate(stdio))
        val http = McpServer(id = "", name = "mon api", transport = McpTransport.HTTP, url = "ftp://x")
        assertEquals(mapOf(McpField.NAME to McpFieldProblem.NAME_FORMAT, McpField.URL to McpFieldProblem.URL_FORMAT), McpValidation.validate(http))
        val ok = McpServer(id = "", name = "github", transport = McpTransport.HTTP, url = "https://api.githubcopilot.com/mcp/")
        assertTrue(McpValidation.validate(ok).isEmpty())
        assertEquals(McpFieldProblem.NAME_TAKEN, McpValidation.validate(ok, setOf("github"))[McpField.NAME])
    }

    @Test fun commandLineSplitsWithQuotes() {
        assertEquals("npx" to listOf("-y", "@modelcontextprotocol/server-filesystem", "/root/projets"),
            McpValidation.splitCommandLine("npx -y @modelcontextprotocol/server-filesystem /root/projets"))
        assertEquals("node" to listOf("serveur mcp.js", ""), McpValidation.splitCommandLine("node 'serveur mcp.js' \"\""))
        assertEquals(mapOf("GITHUB_TOKEN" to "abc=1"), McpValidation.parsePairs("GITHUB_TOKEN=abc=1\n\n", '='))
        assertEquals(null, McpValidation.parsePairs("pas de séparateur", '='))
    }

    @Test fun fakeMcpRoundTrip() = runBlocking {
        val repo = FakeMcpRepository()
        val added = repo.add(McpServer(id = "", name = "fs", transport = McpTransport.STDIO, command = "npx"))
        assertTrue(added is ToolResult.Ok)
        assertTrue(repo.add(McpServer(id = "", name = "fs", transport = McpTransport.STDIO, command = "npx")) is ToolResult.Err)
        repo.setEnabled("fs", false)
        val tested = repo.test("fs")
        assertTrue(tested is McpTestResult.Ok)
        val s = repo.state.value.servers.single()
        assertEquals(false, s.enabled); assertEquals(McpStatus.CONNECTED, s.status); assertEquals(2, s.toolCount)
        repo.remove("fs")
        assertTrue(repo.state.value.servers.isEmpty())
    }

    @Test fun fakeHooksApproveRemembers() = runBlocking {
        val req = ApprovalRequest("a1", "run_command", ApprovalKind.COMMAND, "", "npm install", createdAt = 0)
        val repo = FakeHooksRepository(pending = listOf(req))
        repo.approve("a1", remember = true)
        assertTrue(repo.pendingApprovals.value.isEmpty())
        assertEquals(listOf("npm install"), repo.state.value.alwaysAllowed)
        assertEquals(ApprovalDecision.ALWAYS_ALLOW, repo.answers.single().second)
    }

    @Test fun fakeGitStageCommitPush() = runBlocking {
        val repo = FakeGitRepository(GitStatus(branch = "main", files = listOf(GitFileChange("a.kt", GitFileStatus.MODIFIED, staged = false))))
        assertTrue(repo.commit("x") is ToolResult.Err)
        repo.stage(listOf("a.kt"))
        val c = repo.commit("Corrige le panier")
        assertTrue(c is ToolResult.Ok)
        assertTrue(repo.state.value.status!!.clean)
        assertEquals(1, repo.state.value.status!!.ahead)
        val events = repo.push().toList()
        assertTrue(events.last() is GitSyncEvent.Done)
        repo.syncError = ToolError(ToolErrorKind.AUTH_REQUIRED)
        assertEquals(ToolErrorKind.AUTH_REQUIRED, (repo.pull().toList().last() as GitSyncEvent.Failed).error.kind)
    }
}
