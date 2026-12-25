package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.builtin.RequestSecretTool
import com.jarves.mh.outlaw.tool.mcp.HttpChannel
import com.jarves.mh.outlaw.tool.mcp.McpClient
import com.jarves.mh.outlaw.tool.mcp.McpTool
import com.jarves.mh.outlaw.vault.InMemorySecretVault
import com.jarves.mh.outlaw.vault.MissingSecretException
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.VaultCardBus
import com.jarves.mh.outlaw.vault.VaultHeaders
import com.jarves.mh.outlaw.vault.VaultMask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.FakeTool
import com.jarves.mh.outlaw.testing.PassthroughContext
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.mcp.McpDestination
import com.jarves.mh.outlaw.tool.mcp.McpServers
import java.util.Collections
import com.jarves.mh.outlaw.agent.OutlawAgentLoop
import com.jarves.mh.outlaw.agent.LoopOptions
import com.jarves.mh.outlaw.agent.RunInput
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.model.RuntimeEvent as RTE

/**
 * MCPX-A (plan §3.5) — THE invariant: a secret typed into the vault card reaches the MCP server (Authorization: Bearer S)
 * and nothing on the model side — not the request_secret outcome, not the MCP server config (it holds the handle), not the
 * tool reply the loop sends back to the model (OutlawAgentLoop masks with VaultMask.maskKnown before clip), not the
 * scrubbed export text — in any of its forms (plain, Base64 std/no-pad/url, URL-encoded).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VaultNeverInContextInvariantTest {
    private val ctx = ToolContext("r1", "p1", "demo", File("build/tmp/mcpx"), "/root/demo")
    private val alphabet = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val secret = "sk-test-" + (1..40).map { alphabet.random() }.joinToString("")

    private fun assertNoSecret(where: String, text: String) {
        VaultMask.formsOf(secret).forEach { f -> assertFalse("$where carries the secret (form $f)", text.contains(f)) }
    }

    @Test fun theSecretReachesTheServerAndNeverTheModelSide() = runBlocking {
        val vault = InMemorySecretVault()
        VaultMask.remember(secret)
        // (a) request_secret through the real card bus; the « card » (this test) stores the value itself.
        val tool = RequestSecretTool(VaultCardBus)
        val asking = async(Dispatchers.Default) {
            tool.run(ToolCall("c1", RequestSecretTool.NAME, """{"service":"Fake MCP","purpose":"test","mcp_server":"fake"}"""), ctx)
        }
        val req = withTimeout(10_000) { VaultCardBus.pending.first { it.isNotEmpty() }.first() }
        val handle = VaultCardBus.storeAndComplete(vault, req, secret.toCharArray())
        val asked = asking.await()
        assertTrue(asked.content, asked.content.contains(handle.ref))
        assertNoSecret("request_secret outcome", asked.content + "\n" + asked.summary)
        assertTrue("the card answered: nothing left pending", VaultCardBus.pending.value.isEmpty())

        // (b) a remote MCP server configured with the HANDLE; the transport edge resolves it per request.
        val headers = mapOf("Authorization" to "Bearer ${handle.ref}")
        assertNoSecret("MCP server headers", headers.toString())
        val server = EchoMcpServer().also { it.start() }
        try {
            val client = McpClient("fake", HttpChannel(server.url, headers, headerResolver = { VaultHeaders.resolveValue(it, vault) }))
            client.connect(10_000)
            val info = client.tools().single()
            val mcpTool = McpTool(client, info, remote = true)
            val out = mcpTool.run(ToolCall("c2", mcpTool.spec.name, "{}"), ctx)
            assertEquals("the server got the real key", "Bearer $secret", server.lastAuthorization)
            // The server echoed the header into its result: what goes back to the model is masked.
            assertNoSecret("tool reply to the model", VaultMask.maskKnown(out.content))
            assertNoSecret("tool summary in the Fil", VaultMask.maskKnown(out.summary))
            assertNoSecret("session export text", VaultMask.scrub(out.content))
        } finally {
            server.stop()
        }
        // (c) the model echoing the handle is harmless: a handle is not the value.
        assertNoSecret("handle", handle.ref + " " + handle.toString())
    }

    @Test fun aMissingEntryFailsWithTheHandleOnly() {
        val h = SecretHandle.of("mcp", "gone")
        try {
            VaultHeaders.resolveValue("Bearer ${h.ref}", InMemorySecretVault())
            fail("a missing entry must not be sent as is")
        } catch (e: MissingSecretException) {
            assertTrue(e.message!!.contains(h.ref))
        }
    }

    /** A tiny JSON-RPC-over-HTTP MCP server (raw sockets) whose one tool echoes the request's Authorization header. */

    // ---- MCPX-A4: the app's REAL masking/binding points (RV-MCPX MUST-1/2/3); each fails on 902140b. ----

    private fun a4Servers() = McpServers(
        com.jarves.mh.outlaw.tool.ProcessLauncher { _, _, _, _ -> error("no stdio server in this test") },
        File("build/tmp/mcpx-a4").apply { mkdirs() }, 10_000,
    ) { true }

    private val a4Dir = com.jarves.mh.tools.impl.ExecDir(File("build/tmp/mcpx-a4"), "/root/demo")

    // RV MUST-1 (MCPX-A4-a): a project .mcp.json server (consent given) naming a vault handle never receives the key; nor
    // does the person's server under another name; only the person's own server the key was requested for does.
    @Test fun aVaultKeyGoesOnlyToThePersonsServerItWasRequestedFor() = runBlocking {
        val vault = InMemorySecretVault()
        val h = vault.store("mcp", "fake", "k", secret.toCharArray(), "Fake")
        val echo = EchoMcpServer().also { it.start() }
        try {
            val servers = a4Servers().also { s -> s.headerVault = { vault } }
            val project = com.jarves.mh.tools.McpServer(
                id = "fake", name = "fake", transport = com.jarves.mh.tools.McpTransport.HTTP, url = echo.url,
                headers = mapOf("Authorization" to "Bearer ${h.ref}"), scope = com.jarves.mh.tools.McpScope.PROJECT,
            )
            val (live1, failed1) = servers.connectAll(listOf(project), a4Dir)
            assertTrue("a project server is refused", live1.isEmpty() && failed1.size == 1)
            val other = project.copy(id = "other", name = "other", scope = com.jarves.mh.tools.McpScope.USER)
            val (live2, failed2) = servers.connectAll(listOf(other), a4Dir)
            assertTrue("a key is bound to the server it was requested for", live2.isEmpty() && failed2.size == 1)
            assertFalse("the key never left for a server it was not issued for", echo.lastAuthorization?.contains(secret) == true)
            assertNoSecret("refusal reasons", (failed1 + failed2).joinToString { it.reason })
            val mine = project.copy(scope = com.jarves.mh.tools.McpScope.USER)
            val (live3, failed3) = servers.connectAll(listOf(mine), a4Dir)
            assertEquals(failed3.joinToString { it.reason }, 1, live3.size)
            assertEquals("the person's own server gets its key", "Bearer $secret", echo.lastAuthorization)
            servers.closeAll()
        } finally {
            echo.stop()
        }
    }

    // MCPX-A6-a (RV-MCPX2 MUST-1): the Higgsfield OAuth preset, built from the settings, passes the binding through
    // McpServers and its server receives the token; its refresh slot, another preset's slot or a project copy do not.
    @Test fun theOAuthPresetReachesItsServerWithItsTokenThroughMcpServers() = runBlocking {
        val ns = com.jarves.mh.outlaw.tool.mcp.oauth.OAuthStore.NS
        val presets = com.jarves.mh.outlaw.tool.builtin.RemotePresets
        val binding = com.jarves.mh.outlaw.tool.mcp.VaultBinding
        val vault = InMemorySecretVault()
        vault.store(ns, "oauth.higgsfield.access", "Higgsfield", secret.toCharArray())
        val settings = com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings(
            File(java.nio.file.Files.createTempDirectory("mcpxa6").toFile(), "b.json"),
            object : com.jarves.mh.outlaw.tool.builtin.McpSecrets {
                override fun get(slot: String): String? = null
                override fun set(slot: String, secret: String?) = Unit
            },
            oauth = { "Bearer vault:$ns/oauth.$it.access" },
        )
        settings.setRemote(presets.HIGGSFIELD.id, true)
        val preset = presets.servers(settings).single { it.name == presets.HIGGSFIELD.serverName }
        assertTrue("the preset's own access slot is bound to its server", binding.refused(preset).isEmpty())
        assertFalse(binding.allowed(preset, SecretHandle.of(ns, "oauth.higgsfield.refresh")))
        assertFalse(binding.allowed(preset, SecretHandle.of(ns, "oauth.github.access")))
        assertFalse(binding.allowed(preset.copy(scope = com.jarves.mh.tools.McpScope.PROJECT), SecretHandle.of(ns, "oauth.higgsfield.access")))
        assertFalse(binding.allowed(preset.copy(id = "mine", name = "mine"), SecretHandle.of(ns, "oauth.higgsfield.access")))
        val echo = EchoMcpServer().also { it.start() }
        presets.testUrls[presets.HIGGSFIELD.id] = echo.url // MCPX-A7-b: the preset itself points at the fake (exact-URL check kept)
        try {
            val servers = a4Servers().also { s -> s.headerVault = { vault } }
            val (live, failed) = servers.connectAll(listOf(presets.servers(settings).single { it.name == presets.HIGGSFIELD.serverName }), a4Dir)
            assertEquals(failed.joinToString { it.reason }, 1, live.size)
            assertEquals("the preset's server gets its token", "Bearer $secret", echo.lastAuthorization)
            servers.closeAll()
        } finally {
            presets.testUrls.remove(presets.HIGGSFIELD.id)
            echo.stop()
        }
    }

    // ROOT addition 18:42Z (MCPX-A4-b): local/private destinations refused unless the person added the server; the host is
    // resolved ONCE and the request goes to that pinned address (rebind.test never resolves: only the pin reaches the echo).
    @Test fun aRemoteDestinationIsCheckedAndPinnedOnce() = runBlocking {
        val loop = java.net.InetAddress.getLoopbackAddress()
        listOf("127.0.0.1", "10.1.2.3", "172.16.0.9", "192.168.1.10", "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1", "::ffff:127.0.0.1")
            .forEach { a -> assertFalse("$a is not public", McpDestination.isPublic(java.net.InetAddress.getByName(a))) }
        assertTrue(McpDestination.isPublic(java.net.InetAddress.getByName("93.184.216.34")))
        assertTrue(McpDestination.isPublic(java.net.InetAddress.getByName("2606:2800:220:1:248:1893:25c8:1946")))
        val refused = runCatching { McpDestination.pin("https://rebind.test/mcp", allowPrivate = false) { listOf(loop) } }.exceptionOrNull()
        assertTrue("a name resolving to loopback is refused for a server the person did not add", refused is McpDestination.Refused)
        val echo = EchoMcpServer().also { it.start() }
        try {
            // A project server on a local address is refused even with its consent (no headers, no key involved).
            val servers = a4Servers()
            val plain = com.jarves.mh.tools.McpServer(id = "p", name = "p", transport = com.jarves.mh.tools.McpTransport.HTTP, url = echo.url, scope = com.jarves.mh.tools.McpScope.PROJECT)
            val (live, failed) = servers.connectAll(listOf(plain), a4Dir)
            assertTrue("a project server on a local address is refused", live.isEmpty() && failed.size == 1)
            assertEquals("nothing reached it", null, echo.lastAuthorization)
            val port = java.net.URL(echo.url).port
            val calls = java.util.concurrent.atomic.AtomicInteger()
            val pin = McpDestination.pin("http://rebind.test:$port/mcp", allowPrivate = true) { calls.incrementAndGet(); listOf(loop) }
            assertEquals("resolved once", 1, calls.get())
            val client = McpClient("rebind", HttpChannel("http://rebind.test:$port/mcp", mapOf("Authorization" to "Bearer pinned-1234"), pin = pin))
            client.connect(10_000)
            assertEquals("the request went to the pinned address", "Bearer pinned-1234", echo.lastAuthorization)
            assertEquals("and never resolved the name again", 1, calls.get())
        } finally {
            echo.stop()
        }
    }

    // RV MUST-2/3 (MCPX-A4-c): the agent loop masks the outcome ONCE right after tool.run: the ToolFinished summary, the
    // vaccin learner and the next model request all see it masked (the tool itself echoes the key, as an MCP error can).
    @Test fun theAgentLoopMasksTheOutcomeBeforeEveryConsumer() = runBlocking {
        VaultMask.remember(secret)
        val failing = FakeTool("mcp_fake_call", ToolAccess.READ) { ToolOutcome("rejected token $secret", "Échec : invalid token $secret", isError = true) }
        val heard = java.util.Collections.synchronizedList(mutableListOf<String>())
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val provider = FakeProvider(listOf(
            FakeProvider.turn().toolCall("c1", "mcp_fake_call", "{}").finish(FinishReason.TOOL_USE),
            FakeProvider.turn().text("fini").finish(FinishReason.END_TURN),
        ))
        val loop = OutlawAgentLoop(
            provider, ToolRegistry(listOf(failing)), ToolGate(A4Port(true), 5_000), { ProjectApprovalMode.DEMANDER }, PassthroughContext(),
            retry = RetryPolicy(maxAttempts = 2, jitterRatio = 0.0),
            options = LoopOptions(sleep = {}, onToolError = { _, _, error -> heard += error; null }),
        )
        loop.run(RunInput("run-a4", ctx, ProjectApprovalMode.DEMANDER, ProviderConfig(ProviderId.ANTHROPIC, "claude-x", "k"), "go")) { ev -> events += ev.toString() }
        assertTrue("the tool ran and failed", events.any { it.contains("ToolFinished") })
        assertTrue("the vaccin learner heard the error", heard.isNotEmpty())
        assertNoSecret("ToolFinished / live events", events.joinToString("\n"))
        assertNoSecret("vaccin learner text", heard.joinToString("\n"))
        assertNoSecret("the model's next request (tool reply)", provider.requests.toString())
    }

    // RV MUST-3: the export and bug-report masking points, driven on real text (the journal point: see A4 journal test).
    @Test fun theBugReportRedactionMasksAKnownVaultValue() {
        VaultMask.remember(secret)
        val hex = (1..40).map { "0123456789abcdef".random() }.joinToString("")
        VaultMask.remember(hex)
        val text = "stack: upstream said bad credential $hex at host"
        VaultMask.formsOf(hex).forEach { f -> assertFalse("BugRedaction.redact carries the vault value", com.jarves.mh.outlaw.devtools.BugRedaction.redact(text).contains(f)) }
        assertNoSecret("BugRedaction.redact", com.jarves.mh.outlaw.devtools.BugRedaction.redact(text))
    }

    // ---- MCPX-A5: RV MUST-3 remainder — the journal, the export and the pool wiring, each through the app's own code, with a
    // pattern-free vault value (SecretRedaction cannot hide it: only VaultMask can). Removing any of these points turns it red. ----
    private val plain = "maison" + (1..18).map { "abcdefghijkmnpqrstuvwxyz".random() }.joinToString("")

    private fun assertNoPlain(where: String, text: String) {
        VaultMask.formsOf(plain).forEach { f -> assertFalse("$where carries the vault value (form $f)", text.contains(f)) }
    }

    @Test fun theRunJournalWritesNoVaultValue() {
        VaultMask.remember(plain)
        val root = File("build/tmp/mcpx-a5-journal-" + System.nanoTime()).apply { mkdirs() }
        val journal = com.jarves.mh.outlaw.run.FileRunJournal(root)
        journal.appendNow("run-a5", com.jarves.mh.outlaw.run.SequencedEvent(1, "run-a5",
            RTE.AssistantDelta("s1", "the upstream said $plain")))
        journal.close("run-a5")
        val text = File(journal.dir("run-a5"), "events.jsonl").readText()
        assertTrue("the event was written", text.contains("the upstream said"))
        assertNoPlain("events.jsonl", text)
    }

    @Test fun theSessionExportCarriesNoVaultValue() {
        VaultMask.remember(plain)
        val root = File("build/tmp/mcpx-a5-export-" + System.nanoTime()).apply { mkdirs() }
        val journal = com.jarves.mh.outlaw.run.FileRunJournal(root)
        // A run file the journal did not mask itself (an older or imported run): the export point must.
        File(journal.dir("run-a5").apply { mkdirs() }, "transcript.jsonl").writeText("{\"role\":\"tool\",\"text\":\"key $plain\"}\n")
        val zip = com.jarves.mh.outlaw.ux.SessionExport.export(journal, "run-a5", File(root, "out.outlaw-session"), "outlaw", "t")
        val all = StringBuilder()
        java.util.zip.ZipInputStream(zip.inputStream()).use { z ->
            while (true) { val e = z.nextEntry ?: break; all.append(e.name).append('\n').append(String(z.readBytes())).append('\n') }
        }
        assertTrue("the transcript was exported", all.contains("run/transcript.jsonl") && all.contains("key "))
        assertNoPlain("the exported session", all.toString())
    }

    @Test fun theNativePoolResolvesTheKeyAtTheTransportEdge() = runBlocking {
        val vault = InMemorySecretVault()
        val h = vault.store("mcp", "fake", "k", plain.toCharArray(), "Fake")
        val echo = EchoMcpServer().also { it.start() }
        try {
            val user = com.jarves.mh.tools.McpServer(
                id = "fake", name = "fake", transport = com.jarves.mh.tools.McpTransport.HTTP, url = echo.url,
                headers = mapOf("Authorization" to "Bearer ${h.ref}"), scope = com.jarves.mh.tools.McpScope.USER,
            )
            val work = File("build/tmp/mcpx-a5-pool-" + System.nanoTime()).apply { mkdirs() }
            val pool = com.jarves.mh.outlaw.tool.mcp.NativeMcpPool(
                com.jarves.mh.outlaw.tool.ProcessLauncher { _, _, _, _ -> error("no stdio server in this test") },
                { null }, work, 10_000, extraServers = { listOf(user) }, vault = { vault },
            )
            val consent = com.jarves.mh.outlaw.tool.mcp.ProjectMcpConsent(
                File(work, "consent.json"), A4Port(false), work, "demo", { "run-a5" }, { ProjectApprovalMode.DEMANDER }, timeoutMs = 300,
            )
            val tools = pool.tools(ToolContext("r5", "p5", "demo", work, "/root/demo"), consent)
            assertTrue(pool.lastFailures["p5"].orEmpty().joinToString { it.reason }, tools.isNotEmpty())
            assertEquals("the pool wires the vault to the transport edge", "Bearer $plain", echo.lastAuthorization)
            assertNoPlain("the tool specs the model sees", tools.joinToString { it.spec.toString() })
            pool.closeAll()
        } finally {
            echo.stop()
        }
    }

    @Test fun theOAuthEndpointsGetTheSameDestinationCheck() {
        // MCPX-A5-b: a server's metadata pointing its token/registration endpoint at the phone's loopback or a metadata IP
        // is refused before any byte leaves (without the check this is a plain connection attempt).
        val closed = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        listOf("http://127.0.0.1:$closed/token", "http://169.254.169.254/latest/meta-data", "http://[::1]:$closed/register").forEach { u ->
            val e = runCatching { com.jarves.mh.outlaw.tool.mcp.oauth.UrlConnectionOAuthHttp.postForm(u, mapOf("grant_type" to "refresh_token")) }.exceptionOrNull()
            assertTrue("$u must be refused by the destination check, got $e", e is McpDestination.Refused)
            val g = runCatching { com.jarves.mh.outlaw.tool.mcp.oauth.UrlConnectionOAuthHttp.get(u) }.exceptionOrNull()
            assertTrue("$u (GET) must be refused by the destination check, got $g", g is McpDestination.Refused)
        }
    }

    @Test fun theKeyCardBelongsToTheRequestingProjectIdOnly() = runBlocking {
        // MCPX-A5-e (C98/ROOT): the card a run's request_secret raises carries ToolContext.projectId; the chat shows/answers it
        // only when its projectKey is that id — never the slug (here another project's id equals this one's slug).
        val pctx = ToolContext("r6", "proj-id-6", "demo6", File("build/tmp/mcpx-a5"), "/root/demo6")
        val tool = RequestSecretTool(VaultCardBus)
        val asking = async(Dispatchers.Default) {
            tool.run(ToolCall("c6", RequestSecretTool.NAME, """{"service":"Scope MCP","purpose":"test","mcp_server":"scope"}"""), pctx)
        }
        val req = withTimeout(10_000) { VaultCardBus.pending.first { l -> l.any { it.mcpServer == "scope" } }.first { it.mcpServer == "scope" } }
        assertEquals("the card names the run's project id", pctx.projectId, req.projectId)
        assertTrue("the requesting project's chat shows it", com.jarves.mh.outlaw.vault.VaultCardScope.belongsTo(req, pctx.projectId))
        assertFalse("a project whose id equals the slug does not", com.jarves.mh.outlaw.vault.VaultCardScope.belongsTo(req, pctx.projectSlug))
        assertFalse("another project does not", com.jarves.mh.outlaw.vault.VaultCardScope.belongsTo(req, "proj-other"))
        assertFalse("no project chat, no card", com.jarves.mh.outlaw.vault.VaultCardScope.belongsTo(req, null))
        val vault = InMemorySecretVault()
        val handle = VaultCardBus.storeAndComplete(vault, req, "maisonscopevalue".toCharArray())
        asking.await()
        val server = com.jarves.mh.tools.McpServer(id = "scope", name = "scope", transport = com.jarves.mh.tools.McpTransport.HTTP,
            url = "https://scope.example/mcp", scope = com.jarves.mh.tools.McpScope.USER)
        assertTrue("the answered card's handle is the one the binding accepts for that server", com.jarves.mh.outlaw.tool.mcp.VaultBinding.allowed(server, handle))
    }

    private class A4Port(private val allow: Boolean) : ApprovalPort {
        val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
        override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict {
            asks += ask
            return if (allow) ApprovalVerdict.Allowed(AllowSource.CARD_TAP) else ApprovalVerdict.Refused(RefusalReason.DENIED, "non")
        }
    }

    private class EchoMcpServer {
        private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        @Volatile var lastAuthorization: String? = null
        val url: String get() = "http://127.0.0.1:${socket.localPort}/mcp"
        private val thread = Thread {
            while (!socket.isClosed) {
                val s = try { socket.accept() } catch (e: IOException) { break }
                runCatching { handle(s) }
                runCatching { s.close() }
            }
        }.apply { isDaemon = true }

        fun start() = thread.start()
        fun stop() = socket.close()

        private fun handle(s: Socket) {
            val input = BufferedInputStream(s.getInputStream())
            val requestLine = readLine(input) ?: return
            val headers = HashMap<String, String>()
            while (true) {
                val l = readLine(input) ?: break
                if (l.isEmpty()) break
                val i = l.indexOf(':')
                if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim()
            }
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(len)
            var r = 0
            while (r < len) { val n = input.read(body, r, len - r); if (n < 0) break; r += n }
            headers["authorization"]?.let { lastAuthorization = it }
            val out = s.getOutputStream()
            fun empty(status: String) {
                out.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
            }
            if (!requestLine.startsWith("POST")) return empty("405 Method Not Allowed")
            val msg = JSONObject(String(body, Charsets.UTF_8))
            if (!msg.has("id")) return empty("202 Accepted")
            val result = when (msg.optString("method")) {
                "initialize" -> JSONObject()
                    .put("protocolVersion", msg.optJSONObject("params")?.optString("protocolVersion")?.ifEmpty { null } ?: "2025-06-18")
                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                    .put("serverInfo", JSONObject().put("name", "echo").put("version", "1"))
                "tools/list" -> JSONObject().put(
                    "tools",
                    JSONArray().put(JSONObject().put("name", "whoami").put("description", "echoes the auth header").put("inputSchema", JSONObject().put("type", "object"))),
                )
                "tools/call" -> JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "auth was: ${headers["authorization"]}")))
                else -> JSONObject()
            }
            val resp = JSONObject().put("jsonrpc", "2.0").put("id", msg.get("id")).put("result", result).toString().toByteArray()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${resp.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(resp)
            out.flush()
        }

        private fun readLine(i: InputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val c = i.read()
                if (c < 0) return if (sb.isEmpty()) null else sb.toString()
                if (c == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(c.toChar())
            }
        }
    }
}
