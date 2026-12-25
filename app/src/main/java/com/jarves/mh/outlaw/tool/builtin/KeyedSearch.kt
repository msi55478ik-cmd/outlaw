package com.jarves.mh.outlaw.tool.builtin


import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.web.DuckDuckGoHtml
import com.jarves.mh.outlaw.tool.web.HttpFetcher
import com.jarves.mh.outlaw.tool.web.SearchHit
import com.jarves.mh.outlaw.tool.web.UrlConnectionFetcher
import com.jarves.mh.tools.ApprovalKind
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Search providers for the built-in « Recherche web »: DuckDuckGo needs no key; the others use the person's own key. */
enum class SearchProvider(val id: String, val needsKey: Boolean) {
    DUCKDUCKGO("duckduckgo", false), BRAVE("brave", true), TAVILY("tavily", true), EXA("exa", true);

    companion object {
        fun of(id: String?): SearchProvider = entries.firstOrNull { it.id == id } ?: DUCKDUCKGO
    }
}

/**
 * v22-mcp (root decision 5): the web-search key lives in the Coffre only — no provider picker. The search uses the first
 * provider whose key is filed in the Coffre under its API host (« api.search.brave.com », « api.tavily.com »,
 * « api.exa.ai »; a Tavily key pasted in the chat is filed there by the key detector), else a key saved by an older
 * version, else DuckDuckGo (no key). The value is read at call time and never leaves this process except to its host.
 */
object WebSearchKeys {
    val domains: List<Pair<SearchProvider, String>> = listOf(
        SearchProvider.BRAVE to "api.search.brave.com",
        SearchProvider.TAVILY to "api.tavily.com",
        SearchProvider.EXA to "api.exa.ai",
    )

    fun resolve(coffre: (domain: String) -> String?, legacy: () -> Pair<SearchProvider, String?>): Pair<SearchProvider, String?> {
        for ((p, d) in domains) runCatching { coffre(d) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return p to it }
        val old = runCatching { legacy() }.getOrNull()
        if (old != null && old.first.needsKey && !old.second.isNullOrBlank()) return old
        return SearchProvider.DUCKDUCKGO to null
    }

    /** The Coffre reader the app uses ([com.jarves.mh.outlaw.connect.CoffreKeys] entries, decrypted at call time). */
    fun coffreOf(vault: com.jarves.mh.outlaw.vault.SecretVault): (String) -> String? = { d ->
        com.jarves.mh.outlaw.connect.CoffreKeys.handleFor(d)?.let { h -> vault.resolve(h)?.let { String(it) } }
    }
}

fun interface PostClient {
    suspend fun post(url: String, json: String, headers: Map<String, String>): Pair<Int, String>
}

object UrlConnectionPost : PostClient {
    override suspend fun post(url: String, json: String, headers: Map<String, String>): Pair<Int, String> = withContext(Dispatchers.IO) {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("Content-Type", "application/json"); setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            c.outputStream.use { it.write(json.toByteArray()) }
            val code = c.responseCode
            code to ((if (code >= 400) c.errorStream else c.inputStream)?.use { readUpTo(it, 512 * 1024).toString(Charsets.UTF_8) }.orEmpty())
        } finally { c.disconnect() }
    }
}

/**
 * `mcp__web-search__search`: NETWORK (asks in every mode). The key travels only in a request header — never in the URL,
 * the approval card, the outcome or a log; any echo of it in a provider's answer is masked.
 */
class KeyedSearchTool(
    private val config: () -> Pair<SearchProvider, String?>,
    private val fetcher: HttpFetcher = UrlConnectionFetcher,
    private val poster: PostClient = UrlConnectionPost,
) : BuiltinTool(ID, "search", "Search the web with the provider chosen in Outlaw (Brave, Tavily or Exa with the person's key; DuckDuckGo otherwise). Returns titles, URLs, snippets.",
    objectSchema(listOf("query" to stringProp("Search query"), "max_results" to intProp("Default 8")), listOf("query")), ToolAccess.NETWORK) {

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(ApprovalKind.NETWORK, "Recherche web · ${config().first.id}", args(call)?.str("query").orEmpty(), canAlwaysAllow = false)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments are not a JSON object", """{"query":"…"}""")
        val q = a.str("query")?.trim()?.takeIf { it.isNotEmpty() } ?: return bad("query is missing", """{"query":"…"}""")
        val max = (a.int("max_results") ?: 8).coerceIn(1, 20)
        val (provider, key) = config()
        val secret = key?.takeIf { it.isNotBlank() }
        fun mask(s: String) = if (secret == null) s else s.replace(secret, "***")
        val hits: List<SearchHit> = try {
            when {
                provider == SearchProvider.BRAVE && secret != null -> {
                    val r = fetcher.get("https://api.search.brave.com/res/v1/web/search?count=$max&q=" + URLEncoder.encode(q, "UTF-8"), 1024 * 1024, mapOf("Accept" to "application/json", "X-Subscription-Token" to secret))
                    if (r.code >= 400) return err("search failed: HTTP ${r.code}")
                    parse(String(r.body, Charsets.UTF_8), "web", "results", "description")
                }
                provider == SearchProvider.TAVILY && secret != null -> {
                    val (code, body) = poster.post("https://api.tavily.com/search", JSONObject().put("query", q).put("max_results", max).toString(), mapOf("Authorization" to "Bearer $secret"))
                    if (code >= 400) return err("search failed: HTTP $code")
                    parse(body, null, "results", "content")
                }
                provider == SearchProvider.EXA && secret != null -> {
                    val (code, body) = poster.post("https://api.exa.ai/search", JSONObject().put("query", q).put("numResults", max).toString(), mapOf("x-api-key" to secret))
                    if (code >= 400) return err("search failed: HTTP $code")
                    parse(body, null, "results", "text")
                }
                else -> {
                    val r = fetcher.get(DuckDuckGoHtml.url(q), 1024 * 1024, emptyMap())
                    if (r.code >= 400) return err("search failed: HTTP ${r.code}")
                    DuckDuckGoHtml.parse(String(r.body, Charsets.UTF_8), max)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return err(mask("search failed: ${e.message}"))
        }
        if (hits.isEmpty()) return ToolOutcome("no result for '$q'", "recherche : 0")
        val text = hits.take(max).mapIndexed { i, h -> "${i + 1}. ${h.title}\n   ${h.url}\n   ${h.snippet.take(300)}" }.joinToString("\n")
        return ToolOutcome(mask(text), "recherche : ${hits.size} résultat(s)")
    }

    private fun parse(json: String, outer: String?, list: String, snippet: String): List<SearchHit> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val arr: JSONArray = (if (outer != null) root.optJSONObject(outer)?.optJSONArray(list) else root.optJSONArray(list)) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { SearchHit(it.optString("title"), it.optString("url"), it.optString(snippet)) }
    }

    companion object {
        const val ID = "web-search"
    }
}
