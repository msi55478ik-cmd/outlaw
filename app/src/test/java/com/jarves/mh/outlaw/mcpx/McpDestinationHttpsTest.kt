package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.mcp.McpDestination
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FINAL-b (real-phone red, Galaxy S23 Android 13, 2026-10-19): the native engine's pinned MCP HTTPS failed on the phone
 * (HttpURLConnection on the IP URL: Android's stack re-applies the URL host to TLS) while the plain path answered.
 * HTTPS now opens the host-name URL (platform SNI + hostname verification) and [McpDestination.Guard] re-vets the
 * connected peer before the handshake, so the anti-rebinding promise holds without the IP URL.
 */
class McpDestinationHttpsTest {
    private val public = InetAddress.getByName("93.184.216.34")
    private val loop = InetAddress.getLoopbackAddress()

    /** A delegate that records every call; the guard must not reach it for a refused peer. */
    private class Recording : SSLSocketFactory() {
        val hosts = mutableListOf<String?>()
        override fun getDefaultCipherSuites(): Array<String> = emptyArray()
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun createSocket(s: Socket, h: String?, port: Int, autoClose: Boolean): Socket { hosts += h; return s }
        override fun createSocket(h: String?, port: Int): Socket = throw AssertionError("not used")
        override fun createSocket(h: String?, port: Int, la: InetAddress?, lp: Int): Socket = throw AssertionError("not used")
        override fun createSocket(a: InetAddress?, port: Int): Socket = throw AssertionError("not used")
        override fun createSocket(a: InetAddress?, port: Int, la: InetAddress?, lp: Int): Socket = throw AssertionError("not used")
    }

    @Test fun httpsOpensTheHostNameUrlBehindTheGuard() {
        val pin = McpDestination.Pinned("https", "mcp.example.com", 443, public)
        val conn = McpDestination.open("https://mcp.example.com/mcp", pin)
        assertTrue(conn is HttpsURLConnection)
        assertEquals("the URL keeps the host name (SNI + identity by the platform)", "mcp.example.com", conn.url.host)
        assertTrue("TLS goes through the guard", (conn as HttpsURLConnection).sslSocketFactory is McpDestination.Guard)
        assertNull("no Host override on HTTPS", conn.getRequestProperty("Host"))
    }

    @Test fun httpStillGoesToThePinnedAddress() {
        val pin = McpDestination.Pinned("http", "mcp.example.com", 8080, public)
        val conn = McpDestination.open("http://mcp.example.com:8080/mcp", pin)
        assertEquals("plain HTTP still connects to the pinned IP (no second lookup)", "93.184.216.34", conn.url.host)
    }

    @Test fun theGuardRefusesAPrivatePeerBeforeAnyByte() {
        ServerSocket(0, 1, loop).use { server ->
            val raw = Socket(loop, server.localPort)
            val accepted = server.accept().apply { soTimeout = 3_000 }
            val delegate = Recording()
            val guard = McpDestination.Guard(delegate, McpDestination.Pinned("https", "mcp.example.com", 443, public))
            val refused = runCatching { guard.createSocket(raw, "mcp.example.com", server.localPort, true) }.exceptionOrNull()
            assertTrue("a rebind to loopback is refused: $refused", refused is McpDestination.Refused)
            assertTrue("the connected socket is closed", raw.isClosed)
            assertTrue("TLS was never started", delegate.hosts.isEmpty())
            assertEquals("not one byte reached the private address", -1, accepted.getInputStream().read())
            accepted.close()
        }
    }

    @Test fun theGuardLayersTlsOnThePinnedPeerWithTheHostName() {
        ServerSocket(0, 1, loop).use { server ->
            val raw = Socket(loop, server.localPort)
            server.accept().close()
            val delegate = Recording()
            // A server the person added on a local address (allowPrivate pin): its own pinned peer is accepted.
            val guard = McpDestination.Guard(delegate, McpDestination.Pinned("https", "nas.local", 443, loop))
            guard.createSocket(raw, "nas.local", server.localPort, true)
            assertEquals("TLS names the original host", listOf<String?>("nas.local"), delegate.hosts)
            raw.close()
        }
    }

    /** RV-FINALB: through the platform's own HttpsURLConnection (the JDK routes TLS via the layered overload). */
    @Test fun aRebindToLoopbackIsRefusedThroughHttpsUrlConnection() {
        ServerSocket(0, 1, loop).use { server ->
            server.soTimeout = 5_000
            val got = java.util.concurrent.atomic.AtomicInteger(-2)
            val t = Thread {
                runCatching { server.accept().use { a -> a.soTimeout = 3_000; got.set(runCatching { a.getInputStream().read() }.getOrDefault(-3)) } }
            }.apply { start() }
            // "localhost" resolves to loopback on the platform's own lookup, while the pin said public: the rebind case.
            val conn = McpDestination.open("https://localhost:${server.localPort}/mcp", McpDestination.Pinned("https", "localhost", server.localPort, public))
            conn.connectTimeout = 3_000; conn.readTimeout = 3_000
            val failure = runCatching { conn.responseCode }.exceptionOrNull()
            var c: Throwable? = failure
            while (c != null && c !is McpDestination.Refused) c = c.cause
            assertTrue("refused by the guard, got $failure", c is McpDestination.Refused)
            t.join(5_000)
            assertEquals("the loopback server got no byte (closed before TLS)", -1, got.get())
        }
    }

    @Test fun peerRule() {
        val pinPublic = McpDestination.Pinned("https", "a.example", 443, public)
        assertTrue(McpDestination.peerAllowed(public, pinPublic))
        assertTrue("another public address of a CDN is fine (the certificate still names the host)", McpDestination.peerAllowed(InetAddress.getByName("1.1.1.1"), pinPublic))
        assertFalse(McpDestination.peerAllowed(InetAddress.getByName("10.0.0.7"), pinPublic))
        assertFalse(McpDestination.peerAllowed(loop, pinPublic))
        assertFalse(McpDestination.peerAllowed(null, pinPublic))
        assertTrue(McpDestination.peerAllowed(loop, McpDestination.Pinned("https", "nas.local", 443, loop)))
        // RV-FINALB SHOULD-2: a server the person added on the LAN (private pin) may answer on another private address of its own
        assertTrue(McpDestination.peerAllowed(InetAddress.getByName("192.168.1.20"), McpDestination.Pinned("https", "nas.local", 443, InetAddress.getByName("192.168.1.10"))))
    }
}
