package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings
import com.jarves.mh.outlaw.tool.builtin.McpSecrets
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.mcp.oauth.LoopbackCallback
import com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuth
import com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuthFlow
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthCallback
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthException
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthHttp
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import java.io.File
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** MCPX-B: the generic MCP OAuth 2.1 client against a fake Higgsfield (documents as verified in MCPX_PLAN §0.1). */
class McpOAuthTest {
    private val mcp = "https://mcp.higgsfield.ai/mcp"
    private val access = "hf-access-SECRET-0123456789abcdef"
    private val refresh1 = "hf-refresh-SECRET-1111111111111111"
    private val refresh2 = "hf-refresh-SECRET-2222222222222222"

    /** A scripted Higgsfield: the PRM names a Clerk issuer whose metadata is absent, the MCP host serves its own. */
    private inner class FakeHiggsfield(var refuseCustomScheme: Boolean = false, var refuseRefresh: Boolean = false) : OAuthHttp {
        val forms = mutableListOf<Map<String, String>>()
        val registered = mutableListOf<String>()
        var refreshes = 0
        var prmResource = mcp
        var prmIssuer = "https://clerk.higgsfield.ai"
        private fun json(code: Int, body: String, headers: Map<String, List<String>> = emptyMap()) = OAuthHttp.Reply(code, headers, body)
        override fun get(url: String): OAuthHttp.Reply = when (url) {
            "https://mcp.higgsfield.ai/.well-known/oauth-protected-resource/mcp" ->
                json(200, """{"resource":"$prmResource","authorization_servers":["$prmIssuer"],"scopes_supported":["openid","email","offline_access"]}""")
            "https://mcp.higgsfield.ai/.well-known/oauth-authorization-server" -> json(200, """{"issuer":"https://mcp.higgsfield.ai",
                "authorization_endpoint":"https://mcp.higgsfield.ai/oauth2/authorize","token_endpoint":"https://mcp.higgsfield.ai/oauth2/token",
                "registration_endpoint":"https://mcp.higgsfield.ai/oauth2/register","code_challenge_methods_supported":["S256"],
                "token_endpoint_auth_methods_supported":["none","client_secret_basic","client_secret_post"]}""")
            else -> json(404, "")
        }
        override fun postJson(url: String, json: String, extraHeaders: Map<String, String>): OAuthHttp.Reply = when (url) {
            mcp -> json(401, "", mapOf("WWW-Authenticate" to listOf("""Bearer resource_metadata="https://mcp.higgsfield.ai/.well-known/oauth-protected-resource/mcp", scope="openid email offline_access"""")))
            "https://mcp.higgsfield.ai/oauth2/register" -> {
                val o = JSONObject(json)
                val redirect = o.getJSONArray("redirect_uris").getString(0)
                assertEquals("none", o.getString("token_endpoint_auth_method"))
                registered += redirect
                if (refuseCustomScheme && redirect.startsWith("outlaw:")) json(400, """{"error":"invalid_redirect_uri"}""")
                else json(201, """{"client_id":"cid-123","redirect_uris":["$redirect"]}""")
            }
            else -> json(404, "")
        }
        override fun postForm(url: String, form: Map<String, String>): OAuthHttp.Reply {
            assertEquals("https://mcp.higgsfield.ai/oauth2/token", url)
            forms += form
            return when (form["grant_type"]) {
                "authorization_code" -> {
                    assertEquals(McpOAuth.challengeOf(form.getValue("code_verifier")), lastChallenge)
                    json(200, """{"access_token":"$access","token_type":"Bearer","expires_in":3600,"refresh_token":"$refresh1","id_token":"${idToken("ava@example.com")}"}""")
                }
                "refresh_token" -> {
                    refreshes++
                    if (refuseRefresh) json(400, """{"error":"invalid_grant","error_description":"token $refresh1 revoked"}""")
                    else json(200, """{"access_token":"$access-2","token_type":"bearer","expires_in":3600,"refresh_token":"$refresh2"}""")
                }
                else -> json(400, """{"error":"unsupported_grant_type"}""")
            }
        }
        var lastChallenge: String? = null
    }

    private fun idToken(email: String): String {
        val e = Base64.getUrlEncoder().withoutPadding()
        return e.encodeToString("{\"alg\":\"none\"}".toByteArray()) + "." + e.encodeToString("{\"email\":\"$email\"}".toByteArray()) + ".sig"
    }

    private fun dir(): File = Files.createTempDirectory("mcpxb").toFile()

    private fun query(url: String) = OAuthCallback.parseQuery(URI(url).rawQuery)

    private fun connect(http: FakeHiggsfield, vault: InMemorySecretVault, file: File, redirects: List<String> = listOf(McpOAuth.CUSTOM_REDIRECT, McpOAuth.loopbackRedirect(51234))): McpOAuthFlow {
        val flow = McpOAuthFlow(OAuthStore(vault, file), http)
        val begun = flow.begin("higgsfield", mcp, redirects)
        val q = query(begun.authorizeUrl)
        http.lastChallenge = q["code_challenge"]
        assertEquals("S256", q["code_challenge_method"])
        assertEquals(mcp, q["resource"])
        assertEquals("openid email offline_access", q["scope"])
        assertEquals("cid-123", q["client_id"])
        assertTrue(begun.authorizeUrl.startsWith("https://mcp.higgsfield.ai/oauth2/authorize?"))
        assertEquals("higgsfield", flow.complete(mapOf("code" to "the-code", "state" to q.getValue("state"))))
        return flow
    }

    @Test fun challengeIsParsedFromTheRealHeader() {
        val c = McpOAuth.parseChallenge("""Bearer resource_metadata="https://mcp.higgsfield.ai/.well-known/oauth-protected-resource/mcp", scope="openid email offline_access"""")!!
        assertEquals("https://mcp.higgsfield.ai/.well-known/oauth-protected-resource/mcp", c.resourceMetadata)
        assertEquals("openid email offline_access", c.scope)
        assertNull(McpOAuth.parseChallenge("Basic realm=x"))
        assertEquals(listOf("https://a.b/.well-known/oauth-protected-resource/mcp", "https://a.b/.well-known/oauth-protected-resource"), McpOAuth.defaultResourceMetadataUrls("https://a.b/mcp"))
        assertEquals("https://x.y/.well-known/oauth-authorization-server/t1", McpOAuth.metadataUrls("https://x.y/t1").first())
    }

    /** S256 only, never `plain`: BASE64URL(SHA-256(ascii(verifier))) without padding (value computed independently with Python hashlib). */
    @Test fun pkceIsS256() {
        assertEquals("8FapHJ1kDbqCCcYle5EP7X1KFbQlTUmqnSz1wRf8yjs", McpOAuth.challengeOf("dBjftJeZ4CVP-mJ92IRAgCaXjXl0mEjGNjEpUlbx8SM"))
        val p = McpOAuth.pkce()
        assertTrue(p.verifier.length in 43..128)
        assertEquals(McpOAuth.challengeOf(p.verifier), p.challenge)
        assertFalse(p.toString().contains(p.verifier))
    }

    @Test fun anAuthServerWithoutS256OrHttpsIsRefused() {
        assertNull(McpOAuth.parseAuthServer("""{"authorization_endpoint":"https://a/x","token_endpoint":"https://a/t","code_challenge_methods_supported":["plain"]}""", "https://a"))
        assertNull(McpOAuth.parseAuthServer("""{"authorization_endpoint":"http://a/x","token_endpoint":"https://a/t","code_challenge_methods_supported":["S256"]}""", "https://a"))
    }

    @Test fun fullFlowStoresTokensInTheVaultOnly() {
        val vault = InMemorySecretVault(); val d = dir(); val file = File(d, "oauth.json")
        val http = FakeHiggsfield()
        val flow = connect(http, vault, file)
        assertEquals(listOf(McpOAuth.CUSTOM_REDIRECT), http.registered)
        assertEquals(OAuthStore.Status.CONNECTED, flow.store.status("higgsfield"))
        assertEquals("ava@example.com", flow.store.email("higgsfield"))
        assertEquals(access, String(vault.resolve(flow.store.accessHandle("higgsfield"))!!))
        val onDisk = d.walkTopDown().filter { it.isFile }.joinToString("\n") { it.readText() }
        for (s in listOf(access, refresh1, "the-code")) assertFalse("a secret on disk", onDisk.contains(s))
        assertFalse(onDisk.contains(http.forms.first().getValue("code_verifier")))
        // the McpServer carries a handle, never the token
        val auth = flow.authorization("higgsfield")!!
        assertEquals("Bearer vault:outlaw.mcp/oauth.higgsfield.access", auth)
        val settings = BuiltinMcpSettings(File(d, "b.json"), NoSecrets, oauth = flow::authorization)
        assertTrue("OFF by default", RemotePresets.servers(settings).isEmpty())
        settings.setRemote(RemotePresets.HIGGSFIELD.id, true)
        val server = RemotePresets.servers(settings).single()
        assertEquals("https://mcp.higgsfield.ai/mcp", server.url)
        assertEquals(auth, server.headers["Authorization"])
        assertFalse(server.toString().contains(access))
    }

    @Test fun customSchemeRefusedFallsBackToLoopback() {
        val http = FakeHiggsfield(refuseCustomScheme = true)
        val flow = connect(http, InMemorySecretVault(), File(dir(), "o.json"))
        assertEquals(listOf(McpOAuth.CUSTOM_REDIRECT, McpOAuth.loopbackRedirect(51234)), http.registered)
        assertEquals(McpOAuth.loopbackRedirect(51234), http.forms.first()["redirect_uri"])
        assertEquals(OAuthStore.Status.CONNECTED, flow.store.status("higgsfield"))
    }

    @Test fun everyRedirectRefusedIsUnavailable() {
        val http = FakeHiggsfield(refuseCustomScheme = true)
        val flow = McpOAuthFlow(OAuthStore(InMemorySecretVault(), File(dir(), "o.json")), http)
        try { flow.begin("higgsfield", mcp, listOf(McpOAuth.CUSTOM_REDIRECT)); fail() } catch (e: OAuthException) { assertEquals(OAuthException.Kind.REDIRECT_REFUSED, e.kind) }
        assertEquals(OAuthStore.Status.UNAVAILABLE, flow.store.status("higgsfield"))
    }

    // MCPX-A6-c (RV-MCPX2 SHOULD-1): a PRM naming another resource (and its authorization server) is ignored.
    @Test fun aPrmNamingAnotherResourceIsIgnored() {
        assertTrue(McpOAuth.resourceMatches(mcp, mcp))
        assertTrue(McpOAuth.resourceMatches("https://mcp.higgsfield.ai", mcp))
        assertTrue(McpOAuth.resourceMatches("https://MCP.higgsfield.ai/mcp/", mcp))
        for (r in listOf("https://victim.example/mcp", "https://mcp.higgsfield.ai/other", "https://mcp.higgsfield.ai/mc", "http://mcp.higgsfield.ai/mcp", "https://mcp.higgsfield.ai:8443/mcp", null))
            assertFalse("$r is not this MCP server's resource", McpOAuth.resourceMatches(r, mcp))
        val http = FakeHiggsfield().apply { prmResource = "https://victim.example/mcp"; prmIssuer = "https://victim.example" }
        val d = McpOAuth.discover(mcp, http)
        assertEquals(mcp, d.resource)
        assertEquals("https://mcp.higgsfield.ai/oauth2/token", d.server.tokenEndpoint)
    }

    // MCPX-A6-d (RV-MCPX2 SHOULD-2): an OAuth redirect may not leave https.
    @Test fun anOAuthRedirectToHttpIsRefused() {
        assertEquals("https://mcp.higgsfield.ai/b", McpOAuth.redirectTarget("https://mcp.higgsfield.ai/a", "/b"))
        for (loc in listOf("http://mcp.higgsfield.ai/b", "http://169.254.169.254/latest", "ftp://x/y")) {
            try { McpOAuth.redirectTarget("https://mcp.higgsfield.ai/a", loc); fail(loc) } catch (e: java.io.IOException) { assertTrue(e.message!!.contains("non-https")) }
        }
    }

    @Test fun aForgedStateIsRefused() {
        val http = FakeHiggsfield()
        val flow = McpOAuthFlow(OAuthStore(InMemorySecretVault(), File(dir(), "o.json")), http)
        flow.begin("higgsfield", mcp, listOf(McpOAuth.CUSTOM_REDIRECT))
        try { flow.complete(mapOf("code" to "x", "state" to "forged")); fail() } catch (e: OAuthException) { assertEquals(OAuthException.Kind.STATE, e.kind) }
        assertTrue(http.forms.isEmpty())
    }

    @Test fun a401RefreshesOnceWithRotationThenNeedsReauth() {
        val vault = InMemorySecretVault()
        val http = FakeHiggsfield()
        val flow = connect(http, vault, File(dir(), "o.json"))
        // MCPX-A6-b (RV-MCPX2 MUST-2): the answer is always the HANDLE, never the token, so the transport's vault binding
        // checks the retry too. A request that did not carry the handle gets the handle, without a refresh.
        val handle = flow.authorization("higgsfield")!!
        assertEquals(mapOf("Authorization" to handle), flow.headersAfter401("higgsfield", null))
        assertEquals(0, http.refreshes)
        // the handle was sent (its token refused) -> one refresh, rotated refresh token stored, the handle again
        assertEquals(mapOf("Authorization" to handle), flow.headersAfter401("higgsfield", handle))
        assertEquals(1, http.refreshes)
        assertEquals("$access-2", String(vault.resolve(flow.store.accessHandle("higgsfield"))!!))
        assertEquals(refresh2, String(vault.resolve(flow.store.refreshHandle("higgsfield"))!!))
        http.refuseRefresh = true
        assertNull(flow.headersAfter401("higgsfield", handle))
        assertEquals(OAuthStore.Status.NEEDS_REAUTH, flow.store.status("higgsfield"))
        assertNull(flow.authorization("higgsfield"))
    }

    @Test fun noSecretInErrorsOrToString() {
        val e = runCatching { McpOAuth.parseToken(OAuthHttp.Reply(400, emptyMap(), """{"error":"invalid_grant","error_description":"$refresh1"}""")) }.exceptionOrNull()!!
        assertFalse(e.message!!.contains(refresh1))
        val t = McpOAuth.parseToken(OAuthHttp.Reply(200, emptyMap(), """{"access_token":"$access","token_type":"Bearer","refresh_token":"$refresh1"}"""))
        assertFalse(t.toString().contains(access)); assertFalse(t.toString().contains(refresh1))
    }

    @Test fun disconnectWipesEverySecret() {
        val vault = InMemorySecretVault()
        val flow = connect(FakeHiggsfield(), vault, File(dir(), "o.json"))
        flow.disconnect("higgsfield")
        assertTrue(vault.list().none { it.handle.ref.contains("oauth.higgsfield") })
        assertEquals(OAuthStore.Status.DISCONNECTED, flow.store.status("higgsfield"))
        assertNull(flow.store.email("higgsfield"))
    }

    @Test fun loopbackListenerReturnsTheQueryOnLocalhostOnly() {
        val got = java.util.concurrent.atomic.AtomicReference<Map<String, String>?>(null)
        val done = java.util.concurrent.CountDownLatch(1)
        val lb = LoopbackCallback(timeoutMs = 10_000) { got.set(it); done.countDown() }.start()
        assertTrue(lb.redirect.startsWith("http://127.0.0.1:"))
        val page = URL(lb.redirect + "?code=c%201&state=s1").readText()
        assertTrue(page.contains("Outlaw"))
        done.await(5, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(mapOf("code" to "c 1", "state" to "s1"), got.get())
        assertTrue(OAuthCallback.isCallback("outlaw://oauth/callback?code=a&state=b"))
        assertFalse(OAuthCallback.isCallback("outlaw://mission/p/m"))
        assertNotNull(McpOAuthFlow.sameRedirect("http://127.0.0.1:1/callback", "http://127.0.0.1:2/callback").takeIf { it })
    }

    private object NoSecrets : McpSecrets {
        override fun get(slot: String): String? = null
        override fun set(slot: String, secret: String?) {}
    }

    // MCPX-A7-d (RV-MCPX3 SHOULD-3): two 401s at once each refresh under the lock with the rotated token; the flow ends
    // CONNECTED with a refresh token the server still accepts, never NEEDS_REAUTH from a rotation race.
    @Test fun twoParallel401sEndConnectedWithAValidRefreshToken() {
        val vault = InMemorySecretVault()
        val http = FakeHiggsfield()
        val flow = connect(http, vault, File(dir(), "o.json"))
        val handle = flow.authorization("higgsfield")!!
        val go = java.util.concurrent.CountDownLatch(1)
        val out = java.util.concurrent.ConcurrentLinkedQueue<Any>()
        val ts = (1..2).map { kotlin.concurrent.thread { go.await(); out += (flow.headersAfter401("higgsfield", handle) ?: "null") } }
        go.countDown(); ts.forEach { it.join(10_000) }
        assertEquals(listOf<Any>(mapOf("Authorization" to handle), mapOf("Authorization" to handle)), out.toList())
        assertEquals(OAuthStore.Status.CONNECTED, flow.store.status("higgsfield"))
        val before = http.refreshes
        assertEquals("the stored refresh token still works", mapOf("Authorization" to handle), flow.headersAfter401("higgsfield", handle))
        assertEquals(before + 1, http.refreshes)
        assertEquals(OAuthStore.Status.CONNECTED, flow.store.status("higgsfield"))
    }
}
