package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.builtin.BuiltinTool
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import com.jarves.mh.outlaw.vault.VaultMask
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI

/**
 * 2.0.0-beta2 « Connecteur personnalisé » (Guest 09:27Z « on pourra connecter plus via les cartes sécurisées »): any
 * HTTPS service the person links with a secure card — its base URL, a key, the header the key rides in. The key lives
 * only in the Coffre (`vault:custom/<slug>`, service = the host); agents call the service through
 * `mcp__connecteurs__custom_request` (NETWORK: asks under the approval rules), which adds the key at call time, only
 * toward that host, and masks it out of every answer.
 */
data class CustomConnector(
    val slug: String,
    val name: String,
    val baseUrl: String,
    val header: String = DEFAULT_HEADER,
    val prefix: String = DEFAULT_PREFIX,
    val createdAt: Long = 0L,
    /**
     * F2 (audit B #11): when « Tester » (or the test after saving) last reached the service with this key; 0 = never, or
     * the last test failed. The row reads « Connecté » only when it is set, « Clé enregistrée » otherwise.
     */
    val verifiedAt: Long = 0L,
) {
    val host: String get() = runCatching { URI(baseUrl).host }.getOrNull().orEmpty()
    val handle: SecretHandle get() = SecretHandle.of(CustomConnectors.NS, slug)

    companion object {
        const val DEFAULT_HEADER = "Authorization"
        const val DEFAULT_PREFIX = "Bearer "
    }
}

object CustomConnectors {
    const val NS = "custom"
    const val SLUG = "custom"
    private val HEADER = Regex("[A-Za-z0-9-]{1,64}")
    private val HOST = Regex("[A-Za-z0-9](?:[A-Za-z0-9.-]{0,250}[A-Za-z0-9])?")
    /** Headers a key may not ride in (they would change the request itself, not authenticate it). */
    private val FORBIDDEN = setOf("host", "content-length", "content-type", "transfer-encoding", "connection", "cookie2", "te", "upgrade")

    /** « api.example.com » or « https://api.example.com/v1/ » -> « https://api.example.com/v1 »; null when not a plain HTTPS address. */
    fun normalizeBase(input: String): String? {
        val t = input.trim().let { if (it.contains("://")) it else "https://$it" }.trimEnd('/')
        val u = runCatching { URI(t) }.getOrNull() ?: return null
        if (u.scheme != "https" || u.rawUserInfo != null || u.rawQuery != null || u.rawFragment != null) return null
        val host = u.host ?: return null
        if (!HOST.matches(host) || !host.contains('.')) return null
        val port = if (u.port == -1 || u.port == 443) "" else ":${u.port}"
        val path = u.rawPath.orEmpty().trimEnd('/')
        if (path.contains("..")) return null
        return "https://${host.lowercase()}$port$path"
    }

    fun slugFor(base: String): String {
        val u = URI(base)
        val raw = (u.host + u.rawPath.orEmpty()).lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return raw.take(100).trim('-').ifEmpty { "service" }
    }

    fun validHeader(h: String): Boolean = HEADER.matches(h) && h.lowercase() !in FORBIDDEN

    /** The value sent in [CustomConnector.header]: prefix + key, refused if it could split the header. */
    fun headerValue(c: CustomConnector, key: String): String? {
        val v = c.prefix + key
        return if (v.any { it == '\r' || it == '\n' || it.code < 0x20 && it != '\t' }) null else v
    }
}

/** Non-secret list of the custom connectors (filesDir/outlaw-connect/custom.json; in memory when [file] is null). */
class CustomConnectorStore(private val file: File?) {
    private val lock = Any()
    private var memory = JSONArray()
    private fun read(): JSONArray {
        val f = file ?: return memory
        return runCatching { JSONArray(f.readText()) }.getOrNull() ?: JSONArray()
    }
    private fun write(a: JSONArray) {
        val f = file
        if (f == null) { memory = a; return }
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(a.toString()); if (!tmp.renameTo(f)) { f.writeText(a.toString()); tmp.delete() }
    }

    fun all(): List<CustomConnector> = synchronized(lock) {
        val a = read()
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
            CustomConnector(o.optString("slug"), o.optString("name"), o.optString("baseUrl"), o.optString("header", CustomConnector.DEFAULT_HEADER), o.optString("prefix", CustomConnector.DEFAULT_PREFIX), o.optLong("createdAt"), o.optLong("verifiedAt"))
        } }.filter { it.slug.isNotBlank() && it.baseUrl.startsWith("https://") }
    }

    fun get(slugOrHost: String): CustomConnector? = all().firstOrNull { it.slug == slugOrHost.trim() || it.host.equals(slugOrHost.trim(), true) || it.name.equals(slugOrHost.trim(), true) }

    fun put(c: CustomConnector) = synchronized(lock) {
        val out = JSONArray()
        all().filter { it.slug != c.slug }.plus(c).forEach { x -> out.put(json(x)) }
        write(out)
    }

    private fun json(x: CustomConnector): JSONObject =
        JSONObject().put("slug", x.slug).put("name", x.name).put("baseUrl", x.baseUrl).put("header", x.header).put("prefix", x.prefix)
            .put("createdAt", x.createdAt).put("verifiedAt", x.verifiedAt)

    /** F2: records the outcome of a real test of [slug] (no-op when it was removed meanwhile). */
    /** [tested]: the connector as it was probed; a connector changed since (a new key, a new URL) is not marked (critic N6). */
    fun markVerified(slug: String, at: Long, tested: CustomConnector? = null) = synchronized(lock) {
        all().firstOrNull { it.slug == slug }
            ?.takeIf { cur -> tested == null || cur.copy(verifiedAt = 0L) == tested.copy(verifiedAt = 0L) }
            ?.let { put(it.copy(verifiedAt = at)) }
    }

    fun remove(slug: String) = synchronized(lock) {
        val out = JSONArray()
        all().filter { it.slug != slug }.forEach { x -> out.put(json(x)) }
        write(out)
    }
}

/** Save, test, call and remove custom connectors. Secrets are read from the vault at call time and never returned. */
class CustomConnectorClient(private val vault: SecretVault, val store: CustomConnectorStore, private val http: ConnectorHttp, private val clock: () -> Long = System::currentTimeMillis) {

    sealed interface Saved {
        data class Ok(val connector: CustomConnector) : Saved
        data class Invalid(val field: String) : Saved
    }

    /** Files [key] in the Coffre (zero-filled by the vault) and records the connector. */
    fun save(baseInput: String, key: CharArray, name: String = "", header: String = CustomConnector.DEFAULT_HEADER, prefix: String? = null): Saved {
        val base = CustomConnectors.normalizeBase(baseInput) ?: return Saved.Invalid("url").also { key.fill('\u0000') }
        val h = header.trim().ifEmpty { CustomConnector.DEFAULT_HEADER }
        if (!CustomConnectors.validHeader(h)) return Saved.Invalid("header").also { key.fill('\u0000') }
        if (key.isEmpty() || key.all { it.isWhitespace() }) return Saved.Invalid("key")
        if (key.any { it == '\r' || it == '\n' }) return Saved.Invalid("key").also { key.fill('\u0000') }
        val p = prefix ?: if (h.equals("Authorization", true)) CustomConnector.DEFAULT_PREFIX else ""
        if (p.any { it == '\r' || it == '\n' }) return Saved.Invalid("prefix").also { key.fill('\u0000') }
        val slug = CustomConnectors.slugFor(base)
        val c = CustomConnector(slug, name.trim().ifEmpty { URI(base).host }.take(80), base, h, p, clock())
        vault.store(CustomConnectors.NS, slug, c.name, key, c.host)
        store.put(c)
        return Saved.Ok(c)
    }

    fun remove(slug: String) {
        store.get(slug)?.let { vault.remove(it.handle) }
        store.remove(slug)
    }

    fun hasKey(c: CustomConnector): Boolean = vault.resolve(c.handle)?.let { v -> val ok = v.isNotEmpty(); v.fill('\u0000'); ok } ?: false

    /** What a call answered: the status line and the masked body. */
    data class Answer(val code: Int, val body: String)

    /**
     * One request to [c]: [path] is relative to the base URL and must stay on its host (no scheme, no `..`, no `//`).
     * The key rides in [CustomConnector.header] only; redirects are not followed; every echo of the key is masked.
     */
    fun request(c: CustomConnector, method: String, path: String, body: String?): Answer {
        val m = method.trim().uppercase()
        require(m in METHODS) { "method must be one of ${METHODS.joinToString()}" }
        val p = path.trim().ifEmpty { "/" }
        require(p.startsWith("/") && !p.startsWith("//") && !p.contains("..") && !p.contains("://") && p.none { it == '\r' || it == '\n' || it == ' ' || it == '\\' }) { "path must be a relative path starting with /" }
        val url = c.baseUrl.trimEnd('/') + p
        val u = URI(url)
        require(u.scheme == "https" && u.host.equals(c.host, true) && u.rawUserInfo == null) { "the request must stay on ${c.host}" }
        val raw = vault.resolve(c.handle) ?: throw IllegalStateException("no key in the Coffre for ${c.host}")
        val key = try { String(raw) } finally { raw.fill('\u0000') }
        val hv = CustomConnectors.headerValue(c, key) ?: throw IllegalStateException("the stored key cannot be sent in a header")
        val r = http.call(m, url, mapOf(c.header to hv, "Accept" to "application/json, text/plain;q=0.9, */*;q=0.5"), if (m == "GET" || m == "DELETE") null else body.orEmpty())
        return Answer(r.code, mask(r.body, key).take(MAX_BODY))
    }

    /**
     * « Tester »: a GET on the base URL. Any answer but 401/403 or a server error means the host and the key were reached.
     * F2: the outcome is recorded ([CustomConnector.verifiedAt]), so the row says « Connecté » only after a real answer.
     */
    fun check(c: CustomConnector): ConnectorCheck = probe(c).also { r -> store.markVerified(c.slug, if (r is ConnectorCheck.Ok) clock() else 0L, tested = c) }

    private fun probe(c: CustomConnector): ConnectorCheck = try {
        val a = request(c, "GET", "/", null)
        when {
            a.code == 401 || a.code == 403 -> ConnectorCheck.Failed("${c.host}: HTTP ${a.code} (key refused)")
            a.code >= 500 -> ConnectorCheck.Failed("${c.host}: HTTP ${a.code}")
            else -> ConnectorCheck.Ok(c.host, "HTTP ${a.code}")
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        ConnectorCheck.Failed(VaultMask.scrub((e.message ?: e.javaClass.simpleName).take(200)))
    }

    companion object {
        val METHODS = listOf("GET", "POST", "PUT", "PATCH", "DELETE")
        const val MAX_BODY = 20_000
        fun mask(text: String, key: String): String {
            var out = text
            if (key.length >= 4) out = out.replace(key, VaultMask.MASK)
            return VaultMask.scrub(out)
        }
    }
}

/** `mcp__connecteurs__custom_request`: listed only when at least one custom connector holds a key. */
class CustomRequestTool(private val client: CustomConnectorClient) : BuiltinTool(
    ConnectorTools.SERVER, "custom_request",
    "Call a service the person linked as a custom connector (its key is added by the app, never shown). " +
        "Args: connector (slug or host), method GET/POST/PUT/PATCH/DELETE, path relative to the connector's base URL, optional JSON body.",
    objectSchema(
        listOf(
            "connector" to stringProp("Custom connector slug or host"),
            "method" to stringProp("GET, POST, PUT, PATCH or DELETE (default GET)"),
            "path" to stringProp("Path starting with /, relative to the base URL"),
            "body" to stringProp("Request body (JSON text) for POST/PUT/PATCH"),
        ),
        listOf("connector", "path"),
    ),
    ToolAccess.NETWORK,
) {
    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = args(call)
        val c = a?.str("connector")?.let { client.store.get(it) }
        val label = (c?.host ?: a?.str("connector").orEmpty()) + " · " + (a?.str("method") ?: "GET").uppercase().take(6) + " " + a?.str("path").orEmpty().take(80)
        return ApprovalPreview(kindFor(spec.access), VaultMask.scrub(label), VaultMask.scrub(call.argumentsJson.take(400)), canAlwaysAllow = (a?.str("method") ?: "GET").uppercase() == "GET")
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome = try {
        val a = args(call) ?: return bad("arguments are not a JSON object", """{"connector":"api-example-com","path":"/v1/items"}""")
        val c = a.str("connector")?.let { client.store.get(it) } ?: return err("no custom connector named " + a.str("connector").orEmpty().take(60) + "; known: " + client.store.all().joinToString { it.slug })
        val ans = client.request(c, a.str("method") ?: "GET", a.str("path").orEmpty(), a.str("body"))
        val text = "HTTP ${ans.code}\n" + ans.body
        if (ans.code >= 400) ToolOutcome(text, "${c.host} : HTTP ${ans.code}", isError = true) else ToolOutcome(text, "${c.host} : HTTP ${ans.code}")
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        err(VaultMask.scrub((e.message ?: e.javaClass.simpleName).take(300)))
    }
}
