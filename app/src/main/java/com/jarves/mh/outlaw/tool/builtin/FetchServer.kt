package com.jarves.mh.outlaw.tool.builtin


import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.net.DirectConnector
import com.jarves.mh.outlaw.tool.net.PinnedConnector
import com.jarves.mh.outlaw.tool.net.PinnedHttp
import com.jarves.mh.outlaw.tool.net.VettedTarget
import com.jarves.mh.outlaw.tool.web.HtmlText
import com.jarves.mh.tools.ApprovalKind
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** SSRF guard: only public unicast addresses; loopback, private, link-local, CGNAT, ULA, multicast… are refused. */
object AddressGuard {
    fun isPublic(a: InetAddress): Boolean {
        if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val b = a.address
        if (a is Inet4Address) {
            val o0 = b[0].toInt() and 0xff; val o1 = b[1].toInt() and 0xff
            return when {
                o0 == 0 || o0 == 10 || o0 == 127 || o0 >= 224 -> false
                o0 == 100 && o1 in 64..127 -> false // CGNAT 100.64/10
                o0 == 169 && o1 == 254 -> false
                o0 == 172 && o1 in 16..31 -> false
                o0 == 192 && o1 == 168 -> false
                o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 0 -> false
                o0 == 198 && (o1 == 18 || o1 == 19) -> false
                // MCP1d (RV-MCP1 SHOULD 5): documentation nets and the deprecated 6to4 relay anycast are never a real target.
                o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 2 -> false // 192.0.2/24 TEST-NET-1
                o0 == 198 && o1 == 51 && (b[2].toInt() and 0xff) == 100 -> false // 198.51.100/24 TEST-NET-2
                o0 == 203 && o1 == 0 && (b[2].toInt() and 0xff) == 113 -> false // 203.0.113/24 TEST-NET-3
                o0 == 192 && o1 == 88 && (b[2].toInt() and 0xff) == 99 -> false // 192.88.99/24 6to4 relay
                else -> true
            }
        }
        if (a is Inet6Address) {
            val first = b[0].toInt() and 0xff
            if ((first and 0xfe) == 0xfc) return false // fc00::/7 unique local
            if (first == 0xfe && (b[1].toInt() and 0xc0) == 0x80) return false // fe80::/10
            // ::ffff:a.b.c.d and 64:ff9b::/96 carry an IPv4 address: judge that one.
            val mapped = (0..9).all { b[it].toInt() == 0 } && (b[10].toInt() and 0xff) == 0xff && (b[11].toInt() and 0xff) == 0xff
            val nat64 = (b[0].toInt() and 0xff) == 0 && (b[1].toInt() and 0xff) == 0x64 && (b[2].toInt() and 0xff) == 0xff && (b[3].toInt() and 0xff) == 0x9b
            if (mapped || nat64) return isPublic(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            // MCP1d (RV-MCP1 SHOULD 5): IPv4-compatible ::a.b.c.d (::/96, but not :: or ::1 handled above) and
            // 6to4 2002:AABB:CCDD::/48 embed an IPv4 address — judge the embedded one.
            val compat = (0..11).all { b[it].toInt() == 0 }
            if (compat) return isPublic(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            if ((b[0].toInt() and 0xff) == 0x20 && (b[1].toInt() and 0xff) == 0x02) return isPublic(InetAddress.getByAddress(b.copyOfRange(2, 6)))
        }
        return true
    }

    /** null = the URL may be fetched; else why not. Every address the host resolves to must be public. */
    fun check(url: String, resolve: (String) -> List<InetAddress>): String? = (vet(url, resolve) as? Vetted.Refused)?.reason

    sealed interface Vetted {
        data class Ok(val target: VettedTarget) : Vetted
        data class Refused(val reason: String) : Vetted
    }

    /**
     * MCP1d (RV-MCP1 MUST M1): resolve the host ONCE, require every address to be public, and hand back exactly those
     * addresses. The caller connects to them ([VettedTarget], [PinnedHttp]) — never to the name — so a DNS answer that
     * changes between this check and the connect (rebinding) is never used.
     */
    fun vet(url: String, resolve: (String) -> List<InetAddress>): Vetted {
        val u = runCatching { URI(url) }.getOrNull() ?: return Vetted.Refused("invalid URL")
        val scheme = u.scheme?.lowercase()
        if (scheme !in setOf("http", "https")) return Vetted.Refused("only http and https URLs can be fetched")
        val host = u.host?.trim('[', ']')?.takeIf { it.isNotBlank() } ?: return Vetted.Refused("the URL has no host")
        if (u.userInfo != null) return Vetted.Refused("URLs with credentials are refused")
        val addrs = runCatching { resolve(host) }.getOrNull().orEmpty()
        if (addrs.isEmpty()) return Vetted.Refused("cannot resolve $host")
        if (!addrs.all(::isPublic)) return Vetted.Refused("$host is a private, local or loopback address; refused")
        val port = if (u.port in 1..65535) u.port else if (scheme == "https") 443 else 80
        return Vetted.Ok(VettedTarget(url, u, host, port, addrs.toList()))
    }
}

/** robots.txt (RFC 9309 subset): the group for our agent, else `*`; longest match wins, Allow wins a tie; `*` and `$`. */
class RobotsTxt private constructor(private val rules: List<Pair<Boolean, String>>) {
    fun allowed(path: String): Boolean {
        var best: Pair<Boolean, String>? = null
        for (r in rules) {
            if (r.second.isEmpty()) continue
            if (matches(r.second, path) && (best == null || r.second.length > best.second.length || (r.second.length == best.second.length && r.first))) best = r
        }
        return best?.first ?: true
    }

    private fun matches(pattern: String, path: String): Boolean {
        val anchored = pattern.endsWith("$")
        val body = pattern.removeSuffix("$")
        val rx = body.split('*').joinToString(".*") { Regex.escape(it) }
        return Regex("^$rx${if (anchored) "$" else ""}").containsMatchIn(path)
    }

    companion object {
        val ALLOW_ALL = RobotsTxt(emptyList())

        fun parse(text: String, agent: String = "Outlaw"): RobotsTxt {
            data class Group(val agents: MutableList<String> = ArrayList(), val rules: MutableList<Pair<Boolean, String>> = ArrayList())
            val groups = ArrayList<Group>()
            var cur: Group? = null
            var lastWasAgent = false
            for (raw in text.lineSequence()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val key = line.substringBefore(':').trim().lowercase()
                val value = line.substringAfter(':', "").trim()
                when (key) {
                    "user-agent" -> { if (!lastWasAgent || cur == null) { cur = Group(); groups += cur }; cur.agents += value.lowercase(); lastWasAgent = true }
                    "allow", "disallow" -> { cur?.rules?.add((key == "allow") to value); lastWasAgent = false }
                    else -> lastWasAgent = false
                }
            }
            val mine = groups.filter { g -> g.agents.any { it != "*" && agent.lowercase().contains(it) } }
            val chosen = mine.ifEmpty { groups.filter { "*" in it.agents } }
            return RobotsTxt(chosen.flatMap { it.rules })
        }
    }
}

/**
 * One HTTP hop, redirects NOT followed (so every hop is checked by [AddressGuard]). Injectable for tests.
 * MCP1d: the hop receives the [VettedTarget] (the addresses already checked), never a bare URL to re-resolve.
 */
fun interface HopTransport {
    suspend fun hop(target: VettedTarget, maxBytes: Int): Hop
}

data class Hop(val code: Int, val contentType: String, val body: ByteArray, val truncated: Boolean, val location: String? = null)

/** The real hop: a pinned connection to one of the vetted addresses ([PinnedHttp]); no second DNS lookup. */
class PinnedHop(private val connector: PinnedConnector = DirectConnector) : HopTransport {
    override suspend fun hop(target: VettedTarget, maxBytes: Int): Hop = withContext(Dispatchers.IO) {
        val r = PinnedHttp.get(
            target,
            mapOf("User-Agent" to SafeFetcher.USER_AGENT, "Accept" to "text/html,application/xhtml+xml,text/markdown,text/plain,application/json;q=0.9,*/*;q=0.5"),
            maxBytes, connector,
        )
        Hop(r.code, r.contentType, r.body, r.truncated, r.location)
    }
}

/** GET with the SSRF guard on EVERY hop (redirects into a private address are refused) and robots.txt respected. */
class SafeFetcher(
    private val transport: HopTransport = PinnedHop(),
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    private val maxRedirects: Int = 5,
) {
    sealed interface Result {
        data class Ok(val finalUrl: String, val hop: Hop) : Result
        data class Refused(val reason: String) : Result
    }

    private val robots = ConcurrentHashMap<String, RobotsTxt>()

    suspend fun get(url: String, maxBytes: Int, ignoreRobots: Boolean = false): Result {
        var current = url
        repeat(maxRedirects + 1) {
            val target = when (val v = AddressGuard.vet(current, resolve)) {
                is AddressGuard.Vetted.Refused -> return Result.Refused(v.reason)
                is AddressGuard.Vetted.Ok -> v.target
            }
            if (!ignoreRobots && !robotsAllow(target)) return Result.Refused("robots.txt of ${target.host} disallows $current")
            val h = transport.hop(target, maxBytes)
            if (h.code !in 300..399) return Result.Ok(current, h)
            val loc = h.location ?: return Result.Ok(current, h)
            current = runCatching { URL(URL(current), loc).toString() }.getOrElse { return Result.Refused("invalid redirect") }
        }
        return Result.Refused("too many redirects")
    }

    /** robots.txt rides the SAME vetted addresses as the page hop (same origin): no lookup the guard did not see. */
    private suspend fun robotsAllow(target: VettedTarget): Boolean {
        val u = target.uri
        val origin = "${u.scheme}://${u.rawAuthority}"
        val r = robots[origin] ?: run {
            val parsed = runCatching {
                val h = transport.hop(target.sameOrigin("/robots.txt"), 128 * 1024)
                if (h.code == 200) RobotsTxt.parse(String(h.body, Charsets.UTF_8)) else RobotsTxt.ALLOW_ALL
            }.getOrDefault(RobotsTxt.ALLOW_ALL)
            robots[origin] = parsed
            parsed
        }
        val path = (u.rawPath ?: "/").ifEmpty { "/" } + (u.rawQuery?.let { "?$it" } ?: "")
        return r.allowed(path)
    }

    companion object {
        const val USER_AGENT = "Outlaw/1.0 (Android; coding agent; +robots)"
    }
}

/** Built-in « Web » (fetch): a page as readable text, paged for slow 4G (start_index / max_length, default 5000 chars). */
object FetchServer {
    const val ID = "fetch"

    fun tools(fetcher: SafeFetcher): List<com.jarves.mh.outlaw.tool.Tool> = listOf(Fetch(fetcher))

    class Fetch(private val fetcher: SafeFetcher) : BuiltinTool(ID, "fetch", "Fetch a public web page as readable text. Paged: max_length (default 5000) from start_index; raw=true keeps the HTML.",
        objectSchema(listOf("url" to stringProp("http(s) URL"), "max_length" to intProp("Default 5000, at most 50000"), "start_index" to intProp("Default 0"), "raw" to boolProp("Raw content")), listOf("url")), ToolAccess.NETWORK) {
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
            ApprovalPreview(ApprovalKind.NETWORK, "Web · lire une page", args(call)?.str("url").orEmpty(), canAlwaysAllow = false)

        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"url":"https://example.com"}""")
            val url = a.str("url")?.trim()?.takeIf { it.isNotEmpty() } ?: return bad("url is missing", """{"url":"https://example.com"}""")
            val max = (a.int("max_length") ?: 5000).coerceIn(100, 50_000)
            val start = (a.int("start_index") ?: 0).coerceAtLeast(0)
            val r = try { fetcher.get(url, 2 * 1024 * 1024) } catch (e: Exception) { return err("fetch failed: ${e.message}") }
            val ok = when (r) { is SafeFetcher.Result.Refused -> return err(r.reason); is SafeFetcher.Result.Ok -> r }
            if (ok.hop.code >= 400) return err("HTTP ${ok.hop.code} for ${ok.finalUrl}")
            val body = String(ok.hop.body, Charsets.UTF_8)
            val html = "html" in ok.hop.contentType.lowercase() || body.trimStart().startsWith("<")
            val text = if (html && a.bool("raw") != true) {
                val title = HtmlText.title(body)
                (if (title.isNotBlank()) "# $title\n\n" else "") + HtmlText.extract(body)
            } else body
            if (start >= text.length && text.isNotEmpty()) return err("start_index $start is past the end (${text.length} chars)")
            val end = minOf(text.length, start + max)
            val more = if (end < text.length) "\n\n<content truncated: ${text.length - end} more chars; call again with start_index=$end>" else ""
            return ToolOutcome("Contents of ${ok.finalUrl}:\n" + text.substring(start, end) + more, "page lue : ${ok.finalUrl}".take(160))
        }
    }
}
