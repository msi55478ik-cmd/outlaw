package com.jarves.mh.outlaw.tool.web

import com.jarves.mh.outlaw.tool.net.RecordingLoopbackConnector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** MCP1b: web_fetch's fetcher refuses private/loopback targets on the first hop AND on every redirect hop. */
class WebFetchGuardTest {
    /** A tiny loopback HTTP/1.0 server: [handler] maps the request path to a raw response. */
    private class Srv(handler: (Srv, String) -> String) {
        val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port get() = socket.localPort
        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val s = runCatching { socket.accept() }.getOrNull() ?: break
                    runCatching {
                        s.use { c ->
                            val line = c.getInputStream().bufferedReader().readLine().orEmpty()
                            val path = line.split(" ").getOrElse(1) { "/" }
                            c.getOutputStream().write(handler(this, path).toByteArray()); c.getOutputStream().flush()
                        }
                    }
                }
            }
        }
        fun stop() = socket.close()
    }
    private fun ok() = "HTTP/1.0 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 6\r\n\r\nsecret"
    private val publicAddr = InetAddress.getByAddress(byteArrayOf(93, (184).toByte(), (216).toByte(), 34))

    @Test fun loopbackTargetIsRefused() {
        val s = Srv { _, _ -> ok() }
        try {
            val e = runCatching { runBlocking { UrlConnectionFetcher.get("http://127.0.0.1:${s.port}/", 1024, emptyMap()) } }.exceptionOrNull()
            assertTrue("loopback must be refused before connecting, got $e", e is IOException && e.message.orEmpty().contains("private"))
        } finally { s.stop() }
    }

    @Test fun redirectIntoLoopbackIsRefused() {
        val s = Srv { srv, path ->
            if (path == "/secret") ok() else "HTTP/1.0 302 Found\r\nLocation: http://localhost:${srv.port}/secret\r\nContent-Length: 0\r\n\r\n"
        }
        try {
            // The first host "resolves" as public (fake), the redirect target resolves for real to loopback.
            val f = GuardedUrlConnectionFetcher({ h -> if (h == "127.0.0.1") listOf(publicAddr) else InetAddress.getAllByName(h).toList() }, RecordingLoopbackConnector())
            val e = runCatching { runBlocking { f.get("http://127.0.0.1:${s.port}/start", 1024, emptyMap()) } }.exceptionOrNull()
            assertTrue("the redirect hop must be re-checked, got $e", e is IOException && e.message.orEmpty().contains("localhost"))
        } finally { s.stop() }
    }

    @Test fun publicTargetStillFetches() {
        val s = Srv { _, _ -> ok() }
        try {
            val c = RecordingLoopbackConnector()
            val f = GuardedUrlConnectionFetcher({ listOf(publicAddr) }, c)
            val r = runBlocking { f.get("http://127.0.0.1:${s.port}/", 1024, emptyMap()) }
            assertEquals(200, r.code); assertEquals("secret", String(r.body))
            assertEquals(listOf(publicAddr), c.targets.toList())
        } finally { s.stop() }
    }

    @Test fun nonWebSchemeAndCredentialsAreRefused() {
        val f = GuardedUrlConnectionFetcher(resolve = { listOf(publicAddr) })
        listOf("file:///etc/passwd", "http://user:pw@example.com/").forEach { u ->
            val e = runCatching { runBlocking { f.get(u, 1024, emptyMap()) } }.exceptionOrNull()
            assertTrue("$u must be refused, got $e", e is IOException)
        }
    }
}
