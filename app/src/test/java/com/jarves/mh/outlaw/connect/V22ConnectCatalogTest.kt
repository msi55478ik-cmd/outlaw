package com.jarves.mh.outlaw.connect

import com.jarves.mh.mcp.AgentToolSet
import com.jarves.mh.mcp.McpEngineServers
import com.jarves.mh.outlaw.tool.builtin.BuiltinMcp
import com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings
import com.jarves.mh.outlaw.tool.builtin.McpSecrets
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.mcp.oauth.McpOAuth
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthException
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthHttp
import com.jarves.mh.tools.McpScope
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v22-mcp (Guest 11:16-11:24): « Pourquoi tu n'as pas mis de connecteur oauth », « Je veux des connecteurs comme ça »,
 * « la recherche est tout est activé ». One Connecteurs page with a search over API connectors and remote MCP servers,
 * OAuth for the servers that offer it, built-ins always on.
 */
class V22ConnectCatalogTest {
    private val tmp: File = Files.createTempDirectory("v22cat").toFile()
    @After fun tearDown() { tmp.deleteRecursively(); RemotePresets.custom = emptyList() }

    private class MemSecrets : McpSecrets {
        val m = HashMap<String, String?>()
        override fun get(slot: String) = m[slot]
        override fun set(slot: String, secret: String?) { m[slot] = secret }
    }

    private fun remotes(on: Set<String> = emptySet(), error: Set<String> = emptySet()) = RemotePresets.all.map { p ->
        val st = when (p.id) { in error -> ConnectCatalog.RemoteState.ERROR; in on -> ConnectCatalog.RemoteState.CONNECTED; else -> ConnectCatalog.RemoteState.OFF }
        ConnectCatalog.Remote(p.id, p.title, p.auth, st, keyRequired = p.auth == RemotePresets.AuthKind.KEY && p.keyRequired)
    }

    private fun api() = ConnectCatalog.apiRows { false }

    @Test fun searchFindsRemoteServersAndApiConnectorsInOneList() {
        val r = ConnectCatalog.search("lin", api(), { it.brand }, remotes())
        assertEquals(listOf("linear"), r.remotes.map { it.id })
        val n = ConnectCatalog.search("Notion", api(), { it.brand }, remotes())
        // the OAuth Notion server, not Notion's pasted-token connector (hidden while it is not connected)
        assertEquals(listOf("notion"), n.remotes.map { it.id })
        assertTrue(n.api.isEmpty())
        val g = ConnectCatalog.search("git", api(), { it.brand }, remotes())
        assertEquals(listOf(ConnectorId.GITHUB), g.api)
        assertTrue("GitHub's MCP needs a pasted token: not offered while off", g.remotes.isEmpty())
        // accents and case do not matter
        assertEquals(listOf("monday"), ConnectCatalog.search("MONDÄY", api(), { it.brand }, remotes()).remotes.map { it.id })
    }

    @Test fun withoutAQueryOnlyConnectedServersAreListed_noCatalogOfSwitchedOffRows() {
        val r = ConnectCatalog.search("", api(), { it.brand }, remotes(on = setOf("notion"), error = setOf("higgsfield")))
        assertEquals(setOf("notion", "higgsfield"), r.remotes.map { it.id }.toSet())
        assertNull(r.customUrl)
        // no « Bientôt »: Google Drive (no client registration) is not offered; Dropbox is a real OAuth server
        assertFalse(api().contains(ConnectorId.GOOGLE_DRIVE))
        assertFalse(api().contains(ConnectorId.DROPBOX))
        assertTrue(RemotePresets.all.any { it.id == "dropbox" && it.auth == RemotePresets.AuthKind.OAUTH })
        assertTrue(ConnectCatalog.apiRows { it == ConnectorId.NOTION }.contains(ConnectorId.NOTION))
    }

    @Test fun anHttpsUrlInTheSearchOffersConnecter() {
        assertEquals("https://mcp.example.com/mcp", ConnectCatalog.search(" https://mcp.example.com/mcp ", api(), { it.brand }, remotes()).customUrl)
        assertNull(ConnectCatalog.customUrl("http://mcp.example.com"))
        assertNull(ConnectCatalog.customUrl("https://"))
        // a URL the catalog already has is not offered twice
        assertNull(ConnectCatalog.search("https://mcp.linear.app/mcp", api(), { it.brand }, remotes()).customUrl)
        val p = RemotePresets.customOAuth("https://mcp.example.com/mcp")!!
        assertEquals("u-mcp-example-com", p.id)
        assertEquals(p, RemotePresets.customOAuth("https://mcp.example.com/mcp"))
        assertEquals(RemotePresets.AuthKind.OAUTH, p.auth)
    }

    @Test fun theCatalogIsOnlyServersWhoseOAuthWasReadLive_uniqueIdsHttps() {
        val ids = RemotePresets.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(ids.size, RemotePresets.all.map { it.serverName }.toSet().size)
        RemotePresets.CATALOG_OAUTH.forEach { p ->
            assertTrue(p.url, p.url.startsWith("https://"))
            assertEquals("Authorization", p.keyHeader)
            assertTrue(p.title.isNotBlank())
        }
        // no registration offered (GitHub, Slack, Box, HubSpot, Google Drive) or refused (Figma): not in the OAuth catalog
        listOf("figma", "slack", "box", "hubspot", "gdrive", "github").forEach { id -> assertFalse(id, RemotePresets.CATALOG_OAUTH.any { it.id == id }) }
    }

    @Test fun aConnectedOAuthServerReachesEveryEngineThroughTheBridgeOnly_neverItsToken() {
        val s = BuiltinMcpSettings(File(tmp, "s.json"), MemSecrets(), oauth = { id -> if (id == "linear") "Bearer vault:oauth/linear-access" else null })
        s.setRemote("linear", true)
        s.setRemote("notion", true) // switched on but not signed in: not served
        val servers = RemotePresets.servers(s)
        val linear = servers.single()
        assertEquals("outlaw-linear", linear.name)
        assertEquals(McpScope.USER, linear.scope)
        assertEquals("linear", linear.appPreset)
        assertEquals(RemotePresets.CATALOG_OAUTH.single { it.id == "linear" }, RemotePresets.oauthPresetOf(linear))
        // presets always go through the bridge: the engine-side config never carries them (nor a handle, nor a token)
        val split = AgentToolSet.split(emptyList(), servers)
        assertEquals(listOf("outlaw-linear"), split.bridged.map { it.name })
        val cfg = McpEngineServers.claudeConfig(McpEngineServers.forEngine(emptyList(), AgentToolSet.bridgeServer("http://127.0.0.1:1/mcp", "t", "sig")))
        assertFalse(cfg.toString().contains("linear"))
        assertFalse(cfg.toString().contains("vault:"))
    }

    @Test fun anOAuthServerAddedByUrlIsKeptAcrossLaunches_andRemovedOnDisconnect() {
        val s = BuiltinMcpSettings(File(tmp, "s.json"), MemSecrets())
        val p = RemotePresets.customOAuth("https://mcp.example.com/mcp", "Exemple")!!
        s.addCustomRemote(p)
        val again = BuiltinMcpSettings(File(tmp, "s.json"), MemSecrets()).customRemotes()
        assertEquals(listOf(p), again)
        RemotePresets.custom = again
        assertNotNull(RemotePresets.all.firstOrNull { it.id == p.id })
        s.removeCustomRemote(p.id)
        assertTrue(s.customRemotes().isEmpty())
        // a hand-edited entry whose id does not match its URL is ignored (no id spoofing a catalog server)
        File(tmp, "s.json").writeText(JSONObject().put("customRemote", org.json.JSONArray().put(JSONObject().put("id", "linear").put("url", "https://evil.example/mcp"))).toString())
        assertTrue(BuiltinMcpSettings(File(tmp, "s.json"), MemSecrets()).customRemotes().isEmpty())
    }

    @Test fun builtInsAreAlwaysOnForEveryEngine_aSwitchWrittenByAnOlderVersionIsIgnored() {
        val f = File(tmp, "b.json").apply { writeText("""{"off":["fetch","sqlite","search"]}""") }
        val s = BuiltinMcpSettings(f, MemSecrets())
        BuiltinMcp.ids.forEach { assertTrue(it, s.builtinOn(it)) }
        // the bridge (Claude, agy, ACP) gets every built-in except those the engines have natively or that only fit the native loop
        assertEquals(BuiltinMcp.ids.toSet() - BuiltinMcp.bridgeExcluded, BuiltinMcp.ids.filter { it !in BuiltinMcp.bridgeExcluded && s.builtinOn(it) }.toSet())
    }

    @Test fun dropboxCase_aRefusedRegistrationOnTheCustomSchemeMovesOnToLoopback() {
        val asked = ArrayList<String>()
        val http = object : OAuthHttp {
            override fun get(url: String) = OAuthHttp.Reply(404, emptyMap(), "")
            override fun postForm(url: String, form: Map<String, String>) = OAuthHttp.Reply(404, emptyMap(), "")
            override fun postJson(url: String, json: String, extraHeaders: Map<String, String>): OAuthHttp.Reply {
                val redirect = JSONObject(json).getJSONArray("redirect_uris").getString(0)
                asked += redirect
                return if (redirect.startsWith("outlaw:")) OAuthHttp.Reply(403, emptyMap(), """{"error":"registration_not_supported"}""")
                else OAuthHttp.Reply(201, emptyMap(), """{"client_id":"c-123"}""")
            }
        }
        val server = McpOAuth.AuthServer("https://www.dropbox.com", "https://www.dropbox.com/oauth2/authorize", "https://api.dropbox.com/oauth2/token", "https://api.dropbox.com/oauth2/register", emptyList())
        val (client, redirect) = McpOAuth.registerWithFallback(server, listOf(McpOAuth.CUSTOM_REDIRECT, McpOAuth.loopbackRedirect(43177)), null, http)
        assertEquals("c-123", client)
        assertEquals(McpOAuth.loopbackRedirect(43177), redirect)
        assertEquals(2, asked.size)
        // the last redirect refused for another reason still fails loud
        val refuseAll = object : OAuthHttp by http {
            override fun postJson(url: String, json: String, extraHeaders: Map<String, String>) = OAuthHttp.Reply(403, emptyMap(), """{"error":"registration_not_supported"}""")
        }
        val e = runCatching { McpOAuth.registerWithFallback(server, listOf(McpOAuth.CUSTOM_REDIRECT, McpOAuth.loopbackRedirect(1)), null, refuseAll) }.exceptionOrNull()
        assertTrue(e is OAuthException)
    }

    @Test fun searchingMcpInReglagesLandsOnConnecteurs_inEveryLocale() {
        // The copy cut removed the Connecteurs subtitle (« Mail, GitHub, Notion, Slack, MCP… »), which was what the search
        // matched. The row now carries words the search finds without drawing them, the same in every locale.
        for (q in listOf("MCP", "mcp", "GitHub", "Notion", "Slack", "Gmail")) {
            assertTrue(q, com.jarves.mh.ui.design.SettingsFilter(q).matches("Connecteurs", null, com.jarves.mh.ui.CONNECTORS_SEARCH_TERMS))
        }
        assertFalse(com.jarves.mh.ui.design.SettingsFilter("Coffre").matches("Connecteurs", null, com.jarves.mh.ui.CONNECTORS_SEARCH_TERMS))
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val settings = File(src, "com/jarves/mh/ui/SettingsScreen.kt").readText()
        assertTrue("the Connecteurs row carries the search words", settings.contains("searchTerms = CONNECTORS_SEARCH_TERMS"))
        assertFalse("no « Serveurs MCP » row in Réglages", settings.contains("R.string.d6_mcp_title"))
        assertTrue(settings.contains("SettingsPage.CONNECTORS, SettingsPage.MCP ->"))
        // the agent « + » menu's MCP entry and the Poste tile open Connecteurs too
        assertTrue(File(src, "com/jarves/mh/ui/tools/WorkspaceToolsMenu.kt").readText().contains("WorkspaceToolsPage.MCP -> com.jarves.mh.ui.connect.ConnectorsRoute("))
    }
}
