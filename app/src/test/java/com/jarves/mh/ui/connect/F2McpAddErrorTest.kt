package com.jarves.mh.ui.connect

import com.jarves.mh.outlaw.tool.builtin.RequestSecretTool
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.tools.FakeMcpRepository
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F2 / audit B #14 (P1): adding an MCP server from « Ajouter une URL » failed with just the server's name, and a server
 * whose first test failed stayed added in error. Now the real reason shows, and a failed first test leaves nothing
 * behind (the server and its key are taken back).
 */
class F2McpAddErrorTest {
    private fun server(name: String) = McpServer(id = name, name = name, transport = McpTransport.HTTP, url = "https://mcp.example.com/mcp", scope = McpScope.USER)
    private val text: (Int) -> String = { res -> "sentence#$res" }

    @Test fun aRefusedAddSaysWhyNotTheName() = runBlocking {
        val repo = FakeMcpRepository(listOf(server("ctx")))
        var dropped = 0
        val m = addMcpChecked(repo, server("ctx"), text) { dropped++ }
        assertFalse(m.ok)
        assertTrue("the sentence of the error kind: ${m.text}", m.text.startsWith("sentence#" + com.jarves.mh.ui.tools.toolErrorRes(ToolErrorKind.INVALID_INPUT)))
        assertTrue("and its detail (the field), not only the name: ${m.text}", m.text.length > "ctx".length && m.text != "ctx" && m.text.contains(" — "))
        assertEquals("the key this call filed is dropped (the route never files one for a taken name)", 1, dropped)
    }

    /** Critic M1: a taken name is refused before the Coffre is touched (the existing server keeps its key). */
    @Test fun aTakenNameIsSeenBeforeAnyKeyIsFiled() {
        val repo = FakeMcpRepository(listOf(server("ctx")))
        assertTrue(mcpNameTaken(repo, "ctx"))
        assertTrue("whatever the case", mcpNameTaken(repo, " CTX "))
        assertFalse(mcpNameTaken(repo, "docs"))
    }

    /** A server « Mon_serveur » listed with its key in the Coffre, as the route files it. */
    private suspend fun listedWithKey(name: String, value: String): Pair<FakeMcpRepository, InMemorySecretVault> {
        val repo = FakeMcpRepository()
        val vault = InMemorySecretVault()
        val m = addMcpFiled(repo, vault, name, "https://first.example.com/mcp", "Authorization", "Bearer ", value.toCharArray(), text)
        assertTrue("the first server is added: ${m.text}", m.ok)
        return repo to vault
    }

    private fun InMemorySecretVault.value(slot: String): String? = resolve(SecretHandle.of("mcp", slot))?.let { String(it) }

    /** Critic R2 MUST-1: a name that files under the same slot is refused too, and the first server's key is untouched. */
    @Test fun aNameOnTheSameSlotNeverOverwritesTheListedServersKey() = runBlocking {
        val (repo, vault) = listedWithKey("Mon_serveur", "sk-first-0001")
        val slot = RequestSecretTool.slotFor("Mon_serveur")
        // Server names are [A-Za-z0-9][A-Za-z0-9_.-]* (McpValidation): the twins differ by case or by « _ . - ».
        for (other in listOf("mon-serveur", "MON.SERVEUR", "  mon_serveur  ")) {
            val m = addMcpFiled(repo, vault, other, "https://second.example.com/mcp", "Authorization", "Bearer ", "sk-second-0002".toCharArray(), text)
            assertFalse("« $other » is refused", m.ok)
            assertEquals("sentence#" + com.jarves.mh.R.string.d6_mcp_name_taken, m.text)
            assertEquals("the first server's key is unchanged after « $other »", "sk-first-0001", vault.value(slot))
        }
        assertEquals(listOf("Mon_serveur"), repo.state.value.servers.map { it.name })
    }

    @Test fun twoLongNamesThatShareTheirFirst40CharactersShareASlotSoTheSecondIsRefused() = runBlocking {
        val stem = "serveur-de-documentation-interne-equipe-" // 40 characters
        val (repo, vault) = listedWithKey(stem + "nord", "sk-north-0001")
        val m = addMcpFiled(repo, vault, stem + "sud", "https://second.example.com/mcp", "Authorization", "Bearer ", "sk-south-0002".toCharArray(), text)
        assertFalse(m.ok)
        assertEquals("sk-north-0001", vault.value(RequestSecretTool.slotFor(stem + "nord")))
    }

    @Test fun aDifferentNameGetsItsOwnSlotAndBothKeysStay() = runBlocking {
        val (repo, vault) = listedWithKey("Mon_serveur", "sk-first-0001")
        val m = addMcpFiled(repo, vault, "Docs", "https://docs.example.com/mcp", "Authorization", "Bearer ", "sk-docs-0003".toCharArray(), text)
        assertTrue(m.text, m.ok)
        assertEquals("sk-first-0001", vault.value(RequestSecretTool.slotFor("Mon_serveur")))
        assertEquals("sk-docs-0003", vault.value(RequestSecretTool.slotFor("Docs")))
        val docs = repo.state.value.servers.single { it.name == "Docs" }
        assertEquals("the header carries the handle, never the value", "Bearer vault:mcp/docs", docs.headers["Authorization"])
    }

    @Test fun aFailedFirstTestTakesBackTheKeyThisAddFiledButNotAKeyAlreadyThere() = runBlocking {
        val repo = FakeMcpRepository(testOutcome = { McpTestResult.Failed(ToolError(ToolErrorKind.AUTH_REQUIRED, "HTTP 401")) })
        val vault = InMemorySecretVault()
        val m = addMcpFiled(repo, vault, "linear", "https://mcp.linear.app/mcp", "Authorization", "Bearer ", "sk-lin-0004".toCharArray(), text)
        assertFalse(m.ok)
        assertFalse("the key it filed is gone", vault.exists(SecretHandle.of("mcp", "linear")))
        vault.store("mcp", "notion", "notion", "sk-kept-0005".toCharArray())
        addMcpFiled(repo, vault, "notion", "https://mcp.notion.com/mcp", "Authorization", "Bearer ", "sk-new-0006".toCharArray(), text)
        assertTrue("a slot that was already filed is not dropped", vault.exists(SecretHandle.of("mcp", "notion")))
        assertEquals("nor overwritten", "sk-kept-0005", vault.value("notion"))
    }

    /**
     * Critic R2 MUST-1 (second half): a slot already filed that no listed server owns (a key request_secret filed for an
     * MCP server, a server of the other engine's list) is refused too: its key is never overwritten nor unbound.
     */
    @Test fun aSlotFiledByNoListedServerIsNeverOverwritten() = runBlocking {
        val repo = FakeMcpRepository()
        val vault = InMemorySecretVault()
        vault.store("mcp", "mon-serveur", "mon-serveur", "sk-other-0007".toCharArray(), "other.example.com")
        val m = addMcpFiled(repo, vault, "Mon_serveur", "https://second.example.com/mcp", "Authorization", "Bearer ", "sk-second-0008".toCharArray(), text)
        assertFalse("refused: ${m.text}", m.ok)
        assertEquals("sentence#" + com.jarves.mh.R.string.d6_mcp_name_taken, m.text)
        assertEquals("the key already there is unchanged", "sk-other-0007", vault.value("mon-serveur"))
        assertTrue("nothing was added", repo.state.value.servers.isEmpty())
    }

    /** Critic R3 SHOULD-1: removing a server keeps a same-slot key it doesn't use (the other engine's twin, request_secret's). */
    @Test fun removingAServerKeepsASameSlotKeyItDoesNotUse() = runBlocking {
        val repo = FakeMcpRepository()
        val vault = InMemorySecretVault()
        vault.store("mcp", "mon-serveur", "Mon-Serveur", "sk-other-0009".toCharArray(), "other.example.com")
        val m = addMcpFiled(repo, vault, "mon_serveur", "https://second.example.com/mcp", "Authorization", "Bearer ", null, text)
        assertTrue(m.text, m.ok)
        removeMcpFiled(repo, vault, "mon_serveur")
        assertTrue("the server is gone", repo.state.value.servers.isEmpty())
        assertEquals("the key it never used stays", "sk-other-0009", vault.value("mon-serveur"))
    }

    @Test fun removingAServerDropsTheKeyItsOwnHeaderCarries() = runBlocking {
        val (repo, vault) = listedWithKey("Docs", "sk-docs-0010")
        removeMcpFiled(repo, vault, "Docs")
        assertTrue(repo.state.value.servers.isEmpty())
        assertFalse("its own key is dropped", vault.exists(SecretHandle.of("mcp", "docs")))
    }

    @Test fun aFailedFirstTestTakesTheServerBackWithTheRealReason() = runBlocking {
        val repo = FakeMcpRepository(testOutcome = { McpTestResult.Failed(ToolError(ToolErrorKind.AUTH_REQUIRED, "HTTP 401 Unauthorized")) })
        var dropped = 0
        val m = addMcpChecked(repo, server("linear"), text) { dropped++ }
        assertFalse(m.ok)
        assertTrue(m.text, m.text.contains("HTTP 401 Unauthorized") && m.text.startsWith("sentence#" + com.jarves.mh.ui.tools.toolErrorRes(ToolErrorKind.AUTH_REQUIRED)))
        assertTrue("nothing half-added", repo.state.value.servers.isEmpty())
        assertEquals(1, dropped)
    }

    @Test fun aWorkingServerStaysWithItsToolCount() = runBlocking {
        val repo = FakeMcpRepository()
        var dropped = 0
        val m = addMcpChecked(repo, server("docs"), text) { dropped++ }
        assertTrue(m.ok)
        assertEquals("2", m.text)
        assertEquals(listOf("docs"), repo.state.value.servers.map { it.name })
        assertEquals(0, dropped)
    }
}
