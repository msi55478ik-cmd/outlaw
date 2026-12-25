package com.jarves.mh.outlaw.tool.net

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * MCP1d (RV-MCP1 MUST M1, DNS rebinding): a URL whose host was resolved ONCE and whose every address passed the
 * private-address guard. The connection is made to one of [addresses] and nowhere else — there is no second DNS lookup
 * between the check and the connect. [host] stays the name for the Host header, TLS SNI and certificate verification.
 */
class VettedTarget(val url: String, val uri: URI, val host: String, val port: Int, val addresses: List<InetAddress>) {
    val https: Boolean get() = uri.scheme.equals("https", ignoreCase = true)
    /** The same vetted host/port/addresses for another path of the SAME origin (robots.txt): no new lookup. */
    fun sameOrigin(path: String): VettedTarget {
        val u = URI("${uri.scheme}://${uri.rawAuthority}$path")
        return VettedTarget(u.toString(), u, host, port, addresses)
    }
    override fun toString(): String = "$url -> ${addresses.joinToString { it.hostAddress.orEmpty() }}"
}

/** Opens the TCP socket to an address that was already vetted. Injectable: tests map the fake public address to a loopback server and record every target. */
fun interface PinnedConnector {
    fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket
}

object DirectConnector : PinnedConnector {
    override fun connect(address: InetAddress, port: Int, timeoutMs: Int): Socket =
        Socket().apply {
            try { connect(InetSocketAddress(address, port), timeoutMs) } catch (e: IOException) { runCatching { close() }; throw e }
        }
}

data class PinnedResponse(val code: Int, val contentType: String, val body: ByteArray, val truncated: Boolean, val location: String?)

/**
 * A minimal HTTP/1.1 GET over a socket opened to a vetted address (no redirect following: the caller re-vets every hop).
 * https: TLS layered on that socket with SNI = the host name, then the platform hostname verifier on the session
 * (the same check HttpsURLConnection does) — certificate validation is the platform's default trust store, unchanged.
 */
object PinnedHttp {
    private const val MAX_HEADER_BYTES = 64 * 1024

    fun get(
        target: VettedTarget,
        headers: Map<String, String>,
        maxBytes: Int,
        connector: PinnedConnector = DirectConnector,
        connectTimeoutMs: Int = 15_000,
        readTimeoutMs: Int = 30_000,
    ): PinnedResponse {
        require(target.addresses.isNotEmpty()) { "no vetted address" }
        var last: IOException? = null
        var raw: Socket? = null
        for (a in target.addresses) {
            raw = try { connector.connect(a, target.port, connectTimeoutMs) } catch (e: IOException) { last = e; null }
            if (raw != null) break
        }
        val plain = raw ?: throw (last ?: IOException("cannot connect to ${target.host}"))
        try {
            plain.soTimeout = readTimeoutMs
            val sock = if (target.https) tls(plain, target.host, target.port) else plain
            sock.use { s ->
                val out = s.getOutputStream()
                out.write(request(target, headers).toByteArray(Charsets.ISO_8859_1))
                out.flush()
                return read(BufferedInputStream(s.getInputStream()), maxBytes)
            }
        } finally {
            runCatching { plain.close() }
        }
    }

    private fun isIpLiteral(host: String): Boolean = host.contains(':') || host.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))

    private fun tls(plain: Socket, host: String, port: Int): Socket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val s = factory.createSocket(plain, host, port, true) as SSLSocket
        val p = s.sslParameters
        if (!isIpLiteral(host)) runCatching { p.serverNames = listOf(SNIHostName(host)) }
        p.endpointIdentificationAlgorithm = "HTTPS"
        s.sslParameters = p
        s.startHandshake()
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, s.session)) {
            runCatching { s.close() }
            throw SSLPeerUnverifiedException("the certificate does not match $host")
        }
        return s
    }

    internal fun request(target: VettedTarget, headers: Map<String, String>): String {
        val u = target.uri
        val path = (u.rawPath ?: "").ifEmpty { "/" } + (u.rawQuery?.let { "?$it" } ?: "")
        val defaultPort = if (target.https) 443 else 80
        val hostHeader = (if (target.host.contains(':')) "[${target.host}]" else target.host) + (if (target.port != defaultPort) ":${target.port}" else "")
        val all = LinkedHashMap<String, Pair<String, String>>()
        fun put(k: String, v: String) {
            if (k.any { it == '\r' || it == '\n' || it == ':' } || v.any { it == '\r' || it == '\n' }) throw IOException("invalid header $k")
            all[k.lowercase()] = k to v
        }
        put("Host", hostHeader)
        put("User-Agent", "Outlaw/1.0 (Android; coding agent)")
        put("Accept", "*/*")
        headers.forEach { (k, v) -> if (!k.equals("Host", true) && !k.equals("Connection", true) && !k.equals("Accept-Encoding", true)) put(k, v) }
        put("Accept-Encoding", "gzip")
        put("Connection", "close")
        if (path.any { it == '\r' || it == '\n' || it == ' ' }) throw IOException("invalid path")
        return buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            all.values.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
            append("\r\n")
        }
    }

    private fun readLine(i: InputStream, budget: IntArray): String? {
        val b = ByteArrayOutputStream()
        while (true) {
            val c = i.read()
            if (c < 0) return if (b.size() == 0) null else b.toString("ISO-8859-1")
            if (--budget[0] < 0) throw IOException("response headers too large")
            if (c == '\n'.code) return b.toString("ISO-8859-1").trimEnd('\r')
            b.write(c)
        }
    }

    internal fun read(input: InputStream, maxBytes: Int): PinnedResponse {
        val budget = intArrayOf(MAX_HEADER_BYTES)
        var code: Int
        var hdrs: Map<String, String>
        do {
            val status = readLine(input, budget) ?: throw IOException("empty response")
            code = status.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("bad status line")
            val h = LinkedHashMap<String, String>()
            while (true) {
                val l = readLine(input, budget) ?: break
                if (l.isEmpty()) break
                val c = l.indexOf(':')
                if (c > 0) {
                    val k = l.substring(0, c).trim().lowercase(); val v = l.substring(c + 1).trim()
                    h[k] = h[k]?.let { "$it, $v" } ?: v
                }
            }
            hdrs = h
        } while (code in 100..199)
        val type = hdrs["content-type"].orEmpty()
        if (code in 300..399) return PinnedResponse(code, type, ByteArray(0), false, hdrs["location"])
        if (code == 204 || code == 304) return PinnedResponse(code, type, ByteArray(0), false, null)
        var body: InputStream = when {
            hdrs["transfer-encoding"]?.lowercase()?.contains("chunked") == true -> ChunkedInput(input)
            hdrs["content-length"]?.trim()?.toLongOrNull() != null -> LimitedInput(input, hdrs["content-length"]!!.trim().toLong())
            else -> input
        }
        if (hdrs["content-encoding"]?.lowercase()?.trim() == "gzip") body = GZIPInputStream(body)
        val out = ByteArrayOutputStream()
        var truncated = false
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = body.read(buf)
            if (n < 0) break
            val room = maxBytes - out.size()
            if (n > room) { out.write(buf, 0, room.coerceAtLeast(0)); truncated = true; break }
            out.write(buf, 0, n)
        }
        return PinnedResponse(code, type, out.toByteArray(), truncated, null)
    }

    private class LimitedInput(i: InputStream, private var left: Long) : FilterInputStream(i) {
        override fun read(): Int { if (left <= 0) return -1; val c = super.read(); if (c >= 0) left--; return c }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = super.read(b, off, minOf(len.toLong(), left).toInt()); if (n > 0) left -= n; return n
        }
    }

    private class ChunkedInput(private val i: InputStream) : InputStream() {
        private var left = 0L
        private var done = false
        private fun next(): Boolean {
            if (done) return false
            if (left > 0) return true
            val budget = intArrayOf(4096)
            var line = PinnedHttp.readLine(i, budget) ?: return false.also { done = true }
            if (line.isEmpty()) line = PinnedHttp.readLine(i, budget) ?: return false.also { done = true }
            left = line.substringBefore(';').trim().toLongOrNull(16) ?: throw IOException("bad chunk size")
            if (left == 0L) { done = true; return false }
            return true
        }
        override fun read(): Int { if (!next()) return -1; val c = i.read(); if (c >= 0) left--; return c }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!next()) return -1
            val n = i.read(b, off, minOf(len.toLong(), left).toInt()); if (n > 0) left -= n; return n
        }
    }
}
