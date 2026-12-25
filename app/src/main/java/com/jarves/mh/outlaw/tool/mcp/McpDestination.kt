package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.outlaw.vault.SecretHandle
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/**
 * MCPX-A4-b (ROOT addition 18:42Z, Rakazo-style): a remote MCP destination is checked and pinned before any byte (and any
 * vault key) leaves. The host is resolved ONCE; every address must be public unless the person added that server
 * themselves ([allowPrivate]: a Réglages/agy entry such as the Blender LAN one); the connection then goes to that same
 * address (HTTP: the IP with the original Host; HTTPS: the host name with platform SNI and certificate checks, the
 * connected peer re-vetted before the handshake — FINAL-b/FINAL-d; only the TCP connect precedes the check), so a DNS rebind between the check and the request cannot
 * redirect the key.
 */
object McpDestination {
    data class Pinned(val scheme: String, val host: String, val port: Int, val address: InetAddress) {
        override fun toString() = "Pinned($scheme://$host:$port -> ${address.hostAddress})"
    }

    /** ENG-R: why a destination was refused, so a caller (Rakazo's « Tester ») can word it without parsing the message. */
    enum class Kind { INVALID, SCHEME, UNRESOLVABLE, PRIVATE, REBIND }

    class Refused(message: String, val kind: Kind = Kind.INVALID) : McpException(message)

    /**
     * FX111b (DEV11 item 2): the private-address refusal. The core text is English and names « Settings » (it used to name the
     * French « Réglages » in every language); the screens rewrite it in the phone's language with that language's own
     * settings-screen title ([PrivateRefusal] + ui.tools.localizedMcpText). Producer and matcher live side by side.
     */
    fun privateRefusal(host: String, address: String) =
        "$host resolves to a private or local address ($address); only a server you added yourself in Settings may use one"

    data class PrivateRefusal(val host: String, val address: String, val range: IntRange)

    private val PRIVATE_REFUSAL = Regex("""(\S+) resolves to a private or local address \(([^()]*)\); only a server you added yourself in Settings may use one""")

    fun findPrivateRefusal(text: String): PrivateRefusal? =
        PRIVATE_REFUSAL.find(text)?.let { PrivateRefusal(it.groupValues[1], it.groupValues[2], it.range) }

    @Volatile var resolver: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }

    fun pin(url: String, allowPrivate: Boolean, resolve: (String) -> List<InetAddress> = resolver): Pinned {
        val u = runCatching { URL(url) }.getOrNull() ?: throw Refused("invalid MCP URL", Kind.INVALID)
        val scheme = u.protocol.lowercase()
        if (scheme != "http" && scheme != "https") throw Refused("MCP URL must be http(s)", Kind.SCHEME)
        val host = u.host.trim('[', ']').ifEmpty { throw Refused("MCP URL has no host", Kind.INVALID) }
        // ENG-R: the reserved « .invalid » names (RFC 6761 §6.4) never resolve; refuse them before any lookup, so a DNS that
        // answers every name (captive portals, some carrier resolvers) cannot turn one into a reachable address.
        val bare = host.lowercase().trimEnd('.')
        if (bare == "invalid" || bare.endsWith(".invalid")) throw Refused("cannot resolve $host", Kind.UNRESOLVABLE)
        val port = if (u.port > 0) u.port else u.defaultPort
        val all = runCatching { resolve(host) }.getOrElse { throw Refused("cannot resolve $host", Kind.UNRESOLVABLE) }
        if (all.isEmpty()) throw Refused("cannot resolve $host", Kind.UNRESOLVABLE)
        if (!allowPrivate) all.firstOrNull { !isPublic(it) }?.let {
            throw Refused(privateRefusal(host, it.hostAddress.orEmpty()), Kind.PRIVATE)
        }
        return Pinned(scheme, host, port, all.first())
    }

    /**
     * A5 (2.1 security audit): a `vault:` handle (a Coffre key) or an OAuth token is resolved into a header only when it
     * cannot cross the internet in clear text: over `https://`, or over `http://` to a loopback or private address (the
     * person's own LAN / Tailscale server, which only a server THEY added may reach — [pin]'s allowPrivate). A public
     * `http://` destination — by the pinned address, or by the URL's literal host when there is no pin; a host NAME with
     * no pin counts as public — throws before the value is ever looked up.
     */
    private val SECRET_HEADER = Regex("""(?i)authorization|cookie|token|secret|password|passwd|api[-_]?key|(^|[-_])key$""")

    /**
     * R1 S11: the headers carry a secret, either as a vault handle or as a literal typed into a header whose NAME says
     * it is one (`Authorization: Bearer sk-…`, `X-API-Key`, `Cookie`…). [requireTlsForSecrets] then applies.
     */
    fun carriesSecret(headers: Map<String, String>): Boolean =
        headers.any { (k, v) -> SecretHandle.PREFIX in v || (v.isNotBlank() && SECRET_HEADER.containsMatchIn(k)) }

    fun requireTlsForSecrets(url: String, pin: Pinned?) {
        val u = runCatching { URL(url) }.getOrNull() ?: throw McpException("invalid MCP URL")
        if (u.protocol.lowercase() == "https") return
        val host = u.host.removePrefix("[").removeSuffix("]")
        val literal = if (host.isNotEmpty() && (host.all { it.isDigit() || it == '.' } || ':' in host)) runCatching { InetAddress.getByName(host) }.getOrNull() else null
        val addr = pin?.address ?: literal
        if (addr == null || isPublic(addr)) {
            throw McpException(
                "refused: this MCP server is reached over plain http:// on the internet, so its key would travel unencrypted; " +
                    "use its https:// address (a key is sent over http:// only to your own local or Tailscale server)",
            )
        }
    }

    fun isPublic(a: InetAddress): Boolean {
        if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val b = a.address
        if (a is Inet4Address) {
            val o0 = b[0].toInt() and 0xff; val o1 = b[1].toInt() and 0xff
            if (o0 == 0 || o0 == 10 || o0 == 127 || o0 >= 224) return false
            if (o0 == 100 && o1 in 64..127) return false // CGNAT
            if (o0 == 169 && o1 == 254) return false
            if (o0 == 172 && o1 in 16..31) return false
            if (o0 == 192 && o1 == 168) return false
            if (o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 0) return false
            if (o0 == 198 && (o1 == 18 || o1 == 19)) return false
            return true
        }
        if (a is Inet6Address) {
            val h = b[0].toInt() and 0xff
            if (h and 0xfe == 0xfc) return false // fc00::/7 unique local
            if (h == 0xfe && (b[1].toInt() and 0xc0) == 0x80) return false // fe80::/10
            // NET11-b (RV-FINALB SHOULD-3): 64:ff9b:1::/48 is local-use NAT64 (RFC 8215), never globally reachable.
            if (u(b, 0) == 0x00 && u(b, 1) == 0x64 && u(b, 2) == 0xff && u(b, 3) == 0x9b && u(b, 4) == 0x00 && u(b, 5) == 0x01) return false
            // IPv4 carried inside the IPv6 address (mapped, NAT64, 6to4, Teredo, IPv4-compatible) -> judge every embedded IPv4.
            embeddedIpv4(b)?.let { inner -> return inner.all { isPublic(it) } }
            return true
        }
        return false
    }

    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xff

    /**
     * NET11-b (RV-FINALB SHOULD-3): the IPv4 addresses an IPv6 address carries by a translation or tunnel scheme, or null.
     * On an IPv6-only carrier with DNS64 a name can answer 64:ff9b::10.0.0.5, which the network turns back into 10.0.0.5.
     * - IPv4-mapped ::ffff:0:0/96 and IPv4-compatible ::/96 (:: and ::1 are any-local / loopback, judged before): bits 96-127;
     * - NAT64 well-known 64:ff9b::/96 (RFC 6052): bits 96-127;
     * - 6to4 2002::/16 (RFC 3056): bits 16-47;
     * - Teredo 2001:0::/32 (RFC 4380): the server in bits 32-63 and the client in bits 96-127 XOR 0xffffffff — both judged;
     * - NET11-j (RV-NET11 NIT-1): IPv4-translated ::ffff:0:0:0/96 (RFC 2765 SIIT, since obsoleted by RFC 6145/6052;
     *   the format can still be met on old translators): bits 96-127.
     * Not detectable here: a network-specific NAT64 prefix (RFC 6052 §2.2, discovered per network by RFC 7050 / Pref64).
     * A DNS64 carrier that uses its own prefix hands out an address that looks like plain global IPv6, so it is judged as
     * one; only the well-known 64:ff9b::/96 and the local-use 64:ff9b:1::/48 are recognised.
     */
    fun embeddedIpv4(b: ByteArray): List<InetAddress>? {
        if (b.size != 16) return null
        fun v4(from: Int, xor: Int = 0) = InetAddress.getByAddress(ByteArray(4) { (u(b, from + it) xor xor).toByte() })
        fun zero(r: IntRange) = r.all { u(b, it) == 0 }
        return when {
            zero(0..9) && u(b, 10) == 0xff && u(b, 11) == 0xff -> listOf(v4(12))
            zero(0..7) && u(b, 8) == 0xff && u(b, 9) == 0xff && zero(10..11) -> listOf(v4(12)) // NET11-j: IPv4-translated
            u(b, 0) == 0x00 && u(b, 1) == 0x64 && u(b, 2) == 0xff && u(b, 3) == 0x9b && zero(4..11) -> listOf(v4(12))
            u(b, 0) == 0x20 && u(b, 1) == 0x02 -> listOf(v4(2))
            u(b, 0) == 0x20 && u(b, 1) == 0x01 && u(b, 2) == 0x00 && u(b, 3) == 0x00 -> listOf(v4(4), v4(12, 0xff))
            zero(0..11) -> listOf(v4(12))
            else -> null
        }
    }

    /**
     * Opens [url] on the pinned destination; the caller then sets its headers as usual.
     * HTTP: the pinned IP with the original Host header (no second lookup at all).
     * HTTPS (FINAL-b, real-phone fix): the ORIGINAL host name URL, so the platform does SNI and the default hostname
     * verification exactly as for any HTTPS call (on Android the OkHttp-based HttpsURLConnection re-applies the URL host
     * to the TLS socket, so an IP URL broke SNI/identity on a real phone while JVM tests passed). The anti-rebinding
     * promise is kept by [Guard]: before the TLS handshake (before any request, any key; only the TCP connect precedes it) the address the platform actually
     * connected to must be the pinned one or public — a name that rebinds to a private/local address is refused.
     *
     * NET11-a (RV-FINALB SHOULD-1): both paths ignore the system / Wi-Fi / PAC proxy ([Proxy.NO_PROXY]). Through a proxy
     * the platform would connect to the PROXY (the Guard would vet the proxy's address, and the proxy would resolve the
     * name itself, so a rebind would never be seen). Trade-off: behind a mandatory proxy, remote MCP servers do not connect.
     */
    fun open(url: String, pin: Pinned): HttpURLConnection {
        val u = URL(url)
        if (pin.scheme == "https") {
            val conn = u.openConnection(Proxy.NO_PROXY) as HttpsURLConnection
            conn.sslSocketFactory = Guard(HttpsURLConnection.getDefaultSSLSocketFactory(), pin)
            return conn
        }
        val ip = (pin.address.hostAddress ?: throw Refused("no address for ${pin.host}")).let { if (pin.address is Inet6Address) "[${it.substringBefore('%')}]" else it }
        val target = URL(pin.scheme, ip, pin.port, u.file)
        val conn = target.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        val defaultPort = if (pin.scheme == "https") 443 else 80
        runCatching { conn.setRequestProperty("Host", if (pin.port == defaultPort) pin.host else "${pin.host}:${pin.port}") }
        return conn
    }

    /**
     * True when a socket connected to [peer] may carry this pinned destination's traffic (FINAL-b): the pinned address, any
     * public address (the certificate still has to name the host), or — for a pin that is itself private, which [pin] only
     * returns for a server the person added (allowPrivate) — another private address of that same server (RV-FINALB SHOULD-2).
     */
    fun peerAllowed(peer: InetAddress?, pin: Pinned): Boolean =
        peer != null && (peer == pin.address || isPublic(peer) || !isPublic(pin.address))

    /**
     * FINAL-b: layers TLS (the platform's own, SNI + identity = the host name) over the socket the platform connected,
     * after re-vetting that socket's peer address with [peerAllowed]. A refused peer is closed and nothing is sent.
     */
    class Guard(private val d: SSLSocketFactory, private val pin: Pinned) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = d.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = d.supportedCipherSuites
        private fun <T : Socket> checked(peer: InetAddress?, s: Socket?, make: () -> T): T {
            if (!peerAllowed(peer, pin)) {
                runCatching { s?.close() }
                throw Refused("${pin.host} now resolves to a private or local address (${peer?.hostAddress}); refused before any request was sent", Kind.REBIND)
            }
            return make()
        }
        override fun createSocket(s: Socket, h: String?, port: Int, autoClose: Boolean): Socket =
            checked(s.inetAddress, s) { d.createSocket(s, h ?: pin.host, port, autoClose) }
        override fun createSocket(h: String?, port: Int): Socket =
            d.createSocket(h, port).also { sock -> checked(sock.inetAddress, sock) { sock } }
        override fun createSocket(h: String?, port: Int, la: InetAddress?, lp: Int): Socket =
            d.createSocket(h, port, la, lp).also { sock -> checked(sock.inetAddress, sock) { sock } }
        override fun createSocket(a: InetAddress?, port: Int): Socket = checked(a, null) { d.createSocket(a, port) }
        override fun createSocket(a: InetAddress?, port: Int, la: InetAddress?, lp: Int): Socket = checked(a, null) { d.createSocket(a, port, la, lp) }
    }
}
