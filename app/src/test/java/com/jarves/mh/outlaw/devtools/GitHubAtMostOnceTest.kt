package com.jarves.mh.outlaw.devtools

import com.jarves.mh.network.GitHubClient
import com.jarves.mh.outlaw.tool.ToolTestKit
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * GHFIX-a/b/d (RV-MCPFIX SHOULD-1): a GitHub POST (PR creation, comment, reply, review request, device-flow form) goes
 * out at most once. When the connection drops after GitHub read the request but before its status line, the HTTP
 * stack must not re-send it (the JDK's HttpURLConnection does, silently, for a buffered body): the caller gets one
 * clear error without the token or the URL, the server saw exactly one request, and the next call still works.
 */
class GitHubAtMostOnceTest {
    data class Seen(val method: String, val path: String, val length: String?, val chunked: Boolean, val auth: String?, val body: String)

    private val seen = CopyOnWriteArrayList<Seen>()
    /** Which request numbers (1-based) get a hard reset (RST) after the server has read them whole. */
    @Volatile private var resetRequests: Set<Int> = emptySet()
    private val token = "ghp_GHFIXSECRET0123456789abcdefghijklmnop"

    /** One request per connection; bytes, not chars (Content-Length counts UTF-8 bytes). */
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val serving = Thread {
        while (!server.isClosed) {
            val sock = try { server.accept() } catch (e: IOException) { break }
            try { serve(sock) } catch (e: Exception) { runCatching { sock.close() } }
        }
    }.apply { isDaemon = true; start() }

    private fun serve(sock: Socket) {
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
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val h = line()
            if (h.isEmpty()) break
            headers[h.substringBefore(':').trim().lowercase()] = h.substringAfter(':').trim()
        }
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        val body = ByteArray(len).also { var off = 0; while (off < len) { val n = input.read(it, off, len - off); if (n < 0) break; off += n } }
        seen += Seen(
            first.getOrElse(0) { "" }, first.getOrElse(1) { "" }, headers["content-length"],
            headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true, headers["authorization"], String(body, Charsets.UTF_8),
        )
        if (seen.size in resetRequests) {
            // GitHub "acted" (the request was read whole), then the connection dies before any response byte.
            sock.setSoLinger(true, 0)
            sock.close()
            return
        }
        val path = first.getOrElse(1) { "" }
        val (code, answer) = when {
            path.startsWith("/login/device/code") -> 200 to """{"device_code":"dc1","user_code":"ABCD-1234","verification_uri":"https://github.com/login/device","expires_in":900,"interval":5}"""
            path.startsWith("/login/oauth/access_token") -> 200 to """{"error":"authorization_pending"}"""
            headers["authorization"] != "Bearer $token" -> 401 to """{"message":"Bad credentials"}"""
            path == "/repos/acme/shop/pulls" -> 201 to """{"number":42,"html_url":"https://github.com/acme/shop/pull/42"}"""
            path == "/repos/acme/shop/issues/42/comments" -> 201 to """{"html_url":"https://github.com/acme/shop/pull/42#c1"}"""
            path == "/repos/acme/shop/pulls/42/comments/9001/replies" -> 201 to """{"html_url":"https://github.com/acme/shop/pull/42#r1"}"""
            path == "/repos/acme/shop/pulls/42/requested_reviewers" -> 201 to "{}"
            else -> 404 to """{"message":"Not Found"}"""
        }
        val bytes = answer.toByteArray()
        val out = sock.getOutputStream()
        out.write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(bytes)
        out.flush()
        sock.close()
    }

    private val base = "http://127.0.0.1:${server.localPort}"
    private val kit = ToolTestKit()
    private var useToken: String? = token
    private val tool = GitHubTool { RestGitHubTransport({ useToken }, base) }

    init {
        File(kit.project, ".git").mkdirs()
        File(kit.project, ".git/config").writeText("[core]\n\tbare = false\n[remote \"origin\"]\n\turl = git@github.com:acme/shop.git\n\tfetch = +refs/heads/*:refs/remotes/origin/*\n")
        File(kit.project, ".git/HEAD").writeText("ref: refs/heads/fix-cart\n")
    }

    @After fun tearDown() { server.close(); kit.close() }

    private fun assertClean(text: String) {
        assertFalse("the error never carries the token: $text", text.contains("GHFIXSECRET"))
        assertFalse("the error never carries the URL: $text", text.contains("127.0.0.1"))
    }

    @Test fun aResetBeforeTheStatusLine_createsThePrOnce_isOneClearError_andTheNextCallWorks() = runBlocking {
        resetRequests = setOf(1)
        val out = tool.run(kit.call("github", "action" to "create_pr", "title" to "Fix cart", "base" to "main"), kit.context)
        Thread.sleep(300) // any silent re-send would have reached the server by now
        assertEquals("GitHub must see the PR creation once, never a silent second POST: $seen", 1, seen.size)
        assertTrue("a cut PR creation must not come back as a success: ${out.content}", out.isError)
        assertFalse(out.content, out.content.contains("created PR"))
        assertTrue(out.content, out.content.contains("not repeated"))
        assertClean(out.content)

        val next = tool.run(kit.call("github", "action" to "comment", "number" to 42, "body" to "Ready for review"), kit.context)
        assertFalse(next.content, next.isError)
        assertEquals(2, seen.size)
        assertEquals(listOf("POST /repos/acme/shop/pulls", "POST /repos/acme/shop/issues/42/comments"), seen.map { "${it.method} ${it.path}" })
    }

    @Test fun everyActionWithABody_goesOutOnceWithTheExactUtf8LengthAndNoChunking() = runBlocking {
        val text = "Corrigé — prêt à fusionner ✓"
        val calls = listOf(
            kit.call("github", "action" to "create_pr", "title" to "Réparer le panier", "base" to "main", "body" to text),
            kit.call("github", "action" to "comment", "number" to 42, "body" to text),
            kit.call("github", "action" to "reply_review_comment", "number" to 42, "comment_id" to 9001, "body" to text),
            kit.call("github", "action" to "request_review", "number" to 42, "reviewers" to JSONArray(listOf("octocat"))),
        )
        for (c in calls) {
            val out = tool.run(c, kit.context)
            assertFalse(out.content, out.isError)
        }
        assertEquals(seen.toString(), 4, seen.size)
        seen.forEach { s ->
            assertEquals(s.toString(), "POST", s.method)
            assertFalse("a fixed-length body, not chunked: $s", s.chunked)
            assertEquals(s.toString(), s.body.toByteArray(Charsets.UTF_8).size.toString(), s.length)
            assertEquals("Bearer $token", s.auth)
        }
        assertEquals(text, JSONObject(seen[1].body).getString("body"))
        assertEquals(text, JSONObject(seen[2].body).getString("body"))
    }

    @Test fun aWrongTokenOnAPost_isStillA401WithItsHint_sentOnce() = runBlocking {
        useToken = "ghp_wrong"
        val out = tool.run(kit.call("github", "action" to "comment", "number" to 42, "body" to "hi"), kit.context)
        assertTrue(out.content, out.isError)
        assertTrue(out.content, out.content.contains("401") && out.content.contains("Clés & moteurs"))
        assertEquals(1, seen.size)
    }

    @Test fun theDeviceFlowForm_isPostedOnce_onAReset_andTheNextPostWorks() {
        resetRequests = setOf(1)
        val client = GitHubClient(loginBaseUrl = base)
        try {
            client.requestDeviceCode("Iv1.client")
            fail("a cut device-code request must not come back as a success")
        } catch (e: IOException) {
            val m = e.message.orEmpty()
            assertTrue(m, m.contains("not repeated"))
            assertClean(m)
        }
        Thread.sleep(300)
        assertEquals("the device-code form goes out once: $seen", 1, seen.size)
        assertEquals("ABCD-1234", client.requestDeviceCode("Iv1.client").userCode)
        assertTrue(client.pollDeviceToken("Iv1.client", "dc1") is com.jarves.mh.network.GitHubTokenPoll.Pending)
        assertEquals(3, seen.size)
        seen.forEach { s ->
            assertFalse(s.toString(), s.chunked)
            assertEquals(s.toString(), s.body.toByteArray(Charsets.UTF_8).size.toString(), s.length)
        }
    }
}
