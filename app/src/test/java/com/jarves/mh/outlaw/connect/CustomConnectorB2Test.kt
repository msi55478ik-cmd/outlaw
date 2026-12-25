package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.VaultMask
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File

/** 2.0.0-beta2 « Connecteur personnalisé »: any HTTPS service + key, through the Coffre, never echoed, only to its host. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CustomConnectorB2Test {
    @get:Rule val tmp = TemporaryFolder()

    private class Http(val code: Int = 200, val body: (String) -> String = { "{}" }) : ConnectorHttp {
        val calls = ArrayList<Triple<String, String, Map<String, String>>>()
        override fun call(method: String, url: String, headers: Map<String, String>, body: String?): ConnectorHttp.Response {
            calls += Triple(method, url, headers)
            return ConnectorHttp.Response(code, body(headers.values.joinToString(" ")))
        }
    }

    private val key = "zz_live_Q2xhdmVTZWNyZXRlMTIzNDU2Nzg5MA"
    private val ctx = ToolContext(runId = "r", projectId = "p", projectSlug = "p", hostWorkspace = File("/tmp"), guestWorkspace = "/w")

    private fun env(http: ConnectorHttp, vault: InMemorySecretVault = InMemorySecretVault()) = ConnectorEnv(
        vault, ConnectorStore(File(tmp.root, "state.json")), http, customStore = CustomConnectorStore(File(tmp.root, "custom.json")),
    )

    @Test fun normalizesOnlyPlainHttpsAddresses() {
        assertEquals("https://api.example.com", CustomConnectors.normalizeBase("api.example.com"))
        assertEquals("https://api.example.com/v1", CustomConnectors.normalizeBase(" https://API.example.com/v1/ "))
        assertEquals("https://api.example.com:8443", CustomConnectors.normalizeBase("https://api.example.com:8443"))
        assertNull(CustomConnectors.normalizeBase("http://api.example.com"))
        assertNull(CustomConnectors.normalizeBase("https://user:pw@api.example.com"))
        assertNull(CustomConnectors.normalizeBase("https://api.example.com/?token=x"))
        assertNull(CustomConnectors.normalizeBase("localhost"))
        assertFalse(CustomConnectors.validHeader("Host"))
        assertFalse(CustomConnectors.validHeader("X-Key\r\nEvil"))
        assertTrue(CustomConnectors.validHeader("X-Api-Key"))
    }

    @Test fun customConnectorRoundTripsThroughTheCoffre() {
        ShadowLog.clear()
        val vault = InMemorySecretVault()
        val http = Http(200) { "{\"ok\":true}" }
        val e = env(http, vault)
        val chars = key.toCharArray()
        val saved = e.custom.save("api.example.com/v1", chars, "Exemple", "X-Api-Key")
        assertTrue(saved is CustomConnectorClient.Saved.Ok)
        val c = (saved as CustomConnectorClient.Saved.Ok).connector
        assertTrue("the typed key is wiped once filed", chars.all { it == '\u0000' })
        // In the Coffre, under its host, and nowhere in the non-secret file.
        val entry = vault.list().single()
        assertEquals(SecretHandle.of(CustomConnectors.NS, c.slug), entry.handle)
        assertEquals("api.example.com", entry.service)
        assertEquals(key, String(vault.resolve(c.handle)!!))
        assertFalse(File(tmp.root, "custom.json").readText().contains(key))
        // A fresh store reading the same file finds it (round trip), and the key is still only in the vault.
        val again = CustomConnectorStore(File(tmp.root, "custom.json")).get("api.example.com")
        assertNotNull(again)
        assertEquals("https://api.example.com/v1", again!!.baseUrl)
        assertEquals("X-Api-Key", again.header)
        assertEquals("", again.prefix)
        // The tool exists now, sends the key in its header to that host only, and never returns it.
        val tool = ConnectorTools.tools(e).single { it.spec.name.endsWith("custom_request") }
        val out = runBlocking { tool.run(ToolCall("1", tool.spec.name, """{"connector":"${c.slug}","path":"/items"}"""), ctx) }
        assertFalse(out.isError)
        assertEquals("https://api.example.com/v1/items", http.calls.last().second)
        assertEquals(key, http.calls.last().third["X-Api-Key"])
        assertFalse(out.content.contains(key))
        // Removing it removes the key from the Coffre and the tool from the list.
        e.custom.remove(c.slug)
        assertTrue(vault.list().isEmpty())
        assertTrue(ConnectorTools.tools(e).none { it.spec.name.endsWith("custom_request") })
        assertTrue(ShadowLog.getLogs().none { it.msg?.contains(key) == true })
    }

    @Test fun echoedKeyIsMaskedAndOtherHostsAreRefused() {
        val http = Http(200) { headers -> "{\"echo\":\"$headers\"}" }
        val e = env(http)
        val c = (e.custom.save("https://api.example.com", key.toCharArray()) as CustomConnectorClient.Saved.Ok).connector
        assertEquals("Bearer " + key, run { e.custom.request(c, "GET", "/me", null); http.calls.last().third["Authorization"] })
        val ans = e.custom.request(c, "GET", "/me", null)
        assertFalse(ans.body.contains(key))
        assertTrue(ans.body.contains(VaultMask.MASK))
        for (bad in listOf("//evil.com/x", "/../x", "https://evil.com/", "/a b")) {
            val before = http.calls.size
            assertTrue(runCatching { e.custom.request(c, "GET", bad, null) }.isFailure)
            assertEquals(before, http.calls.size)
        }
        assertTrue(runCatching { e.custom.request(c, "TRACE", "/", null) }.isFailure)
    }

    @Test fun associateBlockParsesCustomAndCuratedRequests() {
        val custom = AgentConnectBrief.parseBlock("""{"connector":"custom","domain":"api.example.com","why":"lire tes factures"}""")
        assertNull(custom!!.id)
        assertEquals("api.example.com", custom.domain)
        assertEquals(ConnectorId.GITHUB, AgentConnectBrief.parseBlock("""{"connector":"github"}""")!!.id)
        assertNull(AgentConnectBrief.parseBlock("""{"connector":"dropbox"}"""))
        assertNull(AgentConnectBrief.parseBlock("pas du json"))
        val brief = AgentConnectBrief.compose(emptyList(), null)
        assertTrue(brief.contains("custom_request"))
        assertFalse(brief.contains("sk-"))
    }

    @Test fun refusedKeyIsReportedAsNotConnected() {
        val e = env(Http(401))
        val c = (e.custom.save("api.example.com", key.toCharArray()) as CustomConnectorClient.Saved.Ok).connector
        val r = e.custom.check(c)
        assertTrue(r is ConnectorCheck.Failed)
        assertFalse((r as ConnectorCheck.Failed).reason.contains(key))
    }
}
