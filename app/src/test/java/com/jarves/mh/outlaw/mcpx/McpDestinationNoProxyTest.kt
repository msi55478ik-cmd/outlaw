package com.jarves.mh.outlaw.mcpx

import com.jarves.mh.outlaw.tool.mcp.McpDestination
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * NET11-a (RV-FINALB SHOULD-1): the pinned MCP path never goes through a system / Wi-Fi / PAC proxy. Through one, the
 * platform connects to the proxy (CONNECT host:443 in clear), the Guard vets the proxy's address and the proxy resolves
 * the name itself, so the pin and the rebind check are gone. Here a default ProxySelector points at a local "proxy" that
 * answers 502: nothing may reach it, and the request must reach the pinned server directly (http and https).
 */
class McpDestinationNoProxyTest {
    private val proxyHits = AtomicInteger(0)
    private val targetHits = AtomicInteger(0)
    private val proxy = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val target = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val saved: ProxySelector? = ProxySelector.getDefault()
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }

    private fun serve(sock: ServerSocket, hits: AtomicInteger, answer: String) = Thread {
        while (!sock.isClosed) {
            val s = try { sock.accept() } catch (e: IOException) { break }
            hits.incrementAndGet()
            runCatching {
                s.soTimeout = 2_000
                val buf = ByteArray(4096)
                s.getInputStream().read(buf)
                s.getOutputStream().write(answer.toByteArray())
                s.getOutputStream().flush()
            }
            runCatching { s.close() }
        }
    }.apply { isDaemon = true; start() }

    init {
        serve(proxy, proxyHits, "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
        serve(target, targetHits, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}")
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxy.localPort)))
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        })
    }

    @After fun tearDown() {
        ProxySelector.setDefault(saved)
        runCatching { proxy.close() }
        runCatching { target.close() }
    }

    @Test fun pinnedHttpGoesStraightToThePinnedAddressNotThroughTheProxy() {
        val url = "http://127.0.0.1:${target.localPort}/mcp"
        val pin = McpDestination.pin(url, allowPrivate = true, resolve = resolve)
        val conn = McpDestination.open(url, pin).apply { connectTimeout = 3_000; readTimeout = 3_000 }
        val code = try { conn.responseCode } finally { conn.disconnect() }
        assertEquals("the pinned server answers, not the proxy", 200, code)
        assertEquals("nothing reaches the proxy", 0, proxyHits.get())
        assertEquals(1, targetHits.get())
    }

    @Test fun pinnedHttpsConnectsToThePinnedServerItselfNotThroughTheProxy() {
        // The local "server" speaks no TLS, so the handshake fails; what matters is WHERE the socket went.
        val url = "https://localhost:${target.localPort}/mcp"
        val pin = McpDestination.pin(url, allowPrivate = true, resolve = resolve)
        val conn = McpDestination.open(url, pin).apply { connectTimeout = 3_000; readTimeout = 3_000 }
        val outcome = runCatching { conn.responseCode }
        conn.disconnect()
        assertTrue("no TLS server here, the call must fail", outcome.isFailure)
        assertEquals("no CONNECT to the proxy", 0, proxyHits.get())
        assertEquals("the socket went to the pinned server", 1, targetHits.get())
    }
}
