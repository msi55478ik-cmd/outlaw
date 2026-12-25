package com.jarves.mh.runtime.acp

import com.jarves.mh.hooks.ProjectApprovalMode
import java.io.File
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * beta-4 F3 (Gemini lane, « it must really launch and stream under PRoot through the app's engine path »): the real
 * Gemini CLI 0.65.0, started under Termux PRoot exactly as the bridge starts it — AcpHomeFiles.write for its settings and
 * admin policy, AcpHomeFiles.launchWithModel + AcpLaunch.withSeparateStderr for the command, the profile's environment,
 * stdout to a file read by AcpFileTailTransport, AcpTurnRunner and AcpPermissionGate — against a local stand-in for the
 * Gemini API that streams three chunks 500 ms apart.
 *
 * Opt-in (a phone-free host check, skipped elsewhere): OUTLAW_E2E_PROOT = a Termux PRoot built for the host (the app's
 * flavour: --link2symlink), OUTLAW_E2E_ROOTFS = a rootfs holding the CLI at [AcpEngineGemini.BIN] (the npm -g layout the
 * app's installer makes). Host /usr, /bin, /lib, /lib64 and /etc are bound in for Node. Only the spawn differs from the
 * phone: there NativeSpawnProcess starts the same argv.
 */
class GeminiProotE2ETest {
    private val proot = System.getenv("OUTLAW_E2E_PROOT")?.let(::File)
    private val rootfs = System.getenv("OUTLAW_E2E_ROOTFS")?.let(::File)

    /**
     * A local stand-in for the Gemini API on a plain socket (the JDK's com.sun.net.httpserver is not on the Android
     * unit-test classpath): one request per connection, answered and closed, the way the CLI's fetch talks to it.
     */
    private class Stand(val mode: String) : AutoCloseable {
        /** The key each request was signed with (critic S6: the Moteurs key is what signs in). */
        val keys: MutableList<String?> = Collections.synchronizedList(ArrayList())
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val acceptor = Thread {
            while (!socket.isClosed) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                Thread { runCatching { s.use { serve(it) } } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true; start() }

        private fun serve(s: Socket) {
            val input = BufferedInputStream(s.getInputStream())
            fun line(): String {
                val b = java.io.ByteArrayOutputStream()
                while (true) {
                    val c = input.read()
                    if (c < 0 || c == '\n'.code) break
                    if (c != '\r'.code) b.write(c)
                }
                return b.toString(Charsets.UTF_8.name())
            }
            val path = line().split(' ').getOrElse(1) { "/" }
            val headers = HashMap<String, String>()
            while (true) {
                val h = line()
                if (h.isEmpty()) break
                val i = h.indexOf(':')
                if (i > 0) headers[h.substring(0, i).trim().lowercase()] = h.substring(i + 1).trim()
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            var read = 0
            while (read < length) { if (input.read() < 0) break; read++ }
            keys += headers["x-goog-api-key"]
            val out = s.getOutputStream()
            fun answer(code: Int, body: String) {
                val bytes = body.toByteArray()
                out.write("HTTP/1.1 $code X\r\ncontent-type: application/json\r\ncontent-length: ${bytes.size}\r\nconnection: close\r\n\r\n".toByteArray())
                out.write(bytes); out.flush()
            }
            when {
                mode == "quota" -> answer(429, JSONObject().put("error", JSONObject().put("code", 429).put("message", "Resource has been exhausted (e.g. check quota).").put("status", "RESOURCE_EXHAUSTED")).toString())
                mode == "badkey" -> answer(400, JSONObject().put("error", JSONObject().put("code", 400).put("message", "API key not valid. Please pass a valid API key.")
                    .put("status", "INVALID_ARGUMENT").put("details", org.json.JSONArray().put(JSONObject().put("reason", "API_KEY_INVALID")))).toString())
                path.contains(":streamGenerateContent") -> {
                    out.write("HTTP/1.1 200 OK\r\ncontent-type: text/event-stream\r\nconnection: close\r\n\r\n".toByteArray()); out.flush()
                    listOf("Bonjour", " depuis", " PRoot.").forEachIndexed { i, w ->
                        val c = JSONObject().put("candidates", org.json.JSONArray().put(JSONObject().put("content", JSONObject().put("role", "model")
                            .put("parts", org.json.JSONArray().put(JSONObject().put("text", w)))).apply { if (i == 2) put("finishReason", "STOP") }))
                            .put("usageMetadata", JSONObject().put("promptTokenCount", 100).put("candidatesTokenCount", i + 1).put("totalTokenCount", 101 + i))
                        out.write("data: $c\r\n\r\n".toByteArray()); out.flush(); Thread.sleep(500)
                    }
                }
                else -> answer(200, """{"candidates":[{"content":{"role":"model","parts":[{"text":"{}"}]},"finishReason":"STOP"}]}""")
            }
        }

        val url get() = "http://127.0.0.1:${socket.localPort}"
        override fun close() { runCatching { socket.close() }; acceptor.join(1_000) }
    }

    private data class Seen(val atMs: Long, val event: AcpTurnEvent)

    private data class Turn(val result: AcpTurnResult, val seen: List<Seen>, val keys: List<String?>)

    private fun turn(mode: String, key: String, timeoutMs: Long = 90_000, model: String? = null): Turn {
        val proot = proot!!; val rootfs = rootfs!!
        val profile = AcpEngineGemini.GEMINI
        val home = File(rootfs, "root").apply { mkdirs() }
        val workspace = File(rootfs, "workspace/p").apply { mkdirs(); File(this, "a.txt").writeText("a") }
        // The bridge's own steps, in its order.
        assertEquals(emptyList<String>(), AcpHomeFiles.write(home, profile.homeFiles))
        val launch = AcpLaunch.withSeparateStderr(AcpHomeFiles.launchWithModel(profile, model))
        val stderrGuest = "/root/acp-e2e.err"
        Stand(mode).use { stand ->
            val argv = listOf(proot.path, "--link2symlink", "-0", "-r", rootfs.path, "-b", "/dev", "-b", "/proc", "-b", "/sys") +
                listOf("/usr", "/bin", "/lib", "/lib64", "/etc").flatMap { listOf("-b", it) } +
                listOf("-b", "${workspace.path}:/workspace/p", "-w", "/workspace/p") + launch
            val out = Files.createTempFile("gem-e2e", ".out").toFile()
            val pb = ProcessBuilder(argv).redirectOutput(out).redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
            pb.environment().apply {
                clear()
                put("HOME", "/root"); put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"); put("LANG", "C.UTF-8")
                put("PROOT_NO_SECCOMP", "1"); put("PROOT_TMP_DIR", Files.createTempDirectory("proot-tmp").toString())
                putAll(profile.environment)
                put(profile.tokenEnv, key)
                put("GOOGLE_GEMINI_BASE_URL", stand.url)
                put(AcpLaunch.STDERR_ENV, stderrGuest)
            }
            val process = pb.start()
            val seen = Collections.synchronizedList(ArrayList<Seen>())
            val t0 = System.nanoTime()
            val gate = AcpPermissionGate(
                File(home, ".outlaw/approvals"), "p", profile.engineId, { ProjectApprovalMode.DEMANDER }, waitMs = 200L, pollMs = 20L,
                readOnlyTools = profile.readOnlyToolIds, knownSafeShellUnasked = profile.knownSafeShellUnasked, planReadOnly = profile.planReadOnly,
            )
            try {
                val runner = AcpTurnRunner(
                    profile, AcpFileTailTransport(out, process.outputStream, isAlive = { process.isAlive }), gate, { ProjectApprovalMode.DEMANDER },
                    emit = { seen += Seen((System.nanoTime() - t0) / 1_000_000, it) },
                    stderrTail = { AcpLaunch.tail(File(rootfs, stderrGuest.removePrefix("/"))) },
                )
                val result = runBlocking { withTimeout(timeoutMs) { runner.run("/workspace/p", "Dis bonjour") } }
                return Turn(result, seen.toList(), stand.keys.toList())
            } finally {
                process.destroy(); if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
                out.delete()
            }
        }
    }

    @Test fun `Gemini CLI launches under PRoot and streams its answer through the engine path`() {
        assumeTrue("set OUTLAW_E2E_PROOT and OUTLAW_E2E_ROOTFS", proot?.canExecute() == true && rootfs?.isDirectory == true)
        val (result, seen, keys) = turn("ok", "e2e-key")
        assertTrue("turn: $result", result.completed)
        assertTrue("requests reached the stand-in", keys.isNotEmpty())
        assertTrue("every request carried the saved key: $keys", keys.all { it == "e2e-key" })
        val texts = seen.filter { it.event is AcpTurnEvent.Text }
        assertEquals("Bonjour depuis PRoot.", texts.joinToString("") { (it.event as AcpTurnEvent.Text).delta })
        assertTrue("streamed in parts: $texts", texts.size >= 3)
        // The stand sends a chunk every 500 ms: chunks that arrive spread out were streamed, not delivered as one block.
        assertTrue("arrival times ${texts.map { it.atMs }}", texts.last().atMs - texts.first().atMs >= 800)
    }

    @Test fun `a refused key under PRoot ends the turn with the key named, quickly`() {
        assumeTrue("set OUTLAW_E2E_PROOT and OUTLAW_E2E_ROOTFS", proot?.canExecute() == true && rootfs?.isDirectory == true)
        val started = System.nanoTime()
        val (result, _, keys) = turn("badkey", "bad-key")
        assertTrue("signed with the saved key: $keys", keys.isNotEmpty() && keys.all { it == "bad-key" })
        assertEquals(AcpProviderError.KEY_REFUSED, result.providerError)
        assertTrue("took ${(System.nanoTime() - started) / 1_000_000} ms", System.nanoTime() - started < 60_000_000_000L)
    }

    /**
     * Gemini CLI 0.65.0 in ACP mode writes nothing to stderr until it exits, so no « retrying » line can be shown during
     * a turn. Instead Outlaw's settings cap the CLI's chat attempts at 2 (general.maxAttempts), so a spent quota ends the
     * turn as QUOTA quickly. Measured 2026-10-27 under PRoot, every request answered 429: a picked model ends in 7.5 s
     * (2 requests, before: about 5.5 min); « auto » ends in 131 s, because the CLI's own model router and helper calls
     * retry 5 times each and no setting reaches them. Slow, so a second opt-in: OUTLAW_E2E_QUOTA=1.
     */
    @Test fun `a spent quota under PRoot ends quickly as QUOTA`() {
        assumeTrue("set OUTLAW_E2E_PROOT and OUTLAW_E2E_ROOTFS", proot?.canExecute() == true && rootfs?.isDirectory == true)
        assumeTrue("set OUTLAW_E2E_QUOTA=1 (about 3 min)", System.getenv("OUTLAW_E2E_QUOTA") == "1")
        for ((model, limitMs) in listOf("gemini-2.5-flash" to 30_000L, null to 180_000L)) {
            val started = System.nanoTime()
            val (result, _, keys) = turn("quota", "quota-key", timeoutMs = limitMs + 30_000, model = model)
            val tookMs = (System.nanoTime() - started) / 1_000_000
            assertTrue("signed with the saved key: $keys", keys.isNotEmpty() && keys.all { it == "quota-key" })
            assertEquals("model $model: $result", AcpProviderError.QUOTA, result.providerError)
            assertTrue("model $model took $tookMs ms", tookMs < limitMs)
            assertTrue("model $model, no request beyond 2 chat attempts: $keys", model == null || keys.size <= 2)
        }
    }
}
