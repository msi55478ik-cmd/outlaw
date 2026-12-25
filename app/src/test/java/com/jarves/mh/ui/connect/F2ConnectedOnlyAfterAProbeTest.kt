package com.jarves.mh.ui.connect

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.mcp.McpStartFailures
import com.jarves.mh.outlaw.connect.ConnectCatalog
import com.jarves.mh.outlaw.connect.ConnectorEnv
import com.jarves.mh.outlaw.connect.ConnectorHttp
import com.jarves.mh.outlaw.connect.ConnectorStore
import com.jarves.mh.outlaw.connect.CustomConnectorStore
import com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings
import com.jarves.mh.outlaw.tool.builtin.McpSecrets
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 / audit B #11-12 (P1): « Connecté » only after a real probe. A custom connector said it whatever its last test
 * gave; a key/keyless remote said it as soon as its switch was on. Now a custom connector is « Connecté » once a test
 * reached the service (« Clé enregistrée » before, or after a failed test), and a remote once it really started and
 * listed its tools for an engine (« Actif » before).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F2ConnectedOnlyAfterAProbeTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val tmp: File = Files.createTempDirectory("f2probe").toFile()
    @After fun clean() { tmp.deleteRecursively(); McpStartFailures.clear() }

    private class MemSecrets : McpSecrets {
        val m = HashMap<String, String?>()
        override fun get(slot: String) = m[slot]
        override fun set(slot: String, secret: String?) { m[slot] = secret }
    }

    @Test fun aRemoteSwitchedOnIsActifUntilItReallyStarted() {
        val s = BuiltinMcpSettings(File(tmp, "s.json"), MemSecrets())
        val p = RemotePresets.DEEPWIKI
        s.setRemote(p.id, true)
        fun state() = remoteRow(p, s, OAuthStore.Status.DISCONNECTED, connecting = false, error = null, custom = false).state
        assertEquals("on, never reached: not « Connecté »", ConnectCatalog.RemoteState.ENABLED, state())
        McpStartFailures.record(emptyMap(), listOf(p.serverName))
        assertEquals("started and listed its tools", ConnectCatalog.RemoteState.CONNECTED, state())
        McpStartFailures.record(mapOf(p.serverName to "HTTP 502"), emptyList())
        assertEquals(ConnectCatalog.RemoteState.ERROR, state())
    }

    /** Critic N6: a test that ends after the connector was saved again (new key, new createdAt) marks nothing. */
    @Test fun aLateTestDoesNotVerifyAConnectorSavedSince() {
        val store = CustomConnectorStore(File(tmp, "c.json"))
        val c = com.jarves.mh.outlaw.connect.CustomConnector("s", "S", "https://s.example/", createdAt = 1L)
        store.put(c)
        store.markVerified("s", 5L, tested = c.copy(createdAt = 0L))
        assertEquals(0L, store.get("s")!!.verifiedAt)
        store.markVerified("s", 5L, tested = c)
        assertEquals(5L, store.get("s")!!.verifiedAt)
    }

    /** Critic S7: an « Actif » remote and a « Clé enregistrée » connector stay under « Connectés ». */
    @Test fun pendingRowsStayUnderConnectés() {
        val on = ConnectCatalog.Remote("deepwiki", "DeepWiki", RemotePresets.AuthKind.NONE, ConnectCatalog.RemoteState.ENABLED)
        val off = ConnectCatalog.Remote("context7", "Context7", RemotePresets.AuthKind.NONE, ConnectCatalog.RemoteState.OFF)
        val items = ConnectCatalog.items(emptyList(), { false }, { it.name }, listOf(on, off), emptyList(), emptySet(), listOf("Factures"), emptyList())
        val shown = ConnectCatalog.filter(items, ConnectCatalog.Chip.Connected).map { it.key }.toSet()
        assertEquals(setOf("deepwiki", "Factures"), shown)
    }

    /** Critic S3: switching a preset off and on again (or giving it a new key) starts its « Connecté » over. */
    @Test fun aSwitchChangeMustBeReachedAgain() {
        val s = BuiltinMcpSettings(File(tmp, "s.json"), MemSecrets())
        val p = RemotePresets.DEEPWIKI
        s.setRemote(p.id, true)
        McpStartFailures.record(emptyMap(), listOf(p.serverName))
        fun state() = remoteRow(p, s, OAuthStore.Status.DISCONNECTED, connecting = false, error = null, custom = false).state
        assertEquals(ConnectCatalog.RemoteState.CONNECTED, state())
        s.setRemote(p.id, false)
        s.setRemote(p.id, true)
        assertEquals(ConnectCatalog.RemoteState.ENABLED, state())
        McpStartFailures.record(emptyMap(), listOf(p.serverName))
        McpStartFailures.forget(p.serverName)
        assertEquals("a new key forgets what was reached", ConnectCatalog.RemoteState.ENABLED, state())
    }

    @Test fun aCustomConnectorIsConnectedOnlyAfterATestReachedIt() {
        var code = 401
        val env = ConnectorEnv(InMemorySecretVault(), ConnectorStore(File(tmp, "state.json")), ConnectorHttp { _, _, _, _ -> ConnectorHttp.Response(code, "{}") },
            customStore = CustomConnectorStore(File(tmp, "custom.json")))
        val saved = (env.custom.save("api.example.com", "sk-test-123456".toCharArray(), "Factures") as com.jarves.mh.outlaw.connect.CustomConnectorClient.Saved.Ok).connector
        assertEquals("saved, not tested", 0L, env.custom.store.all().single().verifiedAt)
        env.custom.check(saved)
        assertEquals("key refused: still not verified", 0L, env.custom.store.all().single().verifiedAt)
        code = 200
        env.custom.check(saved)
        assertTrue("reached: verified", env.custom.store.all().single().verifiedAt > 0)
        code = 403
        env.custom.check(saved)
        assertEquals("a later failed test takes it back", 0L, env.custom.store.all().single().verifiedAt)
    }

    @Test fun theListSaysCléEnregistréeOrActifNotConnecté() {
        val untested = com.jarves.mh.outlaw.connect.CustomConnector("api-example-com", "Factures", "https://api.example.com", "X-Api-Key", "", 0L)
        val on = ConnectCatalog.Remote("deepwiki", "DeepWiki", RemotePresets.AuthKind.NONE, ConnectCatalog.RemoteState.ENABLED)
        compose.setContent { ScreenshotFrame(true) { ConnectorsScreen(ConnectorsUi(custom = listOf(untested), remotes = listOf(on)), onOpen = {}, onBack = {}) } }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(hasText("Connecté"), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodes(hasText("Clé enregistrée") and hasTestTag(PENDING_WORD_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasText("Actif") and hasTestTag(PENDING_WORD_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}
