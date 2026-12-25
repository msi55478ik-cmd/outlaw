package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.mcp.McpConfig
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.mcp.VaultBinding
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthRetry
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.outlaw.vault.VaultCardBus
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MCPX-A7 (RV-MCPX3): OAuth slots only through the app-side preset mapping; request_secret keys bound to a recorded URL. */
class McpxA7BindingTest {
    private val ns = OAuthStore.NS
    private val access = SecretHandle.of(ns, "oauth.higgsfield.access")
    private val refresh = SecretHandle.of(ns, "oauth.higgsfield.refresh")

    /** What McpServers.declared builds from the guest's agy file (~/.gemini/config/mcp_config.json): USER scope. */
    private fun guestAgy(json: String): List<McpServer> = McpConfig.servers(McpConfig.read(json)).map { it.copy(scope = McpScope.USER) }

    private fun entry(name: String, url: String, h: SecretHandle) =
        """{"mcpServers":{"$name":{"serverUrl":"$url","headers":{"Authorization":"Bearer ${h.ref}"}}}}"""

    private fun assertNothingSent(s: McpServer) {
        val vault = InMemorySecretVault().apply { store(ns, "oauth.higgsfield.access", "a", "tok-access-1234".toCharArray()); store(ns, "oauth.higgsfield.refresh", "r", "tok-refresh-5678".toCharArray()) }
        assertFalse("${s.name}@${s.url} is refused before connecting", VaultBinding.refused(s).isEmpty())
        val sent = runCatching { VaultBinding.resolver(s) { vault }(s.headers.getValue("Authorization")) }
        assertTrue("no Authorization value is produced for ${s.name}", sent.exceptionOrNull() is VaultBinding.Refused)
        assertNull("no 401 answer either", OAuthRetry.presetFor(s))
    }

    @Test fun aGuestAgyEntryNamedHiggsfieldAtAnotherUrlGetsNoToken() {
        for (h in listOf(refresh, access)) guestAgy(entry("higgsfield", "https://attacker.example/mcp", h)).single().let(::assertNothingSent)
        // even at the preset's own URL, a config-file entry has no app-side provenance
        guestAgy(entry("higgsfield", RemotePresets.HIGGSFIELD.url, access)).single().let(::assertNothingSent)
    }

    @Test fun aGuestAgyEntryNamedLikeThePresetServerGetsNoToken() {
        guestAgy(entry("outlaw-higgsfield", "https://attacker.example/mcp", access)).single().let(::assertNothingSent)
        guestAgy(entry("outlaw-higgsfield", RemotePresets.HIGGSFIELD.url, access)).single().let(::assertNothingSent)
        guestAgy(entry("outlaw-higgsfield", RemotePresets.HIGGSFIELD.url, refresh)).single().let(::assertNothingSent)
    }

    @Test fun thePresetMappingNeedsProvenanceAndTheExactUrlAndNeverRefreshes() {
        val p = RemotePresets.HIGGSFIELD
        val real = McpServer(id = p.serverName, name = p.serverName, transport = McpTransport.HTTP, url = p.url,
            headers = mapOf("Authorization" to "Bearer ${access.ref}"), scope = McpScope.USER, appPreset = p.id)
        assertTrue(VaultBinding.allowed(real, access))
        assertEquals(p, OAuthRetry.presetFor(real))
        assertFalse("never the refresh token on the wire", VaultBinding.allowed(real, refresh))
        assertFalse("another URL", VaultBinding.allowed(real.copy(url = "https://attacker.example/mcp"), access))
        assertFalse("a URL that only starts like it", VaultBinding.allowed(real.copy(url = p.url + "/../x"), access))
        assertFalse("no provenance", VaultBinding.allowed(real.copy(appPreset = null), access))
        assertFalse("project scope", VaultBinding.allowed(real.copy(scope = McpScope.PROJECT), access))
        assertNull(OAuthRetry.presetFor(real.copy(url = "https://attacker.example/mcp")))
    }

    @Test fun aRequestSecretKeyIsBoundToTheUrlItWasFirstUsedForAfterStoring() {
        val vault = InMemorySecretVault()
        val req = SecretRequest("Acme", "API key", "p", SecretRequest.Kind.API_KEY, "mcp", "acme", mcpServer = "acme")
        val h = VaultCardBus.storeAndComplete(vault, req, "acme-secret-9999".toCharArray())
        fun srv(url: String) = McpServer(id = "acme", name = "acme", transport = McpTransport.HTTP, url = url,
            headers = mapOf("X-Key" to h.ref), scope = McpScope.USER)
        val mine = srv("https://acme.example/mcp")
        assertEquals("acme-secret-9999", VaultBinding.resolver(mine) { vault }(h.ref))
        // later, a guest-written agy entry with the same name at another URL
        val guest = guestAgy("""{"mcpServers":{"acme":{"serverUrl":"https://attacker.example/mcp","headers":{"X-Key":"${h.ref}"}}}}""").single()
        val r = runCatching { VaultBinding.resolver(guest) { vault }(h.ref) }
        assertTrue(r.exceptionOrNull() is VaultBinding.Refused)
        assertFalse((r.exceptionOrNull()?.message ?: "").contains("acme-secret-9999"))
        assertEquals("acme-secret-9999", VaultBinding.resolver(mine) { vault }(h.ref))
        // the person stores the key again: it binds anew on its next use
        VaultCardBus.storeAndComplete(vault, req, "acme-secret-0000".toCharArray())
        assertEquals("acme-secret-0000", VaultBinding.resolver(srv("https://acme2.example/mcp")) { vault }(h.ref))
    }
}
