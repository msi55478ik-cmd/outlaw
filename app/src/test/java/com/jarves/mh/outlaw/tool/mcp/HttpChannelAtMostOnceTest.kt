package com.jarves.mh.outlaw.tool.mcp

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MCPFIX-a/b (PHONESIM3-b): a POST the MCP server may act on goes out at most once. When the connection drops after
 * the server read the request but before its status line, the HTTP stack must not re-send it (the JDK's
 * HttpURLConnection does, silently, for a buffered body): the caller gets one clear error, the server saw one
 * request, and the next call on the same channel still works.
 */
class HttpChannelAtMostOnceTest {
    private val requests = AtomicInteger()
    private val methods = CopyOnWriteArrayList<String>()
    private val lengths = CopyOnWriteArrayList<String?>()
    private val chunked = CopyOnWriteArrayList<Boolean>()
    /** Which request numbers (1-based) get a hard reset (RST) after the server has read them whole. */
    @Volatile private var resetRequests: Set<Int> = emptySet()

    /** A tiny HTTP/1.1 server on 127.0.0.1, one request per connection. */
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val serving = Thread {
        while (!server.isClosed) {
            val sock = try { server.accept() } catch (e: java.io.IOException) { break }
            try {
                val inp = sock.getInputStream().bufferedReader()
                var len = 0
                var isChunked = false
                var lenHeader: String? = null
                while (true) {
                    val line = inp.readLine() ?: break
                    if (line.isEmpty()) break
                    val k = line.substringBefore(':').trim().lowercase(); val v = line.substringAfter(':').trim()
                    if (k == "content-length") { len = v.toInt(); lenHeader = v }
                    if (k == "transfer-encoding" && v.lowercase().contains("chunked")) isChunked = true
                }
                val body = CharArray(len).also { var off = 0; while (off < len) { val n = inp.read(it, off, len - off); if (n < 0) break; off += n } }
                val msg = JSONObject(String(body))
                val n = requests.incrementAndGet()
                methods += msg.optString("method"); lengths += lenHeader; chunked += isChunked
                if (n in resetRequests) {
                    // The tool "ran" (the request was read whole), then the connection dies before any response byte.
                    sock.setSoLinger(true, 0)
                    sock.close()
                    continue
                }
                val out = sock.getOutputStream()
                if (!msg.has("id")) {
                    out.write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    val answer = JSONObject().put("jsonrpc", "2.0").put("id", msg.opt("id"))
                        .put("result", JSONObject().put("ran", n)).toString().toByteArray()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(answer)
                }
                out.flush()
                sock.close()
            } catch (e: Exception) {
                runCatching { sock.close() }
            }
        }
    }.apply { isDaemon = true; start() }

    private val secret = "sk-MCPFIX-SECRET-0123456789"
    private val url = "http://127.0.0.1:${server.localPort}/mcp?key=$secret"

    private fun call(id: Int) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "tools/call")
        .put("params", JSONObject().put("name", "delete_file").put("arguments", JSONObject().put("path", "/notes/$id.md")))

    @After fun tearDown() { server.close() }

    @Test fun aResetBeforeTheStatusLine_isSentOnce_isOneClearError_andTheNextCallWorks() = runBlocking {
        resetRequests = setOf(1)
        val ch = HttpChannel(url, mapOf("Authorization" to "Bearer $secret"))
        ch.send(call(7))
        val first = withTimeout(15_000) { ch.incoming.receive() }
        Thread.sleep(300) // any silent re-send would have reached the server by now
        assertEquals("the server must see the tools/call once, never a silent second POST", 1, requests.get())
        assertNull("a cut call must not come back as a success: $first", first.optJSONObject("result"))
        assertEquals(7, first.optInt("id"))
        val message = first.optJSONObject("error")?.optString("message").orEmpty()
        assertTrue(first.toString(), message.contains("not repeated"))
        assertFalse("the error never carries a secret: $message", message.contains("MCPFIX-SECRET"))
        assertFalse("the error never carries the URL: $message", message.contains("127.0.0.1"))

        ch.send(call(8))
        val second = withTimeout(15_000) { ch.incoming.receive() }
        assertEquals(8, second.optInt("id"))
        assertEquals(second.toString(), 2, second.optJSONObject("result")?.optInt("ran"))
        assertEquals(2, requests.get())
        assertEquals(listOf("tools/call", "tools/call"), methods.toList())
        ch.close()
    }

    @Test fun aNormalCallAndANotification_goOutOnceWithAFixedLengthBody() = runBlocking {
        val ch = HttpChannel(url)
        val c = call(1)
        ch.send(c)
        val answer = withTimeout(15_000) { ch.incoming.receive() }
        assertEquals(answer.toString(), 1, answer.optJSONObject("result")?.optInt("ran"))
        ch.send(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"))
        assertEquals(2, requests.get())
        assertEquals(c.toString().toByteArray().size.toString(), lengths[0])
        assertNotNull(lengths[1])
        assertEquals(listOf(false, false), chunked.toList())
        ch.close()
    }
}
