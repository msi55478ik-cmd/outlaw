package com.jarves.mh.outlaw.tool.web

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.outlaw.tool.builtin.AddressGuard
import com.jarves.mh.outlaw.tool.net.DirectConnector
import com.jarves.mh.outlaw.tool.net.PinnedConnector
import com.jarves.mh.outlaw.tool.net.PinnedHttp
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One HTTP GET, capped. Injectable so tests use a local server and nothing leaves the box. */
fun interface HttpFetcher {
    suspend fun get(url: String, maxBytes: Int, headers: Map<String, String>): HttpResponse
}

data class HttpResponse(val code: Int, val contentType: String, val body: ByteArray, val truncated: Boolean, val finalUrl: String)

/**
 * HttpURLConnection, 15 s connect / 30 s read, at most 5 redirects (http/https only), body cut at maxBytes.
 * MCP1b: every hop (the approved URL and each redirect) must resolve to public addresses only
 * ([com.jarves.mh.outlaw.tool.builtin.AddressGuard]): no loopback, private, link-local or CGNAT target.
 */
object UrlConnectionFetcher : HttpFetcher by GuardedUrlConnectionFetcher()

/**
 * [UrlConnectionFetcher] with the resolver and the socket connector injectable (tests).
 * MCP1d (RV-MCP1 MUST M1): each hop resolves the host ONCE ([AddressGuard.vet]), and the connection goes to exactly
 * those vetted addresses ([PinnedHttp]) — a DNS answer that changes after the check (rebinding) is never used.
 */
class GuardedUrlConnectionFetcher(
    private val resolve: (String) -> List<java.net.InetAddress> = { java.net.InetAddress.getAllByName(it).toList() },
    private val connector: PinnedConnector = DirectConnector,
) : HttpFetcher {
    override suspend fun get(url: String, maxBytes: Int, headers: Map<String, String>): HttpResponse = withContext(Dispatchers.IO) {
        var current = url
        repeat(6) {
            val target = when (val v = AddressGuard.vet(current, resolve)) {
                is AddressGuard.Vetted.Refused -> throw java.io.IOException(v.reason)
                is AddressGuard.Vetted.Ok -> v.target
            }
            val h = LinkedHashMap<String, String>()
            h["User-Agent"] = "Outlaw/1.0 (Android; coding agent)"
            h["Accept"] = "text/html,application/xhtml+xml,application/json,text/plain;q=0.9,*/*;q=0.5"
            h.putAll(headers)
            val r = PinnedHttp.get(target, h, maxBytes, connector)
            if (r.code in 300..399) {
                val loc = r.location ?: return@withContext HttpResponse(r.code, "", ByteArray(0), false, current)
                current = URL(URL(current), loc).toString()
                if (!current.startsWith("http://") && !current.startsWith("https://")) throw java.io.IOException("redirect to a non-web URL")
                return@repeat
            }
            return@withContext HttpResponse(r.code, r.contentType, r.body, r.truncated, current)
        }
        throw java.io.IOException("too many redirects")
    }
}

/** HTML → readable text: drops script/style/nav chrome, keeps headings, list items and links as text. */
object HtmlText {
    fun title(html: String): String = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)?.let { decode(it).trim() }.orEmpty()

    fun extract(html: String): String {
        var s = html
        s = s.replace(Regex("(?is)<(script|style|noscript|svg|template|iframe|head)\\b.*?</\\1>"), " ")
        s = s.replace(Regex("(?is)<!--.*?-->"), " ")
        s = s.replace(Regex("(?is)<a\\s[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>")) { m ->
            val text = m.groupValues[2].replace(Regex("(?s)<[^>]+>"), "").trim()
            val href = m.groupValues[1]
            if (text.isEmpty() || href.startsWith("#") || href.startsWith("javascript:")) text else "$text ($href)"
        }
        s = s.replace(Regex("(?i)<h([1-6])[^>]*>"), "\n\n# ")
        s = s.replace(Regex("(?i)<li[^>]*>"), "\n- ")
        s = s.replace(Regex("(?i)<(br|/p|/div|/h[1-6]|/li|/tr|/pre|p|div|tr|pre|section|article)[^>]*>"), "\n")
        s = s.replace(Regex("(?s)<[^>]+>"), " ")
        s = decode(s)
        return s.lines().map { it.replace(Regex("[ \t\u00A0]+"), " ").trim() }
            .fold(ArrayList<String>()) { acc, l -> if (!(l.isEmpty() && acc.lastOrNull()?.isEmpty() == true)) acc += l; acc }
            .joinToString("\n").trim()
    }

    /** SHOULD 8: `&#99999999;` is not a code point — keep the entity as written instead of throwing. */
    private fun codePoint(cp: Int?): String? = cp?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }

    fun decode(s: String): String = s
        .replace(Regex("&#(\\d+);")) { m -> codePoint(m.groupValues[1].toIntOrNull()) ?: m.value }
        .replace(Regex("&#[xX]([0-9a-fA-F]+);")) { m -> codePoint(m.groupValues[1].toIntOrNull(16)) ?: m.value }
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")
}

/**
 * web_fetch: one page as readable text (HTML stripped; JSON and plain text as-is), capped. READ since OUTLAW 0.2.2 A (a plain
 * GET never asks; before: NETWORK, asked in every mode
 * (« Règle de deux »). Only http/https; the URL the person approved is the one fetched (redirects are followed only
 * within http/https and reported).
 */
class WebFetchTool(private val fetcher: HttpFetcher = UrlConnectionFetcher, private val maxBytes: Int = 2 * 1024 * 1024) : Tool {
    override val spec = ToolSpec(
        name = NAME,
        description = "Fetch a web page or file over http(s) with a plain GET and return its text (HTML converted).",
        parametersSchema = objectSchema(listOf("url" to stringProp("http(s) URL"), "max_chars" to intProp("Maximum characters returned (default 20000)")), listOf("url")),
        // OUTLAW 0.2.2 A (Guest 2026-11-03, like ChatGPT mobile): reading a page is a GET that sends nothing of the phone
        // (no body, no header, no cookie, no login): it never asks, in any mode. Sends, uploads and payments still ask.
        access = ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val url = Args.parse(call.argumentsJson)?.str("url").orEmpty()
        return ApprovalPreview(ApprovalKind.NETWORK, "Lire ${PermissionRules.hostOf(url) ?: url}", url, canAlwaysAllow = false)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"url": "https://developer.android.com/…"}""")
        val url = args.str("url")?.trim().orEmpty()
        if (!url.startsWith("https://") && !url.startsWith("http://")) return badArgs(NAME, "url must start with http:// or https://", """{"url": "https://…"}""")
        val max = (args.int("max_chars") ?: 20_000).coerceIn(500, 100_000)
        val resp = try { fetcher.get(url, maxBytes, emptyMap()) } catch (e: Exception) { return toolError(NAME, "could not fetch $url: ${e.message}") }
        val raw = String(resp.body, charset(resp.contentType))
        val isHtml = "html" in resp.contentType.lowercase() || raw.trimStart().startsWith("<")
        val text = if (isHtml) {
            val t = HtmlText.title(raw)
            (if (t.isNotEmpty()) "# $t\n\n" else "") + HtmlText.extract(raw)
        } else raw
        val header = buildString {
            append("HTTP ${resp.code} ${resp.contentType}".trim())
            if (resp.finalUrl != url) append(" (redirected to ${resp.finalUrl})")
            if (resp.truncated) append(" (download cut at ${maxBytes / 1024} KB)")
        }
        return ToolOutcome(
            content = header + "\n\n" + OutputClip.clip(text, max),
            summary = "web ${PermissionRules.hostOf(resp.finalUrl) ?: url} → ${resp.code}",
            isError = resp.code >= 400,
        )
    }

    private fun charset(contentType: String): java.nio.charset.Charset =
        Regex("(?i)charset=([\\w\\-]+)").find(contentType)?.groupValues?.get(1)?.let { runCatching { java.nio.charset.Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8

    companion object { const val NAME = "web_fetch" }
}

/** Where web_search asks: a results page parser over the fetcher (no API key needed). */
interface SearchBackend {
    fun url(query: String): String
    fun parse(html: String, max: Int): List<SearchHit>
}

data class SearchHit(val title: String, val url: String, val snippet: String)

/** DuckDuckGo's HTML endpoint (no key, no JavaScript): result links carry the target in `uddg=`. */
object DuckDuckGoHtml : SearchBackend {
    override fun url(query: String) = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")

    override fun parse(html: String, max: Int): List<SearchHit> {
        val links = Regex("(?is)<a[^>]+class=\"[^\"]*result__a[^\"]*\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>").findAll(html).toList()
        val snippets = Regex("(?is)<(?:a|div)[^>]+class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</(?:a|div)>").findAll(html).map { HtmlText.decode(it.groupValues[1].replace(Regex("(?s)<[^>]+>"), "")).trim() }.toList()
        return links.take(max).mapIndexed { i, m ->
            val href = HtmlText.decode(m.groupValues[1])
            val target = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: href
            SearchHit(HtmlText.decode(m.groupValues[2].replace(Regex("(?s)<[^>]+>"), "")).trim(), target, snippets.getOrElse(i) { "" })
        }
    }
}

/** web_search: top results (title, URL, snippet). READ since OUTLAW 0.2.2 A: a search never asks (Guest, like ChatGPT). */
class WebSearchTool(private val fetcher: HttpFetcher = UrlConnectionFetcher, private val backend: SearchBackend = DuckDuckGoHtml) : Tool {
    override val spec = ToolSpec(
        name = NAME,
        description = "Search the web (docs, versions, known bugs). Returns titles, URLs and snippets; read a page with web_fetch.",
        parametersSchema = objectSchema(listOf("query" to stringProp("Search query"), "max_results" to intProp("Default 8")), listOf("query")),
        // OUTLAW 0.2.2 A (Guest: « demander pour faire des recherches c'est stupide »): a web search never asks.
        access = ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val q = Args.parse(call.argumentsJson)?.str("query").orEmpty()
        return ApprovalPreview(ApprovalKind.NETWORK, "Rechercher sur le web", q, canAlwaysAllow = false)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"query": "kotlin coroutines timeout"}""")
        val q = args.str("query")?.trim()?.takeIf { it.isNotEmpty() } ?: return badArgs(NAME, "query is missing", """{"query": "…"}""")
        val max = (args.int("max_results") ?: 8).coerceIn(1, 20)
        val resp = try { fetcher.get(backend.url(q), 1024 * 1024, emptyMap()) } catch (e: Exception) { return toolError(NAME, "search failed: ${e.message}") }
        if (resp.code >= 400) return toolError(NAME, "search failed: HTTP ${resp.code}")
        val hits = backend.parse(String(resp.body, Charsets.UTF_8), max)
        if (hits.isEmpty()) return ToolOutcome("no result for '$q'", "recherche : 0")
        return ToolOutcome(
            hits.mapIndexed { i, h -> "${i + 1}. ${h.title}\n   ${h.url}\n   ${h.snippet}" }.joinToString("\n"),
            "recherche « ${q.take(60)} » : ${hits.size}",
        )
    }

    companion object { const val NAME = "web_search" }
}
