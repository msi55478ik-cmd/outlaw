package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.provider.codec.HttpCall
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.zip.GZIPOutputStream

/**
 * Network settings of the native engine (HA 75 « Réglages réseau », NATIVE_HARNESS §7.1). Defaults are tuned for slow,
 * flaky 4G: a short connect timeout (fail fast and retry), a longer idle read timeout (thinking models may stay quiet
 * for a while between SSE chunks; Anthropic pings, Gemini does not), gzip answers, request bodies gzipped only where
 * the vendor is known to accept it.
 */
data class NetConfig(
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 60_000,
    /** HTTP or SOCKS proxy (« Proxy »), host:port; null = direct. */
    val proxy: ProxySetting? = null,
    /** Ask for gzip answers (non-streamed bodies: model lists, errors, cache create). */
    val acceptGzip: Boolean = true,
    /** Gzip request bodies above [gzipMinBytes] for providers in [gzipRequestProviders]. Off by default: unverified per vendor. */
    val gzipRequestProviders: Set<ProviderId> = emptySet(),
    val gzipMinBytes: Int = 4_096,
    /** Error bodies are read up to this size (4G and memory). */
    val maxErrorBodyBytes: Int = 16_384,
    /** Gemini explicit cache: create one when the stable prefix is at least this many chars (~4 chars per token). */
    val geminiCacheMinChars: Int = 16_384,
    val geminiCacheTtlSeconds: Int = 600,
    /**
     * Prefer IPv4 / a DNS-over-HTTPS resolver (« IPv4 seul », « DNS sécurisé »). Read by [DohResolver] for Diagnostics;
     * routing the model connection itself through it needs a socket-level hook that HttpURLConnection lacks (open item).
     */
    val ipv4Only: Boolean = false,
    val dohUrl: String? = null,
)

data class ProxySetting(val type: Proxy.Type, val host: String, val port: Int) {
    fun toProxy(): Proxy = Proxy(type, InetSocketAddress.createUnresolved(host, port))

    companion object {
        /** Parses « http://host:port » or « socks5://host:port » or « host:port » (HTTP). */
        fun parse(text: String): ProxySetting? {
            val t = text.trim()
            if (t.isEmpty()) return null
            val type = if (t.startsWith("socks", ignoreCase = true)) Proxy.Type.SOCKS else Proxy.Type.HTTP
            val hostPort = t.substringAfter("://")
            val host = hostPort.substringBeforeLast(':').trim('[', ']')
            val port = hostPort.substringAfterLast(':', "").trimEnd('/').toIntOrNull() ?: return null
            if (host.isEmpty() || port !in 1..65535) return null
            return ProxySetting(type, host, port)
        }
    }
}

/** An HTTP answer: lowercase header names, the body stream (counted), and [close] which aborts the connection. */
class HttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: InputStream,
    /** Request bytes put on the wire (after gzip), for the data meter. */
    val bytesSent: Long = 0,
    private val onClose: () -> Unit,
) : Closeable {
    @Volatile private var closed = false

    override fun close() {
        if (closed) return
        closed = true
        runCatching { body.close() }
        runCatching(onClose)
    }

    fun header(name: String): String? = headers[name.lowercase()]
}

/** Sends one [HttpCall]. Implementations must make [HttpResponse.close] abort a blocked read (cancellation). */
fun interface HttpTransport {
    @Throws(IOException::class)
    fun open(call: HttpCall, net: NetConfig, gzipBody: Boolean): HttpResponse
}

/** Counts bytes read, for the data meter (« data du jour »). */
class CountingInputStream(input: InputStream) : FilterInputStream(input) {
    @Volatile var count: Long = 0
        private set

    override fun read(): Int = super.read().also { if (it >= 0) count++ }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
}

/** The app's own HTTP stack (HttpURLConnection; no new dependency). Android transparently gunzips answers. */
class UrlConnectionTransport : HttpTransport {
    override fun open(call: HttpCall, net: NetConfig, gzipBody: Boolean): HttpResponse {
        val url = URI.create(call.url).toURL()
        val conn = (net.proxy?.let { url.openConnection(it.toProxy()) } ?: url.openConnection()) as HttpURLConnection
        conn.connectTimeout = net.connectTimeoutMs
        conn.readTimeout = net.readTimeoutMs
        conn.requestMethod = call.method
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        call.headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (net.acceptGzip && call.headers.keys.none { it.equals("accept-encoding", true) }) conn.setRequestProperty("Accept-Encoding", "gzip")
        val body = call.body?.toByteArray(Charsets.UTF_8)
        var sentBytes = 0L
        if (body != null) {
            val payload = if (gzipBody) gzip(body).also { conn.setRequestProperty("Content-Encoding", "gzip") } else body
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(payload.size)
            conn.outputStream.use { it.write(payload) }
            sentBytes = payload.size.toLong()
        }
        val status = conn.responseCode
        val headers = conn.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(",") }
        val raw = if (status >= 400) conn.errorStream ?: ByteArrayInputStream(ByteArray(0)) else conn.inputStream
        return HttpResponse(status, headers, raw, sentBytes + call.url.length + 400) { conn.disconnect() }
    }

    companion object {
        fun gzip(bytes: ByteArray): ByteArray = ByteArrayOutputStream(bytes.size / 3 + 64).also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()
    }
}

/**
 * DNS-over-HTTPS lookups (JSON API: https://developers.google.com/speed/public-dns/docs/doh/json ,
 * https://developers.cloudflare.com/1.1.1.1/encryption/dns-over-https/make-api-requests/dns-json/ ) for the
 * Diagnostics « Réseau » probe and the « DNS sécurisé » setting: tells the person whether the API hosts resolve when
 * the phone's resolver (or PRoot's UDP path) does not.
 */
class DohResolver(private val transport: HttpTransport, private val net: NetConfig) {
    fun resolve(host: String, ipv6: Boolean = false): List<String> {
        val base = net.dohUrl ?: DEFAULT
        val call = HttpCall("GET", "$base?name=$host&type=${if (ipv6) "AAAA" else "A"}", mapOf("accept" to "application/dns-json"), null)
        transport.open(call, net, false).use { r ->
            if (r.status != 200) return emptyList()
            val text = r.body.readBytes().toString(Charsets.UTF_8)
            val answers = runCatching { org.json.JSONObject(text).optJSONArray("Answer") }.getOrNull() ?: return emptyList()
            val want = if (ipv6) 28 else 1
            return (0 until answers.length()).mapNotNull { i -> answers.optJSONObject(i)?.takeIf { it.optInt("type") == want }?.optString("data") }
        }
    }

    companion object {
        const val DEFAULT = "https://dns.google/resolve"
    }
}
