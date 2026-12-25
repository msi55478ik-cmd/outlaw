package com.jarves.mh.outlaw.tool.net

import com.jarves.mh.outlaw.tool.builtin.AddressGuard
import com.jarves.mh.outlaw.tool.builtin.Hop
import com.jarves.mh.outlaw.tool.builtin.SafeFetcher
import com.jarves.mh.outlaw.tool.web.GuardedUrlConnectionFetcher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MCP1d (RV-MCP1 MUST M1): DNS rebinding. A host answers PUBLIC to the guard's lookup and 127.0.0.1 to every later
 * lookup. The connection must go to the vetted public address only — never to a second answer — on the first hop,
 * on the robots.txt hop and on every redirect hop, for both the built-in « Web » (SafeFetcher) and web_fetch.
 * On mcp1 @2370f3e this cannot even be expressed: the transport took a bare URL and resolved it again (the defect).
 */
class DnsRebindingTest {
    private val pub = InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
    private val pub2 = InetAddress.getByAddress(byteArrayOf(8, 8, 4, 4))
    private val loop = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    /** First lookup of each host → [first]; every later lookup → 127.0.0.1 (the rebinding attacker). */
    private class Rebinder(private val first: Map<String, InetAddress>) : (String) -> List<InetAddress> {
        val calls = CopyOnWriteArrayList<String>()
        override fun invoke(h: String): List<InetAddress> {
            val seen = calls.count { it == h }
            calls += h
            val f = first[h] ?: return listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
            return if (seen == 0) listOf(f) else listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        }
    }

    @Test fun safeFetcherConnectsOnlyToTheVettedAddressIncludingRobots() = runBlocking {
        val dns = Rebinder(mapOf("rebind.example" to pub))
        val seen = CopyOnWriteArrayList<VettedTarget>()
        val f = SafeFetcher({ t, _ -> seen += t; if (t.url.endsWith("/robots.txt")) Hop(404, "", ByteArray(0), false) else Hop(200, "text/plain", "ok".toByteArray(), false) }, dns)
        val r = f.get("https://rebind.example/page", 1000)
        assertTrue("$r", r is SafeFetcher.Result.Ok)
        assertEquals(listOf("rebind.example"), dns.calls.toList())
        assertEquals(2, seen.size) // robots.txt + page, both on the one vetted answer
        seen.forEach { assertEquals(listOf(pub), it.addresses); assertEquals("rebind.example", it.host); assertEquals(443, it.port) }
    }

    @Test fun safeFetcherRedirectToARebindingHostStaysOnItsFirstVettedAnswer() = runBlocking {
        val dns = Rebinder(mapOf("a.example" to pub, "b.example" to pub2))
        val seen = CopyOnWriteArrayList<VettedTarget>()
        val f = SafeFetcher({ t, _ ->
            seen += t
            when {
                t.url.endsWith("/robots.txt") -> Hop(404, "", ByteArray(0), false)
                t.host == "a.example" -> Hop(302, "", ByteArray(0), false, "http://b.example:8080/x")
                else -> Hop(200, "text/plain", "ok".toByteArray(), false)
            }
        }, dns)
        assertTrue(f.get("https://a.example/start", 1000) is SafeFetcher.Result.Ok)
        assertEquals(listOf("a.example", "b.example"), dns.calls.toList())
        assertFalse(seen.any { t -> t.addresses.any { it.isLoopbackAddress } })
        assertEquals(listOf(pub2), seen.last().addresses); assertEquals(8080, seen.last().port)
    }

    @Test fun safeFetcherRefusesARedirectToAHostWhoseFirstAnswerIsPrivate() = runBlocking {
        val dns = Rebinder(mapOf("a.example" to pub)) // c.example: 127.0.0.1 from the start
        val seen = CopyOnWriteArrayList<VettedTarget>()
        val f = SafeFetcher({ t, _ -> seen += t; if (t.url.endsWith("/robots.txt")) Hop(404, "", ByteArray(0), false) else Hop(302, "", ByteArray(0), false, "http://c.example/admin") }, dns)
        assertTrue(f.get("https://a.example/start", 1000) is SafeFetcher.Result.Refused)
        assertFalse(seen.any { it.host == "c.example" })
    }

    /** A loopback HTTP/1.1 server that counts its requests. */
    private class Srv(val handler: (Srv, String) -> String) : AutoCloseable {
        val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port get() = socket.localPort
        val requests = CopyOnWriteArrayList<String>()
        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val s = runCatching { socket.accept() }.getOrNull() ?: break
                    runCatching {
                        s.use { c ->
                            val rd = c.getInputStream().bufferedReader()
                            val head = generateSequence { rd.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                            requests += head.joinToString("\n")
                            val path = head.firstOrNull().orEmpty().split(" ").getOrElse(1) { "/" }
                            c.getOutputStream().write(handler(this, path).toByteArray()); c.getOutputStream().flush()
                        }
                    }
                }
            }
        }
        override fun close() = socket.close()
    }

    @Test fun webFetchConnectsOnlyToTheVettedAddressOnEveryHop() {
        Srv { srv, path ->
            if (path == "/start") "HTTP/1.1 302 Found\r\nLocation: http://second.example:${srv.port}/secret\r\nContent-Length: 0\r\n\r\n"
            else "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n\r\nok"
        }.use { s ->
            val dns = Rebinder(mapOf("first.example" to pub, "second.example" to pub2))
            val c = RecordingLoopbackConnector()
            val r = runBlocking { GuardedUrlConnectionFetcher(dns, c).get("http://first.example:${s.port}/start", 1024, emptyMap()) }
            assertEquals(200, r.code); assertEquals("ok", String(r.body))
            assertEquals(listOf("first.example", "second.example"), dns.calls.toList())
            assertEquals(listOf(pub, pub2), c.targets.toList())
            // Host header is the NAME (virtual hosting / SNI unchanged), with the non-default port.
            assertTrue(s.requests[0], s.requests[0].contains("Host: first.example:${s.port}"))
            assertTrue(s.requests[1], s.requests[1].contains("Host: second.example:${s.port}"))
        }
    }

    @Test fun webFetchNeverConnectsWhenTheFirstAnswerIsPrivate() {
        val c = RecordingLoopbackConnector()
        val e = runCatching { runBlocking { GuardedUrlConnectionFetcher(Rebinder(emptyMap()), c).get("http://evil.example/", 1024, emptyMap()) } }.exceptionOrNull()
        assertTrue("$e", e is IOException)
        assertTrue(c.targets.isEmpty())
    }

    @Test fun pinnedHttpParsesChunkedGzipAndRefusesHeaderInjection() {
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write("hello world".toByteArray()) } }.toByteArray()
        val half = gz.size / 2
        val raw = ByteArrayOutputStream().apply {
            write("HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nTransfer-Encoding: chunked\r\nContent-Encoding: gzip\r\n\r\n".toByteArray())
            write("${Integer.toHexString(half)}\r\n".toByteArray()); write(gz, 0, half); write("\r\n".toByteArray())
            write("${Integer.toHexString(gz.size - half)};x=y\r\n".toByteArray()); write(gz, half, gz.size - half); write("\r\n0\r\n\r\n".toByteArray())
        }.toByteArray()
        val r = PinnedHttp.read(ByteArrayInputStream(raw), 1024)
        assertEquals(200, r.code); assertEquals("hello world", String(r.body)); assertFalse(r.truncated)
        val cut = PinnedHttp.read(ByteArrayInputStream("HTTP/1.0 200 OK\r\nContent-Length: 10\r\n\r\n0123456789".toByteArray()), 4)
        assertEquals("0123", String(cut.body)); assertTrue(cut.truncated)
        val redirect = PinnedHttp.read(ByteArrayInputStream("HTTP/1.1 301 Moved\r\nLocation: /next\r\n\r\n".toByteArray()), 4)
        assertEquals("/next", redirect.location)
        val t = VettedTarget("https://h.example/a?b=1", URI("https://h.example/a?b=1"), "h.example", 443, listOf(pub))
        val req = PinnedHttp.request(t, mapOf("X-A" to "1"))
        assertTrue(req, req.startsWith("GET /a?b=1 HTTP/1.1\r\n") && req.contains("Host: h.example\r\n") && req.contains("X-A: 1\r\n"))
        assertTrue(runCatching { PinnedHttp.request(t, mapOf("X-A" to "1\r\nX-Evil: 2")) }.exceptionOrNull() is IOException)
    }

    @Test fun addressGuardJudgesEmbeddedAndDocumentationAddresses() {
        val dns: (String) -> List<InetAddress> = { listOf(InetAddress.getByName(it)) }
        for (h in listOf("192.0.2.1", "198.51.100.7", "203.0.113.9", "192.88.99.1", "[::7f00:1]", "[::a00:1]", "[2002:c0a8:101::1]", "[2002:7f00:1::]")) {
            assertTrue(h, AddressGuard.check("http://$h/", dns) != null)
        }
        for (h in listOf("93.184.216.34", "[2002:5db8:d822::1]", "[2606:4700::1111]")) {
            assertEquals(h, null, AddressGuard.check("http://$h/", dns))
        }
    }

    @Test fun vettedTargetCarriesPortAndOnlyTheCheckedAddresses() {
        val n = AtomicInteger()
        val v = AddressGuard.vet("http://x.example:8443/p") { n.incrementAndGet(); listOf(pub, pub2) }
        assertTrue(v is AddressGuard.Vetted.Ok)
        val t = (v as AddressGuard.Vetted.Ok).target
        assertEquals(8443, t.port); assertEquals(listOf(pub, pub2), t.addresses); assertEquals(1, n.get())
        assertTrue(AddressGuard.vet("http://x.example/") { listOf(pub, loop) } is AddressGuard.Vetted.Refused)
    }
}
