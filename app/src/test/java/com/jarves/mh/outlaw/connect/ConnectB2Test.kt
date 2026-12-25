package com.jarves.mh.outlaw.connect

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.SecretBackend
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.KeystoreSecretVault
import com.jarves.mh.outlaw.vault.VaultMask
import com.jarves.mh.outlaw.vault.lastFour
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** 2.0.0-beta2 Coffre + Connecteurs: encryption round-trip, key detection/redaction, real-call contracts, no key in logs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectB2Test {
    @get:Rule val tmp = TemporaryFolder()

    private val ghToken = "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8"

    @Before fun setUp() { VaultMask.clearForTest(); ShadowLog.clear() }

    /** The vault backend with the app's real AES/GCM path ([ApiKeyVault.seal]/[ApiKeyVault.open]) and a software key. */
    private class GcmBackend : SecretBackend {
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealed = ConcurrentHashMap<String, Pair<ByteArray, ByteArray>>()
        override fun add(namespace: String, label: String, secret: CharArray): String {
            val id = "k" + sealed.size
            sealed[id] = ApiKeyVault.seal(key, String(secret).toByteArray(Charsets.UTF_8)); secret.fill('\u0000'); return id
        }
        override fun get(namespace: String, id: String): CharArray? = sealed[id]?.let { (iv, c) -> String(ApiKeyVault.open(key, iv, c), Charsets.UTF_8).toCharArray() }
        override fun remove(namespace: String, id: String) { sealed.remove(id) }
    }

    @Test fun aesGcmRoundTripTamperAndFreshIv() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val plain = "sk-or-v1-0123456789abcdef0123456789".toByteArray()
        val (iv1, c1) = ApiKeyVault.seal(key, plain)
        val (iv2, c2) = ApiKeyVault.seal(key, plain)
        assertArrayEquals(plain, ApiKeyVault.open(key, iv1, c1))
        assertFalse(iv1.contentEquals(iv2)); assertFalse(c1.contentEquals(c2))
        assertFalse(String(c1, Charsets.ISO_8859_1).contains("sk-or"))
        c1[0] = (c1[0].toInt() xor 1).toByte()
        try { ApiKeyVault.open(key, iv1, c1); fail("a tampered value must not open") } catch (_: Exception) { }
    }

    @Test fun keystoreVaultStoresEncryptedListsByDomainAndMasksToLastFour() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = GcmBackend()
        val prefs = ctx.getSharedPreferences("t_vault_b2", Context.MODE_PRIVATE)
        val vault = KeystoreSecretVault(backend, prefs)
        val h = vault.store(ConnectorId.NS, ConnectorId.GITHUB.slot, "GitHub", ghToken.toCharArray(), "api.github.com")
        assertEquals(listOf("api.github.com"), vault.list().map { it.service })
        assertEquals(ghToken.takeLast(4), vault.lastFour(h))
        assertEquals(ghToken, String(vault.resolve(h)!!))
        // Nothing readable at rest: neither the index nor the sealed bytes carry the token.
        assertFalse(prefs.all.values.joinToString().contains(ghToken))
        assertTrue(backend.sealed.values.none { String(it.second, Charsets.ISO_8859_1).contains("ghp_") })
        vault.remove(h)
        assertNull(vault.resolve(h)); assertTrue(backend.sealed.isEmpty())
    }

    @Test fun pastedKeysAreDetectedAndRedacted() {
        val msg = "voici ma clé $ghToken et openrouter sk-or-v1-abcdefabcdefabcdefabcdefabcdef12 merci"
        val found = KeyDetector.find(msg)
        assertEquals(listOf("github", "openrouter"), found.map { it.kind.id })
        assertEquals(ConnectorId.GITHUB, found[0].kind.connector)
        val red = KeyDetector.redact(msg)
        assertFalse(red.contains("ghp_")); assertFalse(red.contains("sk-or"))
        assertEquals("voici ma clé ${VaultMask.MASK} et openrouter ${VaultMask.MASK} merci", red)
        assertEquals(listOf("anthropic"), KeyDetector.find("sk-ant-api03-AAAAAAAAAAAAAAAAAAAAAAAA").map { it.kind.id })
        assertEquals(listOf("slack"), KeyDetector.find("xoxb-1234567890-abcdefghij").map { it.kind.id })
        assertEquals(listOf("google"), KeyDetector.find("AIza" + "B".repeat(35)).map { it.kind.id })
        assertEquals(listOf("telegram"), KeyDetector.find("bot 123456789:AA" + "h".repeat(33)).map { it.kind.id })
        assertEquals(listOf("groq"), KeyDetector.find("gsk_" + "x".repeat(40)).map { it.kind.id })
        assertEquals(listOf("discord"), KeyDetector.find("https://discord.com/api/webhooks/123/" + "a".repeat(40)).map { it.kind.id })
        // Ordinary prose, a commit hash, a URL: nothing.
        assertTrue(KeyDetector.find("le commit deff563d sur https://github.com/outlaw et skate-board sk-8").isEmpty())
    }

    private class FakeHttp(val answers: Map<String, ConnectorHttp.Response>) : ConnectorHttp {
        val calls = ArrayList<Triple<String, String, Map<String, String>>>()
        override fun call(method: String, url: String, headers: Map<String, String>, body: String?): ConnectorHttp.Response {
            calls += Triple(method, url, headers)
            return answers.entries.firstOrNull { url.startsWith(it.key) }?.value ?: ConnectorHttp.Response(404, "{}")
        }
    }

    private fun env(http: ConnectorHttp): ConnectorEnv = ConnectorEnv(InMemorySecretVault(), ConnectorStore(File(tmp.root, "state.json")), http)
    private val ctx = ToolContext(runId = "r", projectId = "p", projectSlug = "p", hostWorkspace = File("/tmp"), guestWorkspace = "/w")

    @Test fun githubTestCallRecordsTheAccountAndNeverTheToken() {
        val http = FakeHttp(mapOf("https://api.github.com/user" to ConnectorHttp.Response(200, """{"login":"guest-dev"}""")))
        val e = env(http)
        e.client.saveSecret(ConnectorId.GITHUB, ghToken.toCharArray())
        val r = e.client.check(ConnectorId.GITHUB)
        assertEquals(ConnectorCheck.Ok("guest-dev"), r)
        assertEquals("Bearer $ghToken", http.calls.single().third["Authorization"])
        val st = e.store.status(ConnectorId.GITHUB)
        assertTrue(st.connected); assertEquals("guest-dev", st.account)
        assertFalse(File(tmp.root, "state.json").readText().contains(ghToken))
        e.client.disconnect(ConnectorId.GITHUB)
        assertNull(e.client.secret(ConnectorId.GITHUB)); assertFalse(e.store.status(ConnectorId.GITHUB).connected)
    }

    @Test fun aFailedCallReportsTheErrorMaskedAndLeavesNotConnected() {
        val e = env(FakeHttp(mapOf("https://api.github.com/user" to ConnectorHttp.Response(401, """{"message":"Bad credentials $ghToken"}"""))))
        e.client.saveSecret(ConnectorId.GITHUB, ghToken.toCharArray())
        val r = e.client.check(ConnectorId.GITHUB) as ConnectorCheck.Failed
        assertTrue(r.reason, r.reason.contains("401") && r.reason.contains("Bad credentials"))
        assertFalse(r.reason.contains(ghToken))
        assertFalse(e.store.status(ConnectorId.GITHUB).connected)
    }

    @Test fun telegramAndDiscordRefuseMalformedSecretsBeforeAnyCall() {
        val http = FakeHttp(emptyMap())
        val e = env(http)
        e.client.saveSecret(ConnectorId.TELEGRAM, "not-a-token-at-all-but-long-enough".toCharArray())
        e.client.saveSecret(ConnectorId.DISCORD, "https://evil.example.com/api/webhooks/1/abc".toCharArray())
        assertTrue(e.client.check(ConnectorId.TELEGRAM) is ConnectorCheck.Failed)
        assertTrue(e.client.check(ConnectorId.DISCORD) is ConnectorCheck.Failed)
        assertTrue(http.calls.isEmpty())
    }

    @Test fun toolsAppearOnlyForConnectedConnectorsAndAgentsCannotSendMail() = runBlocking {
        val http = FakeHttp(mapOf(
            "https://api.github.com/user" to ConnectorHttp.Response(200, """{"login":"g"}"""),
            "https://api.github.com/repos/o/r/issues" to ConnectorHttp.Response(201, """{"number":7,"html_url":"https://github.com/o/r/issues/7"}"""),
        ))
        val e = env(http)
        assertTrue(ConnectorTools.tools(e).isEmpty())
        e.client.saveSecret(ConnectorId.GITHUB, ghToken.toCharArray()); e.client.check(ConnectorId.GITHUB)
        e.store.saveMailAccount(MailAccount("m1", "Perso", "me@example.com", "Me", "me@example.com", "imap.example.com", 993, "smtp.example.com", 465, SmtpSecurity.SSL, "vault:connect/mail.m1"))
        val names = ConnectorTools.tools(e).map { it.spec.name }
        assertEquals(listOf("mcp__connecteurs__mail_list", "mcp__connecteurs__mail_read", "mcp__connecteurs__mail_flag", "mcp__connecteurs__mail_draft", "mcp__connecteurs__github_get", "mcp__connecteurs__github_create_issue"), names)
        assertTrue(names.none { it.contains("send") && it.contains("mail") })
        val draft = ConnectorTools.tools(e).first { it.spec.name.endsWith("mail_draft") }
        val out = draft.run(ToolCall("c1", draft.spec.name, """{"to":"bob@example.com","subject":"Bonjour","body":"Texte"}"""), ctx)
        assertFalse(out.isError)
        val action = com.jarves.mh.outlaw.agents.AgentActions.parseAll(out.content).single()
        assertEquals("email", action.kind); assertEquals("bob@example.com", action.to); assertEquals("Bonjour", action.title)
        val issue = ConnectorTools.tools(e).first { it.spec.name.endsWith("github_create_issue") }
        val r = issue.run(ToolCall("c2", issue.spec.name, """{"repo":"o/r","title":"Bug"}"""), ctx)
        assertTrue(r.content, r.content.contains("#7"))
        assertFalse(r.content.contains(ghToken))
        assertEquals(com.jarves.mh.outlaw.core.ToolAccess.NETWORK, issue.spec.access)
    }

    @Test fun noKeyEverReachesTheLogsOrAToolResult() = runBlocking {
        val http = FakeHttp(mapOf(
            "https://api.github.com/user" to ConnectorHttp.Response(500, "upstream echoed $ghToken"),
            "https://api.github.com/" to ConnectorHttp.Response(200, "echo $ghToken"),
        ))
        val e = env(http)
        e.client.saveSecret(ConnectorId.GITHUB, ghToken.toCharArray())
        e.client.check(ConnectorId.GITHUB)
        e.store.setStatus(ConnectorId.GITHUB, ConnectorStatus(true, "g"))
        val get = ConnectorTools.tools(e).first { it.spec.name.endsWith("github_get") }
        val out = get.run(ToolCall("c", get.spec.name, """{"path":"/user/repos"}"""), ctx)
        val preview = get.preview(ToolCall("c", get.spec.name, """{"path":"/x?$ghToken"}"""), ctx)
        assertFalse(out.content.contains(ghToken)); assertFalse(out.summary.contains(ghToken))
        assertFalse(preview.commandOrPath.contains(ghToken))
        val logs = ShadowLog.getLogs().joinToString("\n") { it.tag + " " + it.msg + " " + (it.throwable?.message ?: "") }
        assertFalse(logs.contains(ghToken))
        assertFalse(File(tmp.root, "state.json").readText().contains(ghToken))
    }

    @Test fun agentMailboxesAndOnceOnlySendLedger() {
        val s = ConnectorStore(File(tmp.root, "s2.json"))
        s.saveMailAccount(MailAccount("m1", "Perso", "me@example.com", "Me", "me", "i", 993, "s", 465, SmtpSecurity.SSL, "vault:connect/mail.m1"))
        s.setAgentMailbox(AgentMailbox("a1", "m1", "Jules, l’agent", autoSend = false), "a1")
        assertEquals("m1", s.agentMailbox("a1")?.accountId)
        val k = MailCard.sendKey("chat", "bob@example.com", "S", "B")
        assertTrue(s.markSent(k)); assertFalse(s.markSent(k))
        assertNotEquals(k, MailCard.sendKey("chat2", "bob@example.com", "S", "B"))
        s.removeMailAccount("m1")
        assertNull(s.agentMailbox("a1"))
        assertEquals("B\n\n-- \nJules", MailCard.withSignature("B", "Jules"))
        assertNotNull(Ics.parse("BEGIN:VCALENDAR\nX-WR-CALNAME:Perso\nBEGIN:VEVENT\nSUMMARY:Dîner\\, Remy\nDTSTART:20261025T190000Z\nDTEND:20261025T210000Z\nEND:VEVENT\nEND:VCALENDAR").events.single().takeIf { it.summary == "Dîner, Remy" && it.start == "2026-10-25 19:00 UTC" })
    }
}
