package com.jarves.mh.outlaw.devtools

import com.jarves.mh.network.GitHubClient
import com.jarves.mh.network.gitHubRedirectMessage
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * NET11-e (RV-GHFIX NIT-1/NIT-2): a GitHub call that carries a body (PR, comment, device-flow form) and is answered with
 * a redirect is NOT followed: exactly one request reaches the server, and the person reads one clear French error — not
 * « the connection to GitHub failed … (HttpRetryException) … check whether it took effect » (GitHub did not act), and not
 * the answer of a body-less GET posing as the result. GETs still follow redirects as before.
 */
class GitHubRedirectTest {
    data class Seen(val method: String, val path: String)

    private val seen = CopyOnWriteArrayList<Seen>()
    @Volatile private var redirectCode = 307
    private val token = "ghp_NET11SECRET0123456789abcdefghijklmnop"
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val base = "http://127.0.0.1:${server.localPort}"

    init {
        Thread {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (e: IOException) { break }
                try { serve(sock) } catch (e: Exception) { /* client went away */ } finally { runCatching { sock.close() } }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun serve(sock: Socket) {
        sock.soTimeout = 5_000
        val input = BufferedInputStream(sock.getInputStream())
        fun line(): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) sb.append(b.toChar())
            }
            return sb.toString()
        }
        val first = line().split(' ')
        var len = 0
        while (true) {
            val h = line()
            if (h.isEmpty()) break
            if (h.substringBefore(':').trim().equals("content-length", ignoreCase = true)) len = h.substringAfter(':').trim().toInt()
        }
        var off = 0
        val body = ByteArray(len)
        while (off < len) { val n = input.read(body, off, len - off); if (n < 0) break; off += n }
        val path = first.getOrElse(1) { "" }
        seen += Seen(first.getOrElse(0) { "" }, path)
        val out = sock.getOutputStream()
        val reply = if (path.startsWith("/moved")) {
            val json = """{"number":7,"moved":true,"device_code":"x","user_code":"y"}"""
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.length}\r\nConnection: close\r\n\r\n$json"
        } else {
            "HTTP/1.1 $redirectCode Moved\r\nLocation: $base/moved$path\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        }
        out.write(reply.toByteArray(Charsets.UTF_8))
        out.flush()
    }

    @After fun tearDown() { runCatching { server.close() } }

    private fun transport() = RestGitHubTransport({ token }, base, connectTimeoutMs = 3_000, readTimeoutMs = 5_000)

    @Test fun aRedirectedPostIsSentOnceAndReportedAsOneClearFrenchError() = runBlocking {
        for (code in listOf(307, 302)) {
            seen.clear()
            redirectCode = code
            val r = transport().request("POST", "/repos/acme/shop/pulls", """{"title":"T","head":"h","base":"main"}""")
            assertEquals("HTTP $code: exactly one request, nothing followed: $seen", listOf(Seen("POST", "/repos/acme/shop/pulls")), seen.toList())
            assertEquals(code, r.status)
            val message = JSONObject(r.body).getString("message")
            assertEquals(gitHubRedirectMessage(code), message)
            assertTrue(message.contains("redirection (HTTP $code)"))
            assertFalse("no « connection failed » text for a redirect", message.contains("connection"))
            assertFalse("never the token", message.contains(token))
            assertFalse("never the URL", message.contains("127.0.0.1"))
        }
    }

    @Test fun aGetStillFollowsTheRedirect() = runBlocking {
        redirectCode = 302
        val r = transport().request("GET", "/repos/acme/shop", null)
        assertEquals(200, r.status)
        assertEquals(listOf(Seen("GET", "/repos/acme/shop"), Seen("GET", "/moved/repos/acme/shop")), seen.toList())
    }

    @Test fun theDeviceFlowFormIsNotFollowedEither() {
        for (code in listOf(307, 302)) {
            seen.clear()
            redirectCode = code
            try {
                GitHubClient(loginBaseUrl = base).requestDeviceCode("cid")
                fail("a redirected device-flow form must fail")
            } catch (e: Exception) {
                assertEquals(gitHubRedirectMessage(code), e.message)
            }
            assertEquals("HTTP $code: exactly one request: $seen", listOf(Seen("POST", "/login/device/code")), seen.toList())
        }
    }
}
