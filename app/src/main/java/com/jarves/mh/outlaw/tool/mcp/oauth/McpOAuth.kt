package com.jarves.mh.outlaw.tool.mcp.oauth

import com.jarves.mh.outlaw.tool.mcp.McpDestination
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * MCPX-B (MCPX_PLAN §1.2): the generic MCP OAuth 2.1 client — discovery (RFC 9728 protected-resource metadata, then
 * RFC 8414 / OIDC metadata of each authorization server, the MCP host's own metadata last), dynamic client
 * registration (RFC 7591, public client, `token_endpoint_auth_method=none`), PKCE S256 only (RFC 7636), `state`,
 * `resource` (RFC 8707), code exchange and refresh with rotation. Pure Kotlin: [OAuthHttp] is the only I/O.
 * No token, code or verifier is ever put in an exception message, a log line or a toString.
 */
object McpOAuth {
    const val CLIENT_NAME = "Outlaw"
    const val CUSTOM_REDIRECT = "outlaw://oauth/callback"
    fun loopbackRedirect(port: Int) = "http://127.0.0.1:$port/callback"

    private val INIT = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"outlaw","version":"1.0"}}}"""

    // ---- discovery -------------------------------------------------------------------------------------------
    data class Challenge(val resourceMetadata: String?, val scope: String?)

    /** `WWW-Authenticate: Bearer resource_metadata="…", scope="…"` (RFC 9728 §5.1); null when it is not a Bearer challenge. */
    fun parseChallenge(header: String?): Challenge? {
        val h = header?.trim() ?: return null
        if (!h.startsWith("Bearer", ignoreCase = true)) return null
        fun param(name: String) = Regex("""(?i)\b$name\s*=\s*(?:"([^"]*)"|([^\s,]+))""").find(h)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        return Challenge(param("resource_metadata")?.takeIf { it.isNotBlank() }, param("scope")?.takeIf { it.isNotBlank() })
    }

    /** Where the protected-resource metadata may live when the server named none (RFC 9728 §3.1: path-inserted, then root). */
    fun defaultResourceMetadataUrls(mcpUrl: String): List<String> {
        val u = URI(mcpUrl)
        val origin = origin(u)
        val path = u.rawPath.orEmpty().trimEnd('/')
        return buildList {
            if (path.isNotEmpty()) add("$origin/.well-known/oauth-protected-resource$path")
            add("$origin/.well-known/oauth-protected-resource")
        }.distinct()
    }

    /** RFC 8414 §3.1 (path-inserted) then OIDC discovery, for one issuer. */
    fun metadataUrls(issuer: String): List<String> {
        val u = URI(issuer.trimEnd('/'))
        val origin = origin(u)
        val path = u.rawPath.orEmpty().trimEnd('/')
        return if (path.isEmpty()) listOf("$origin/.well-known/oauth-authorization-server", "$origin/.well-known/openid-configuration")
        else listOf(
            "$origin/.well-known/oauth-authorization-server$path",
            "$origin/.well-known/openid-configuration$path",
            "$origin$path/.well-known/openid-configuration",
        )
    }

    data class ProtectedResource(val resource: String?, val authorizationServers: List<String>, val scopes: List<String>)

    data class AuthServer(
        val issuer: String,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String?,
        val scopes: List<String>,
    )

    data class Discovery(val resource: String, val scope: String?, val server: AuthServer)

    fun parseProtectedResource(body: String): ProtectedResource? = runCatching {
        val o = JSONObject(body)
        ProtectedResource(o.optString("resource").ifBlank { null }, strings(o.optJSONArray("authorization_servers")), strings(o.optJSONArray("scopes_supported")))
    }.getOrNull()

    /**
     * An authorization server we may use: https endpoints, and PKCE S256 advertised (MCP authorization: a client must
     * not proceed without S256). Anything else is null and the next candidate is tried.
     */
    fun parseAuthServer(body: String, fallbackIssuer: String): AuthServer? = runCatching {
        val o = JSONObject(body)
        val auth = o.optString("authorization_endpoint")
        val token = o.optString("token_endpoint")
        if (!isHttps(auth) || !isHttps(token)) return@runCatching null
        if ("S256" !in strings(o.optJSONArray("code_challenge_methods_supported"))) return@runCatching null
        val reg = o.optString("registration_endpoint").takeIf { isHttps(it) }
        AuthServer(o.optString("issuer").ifBlank { fallbackIssuer }, auth, token, reg, strings(o.optJSONArray("scopes_supported")))
    }.getOrNull()

    /**
     * Unauthenticated probe -> 401 challenge -> protected-resource metadata -> each named authorization server (in
     * order) -> the MCP host's own metadata as the last resort (Higgsfield names an issuer whose documents differ from
     * the ones its MCP host serves; both are tried).
     */
    fun discover(mcpUrl: String, http: OAuthHttp): Discovery {
        require(isHttps(mcpUrl)) { "OAuth needs an https MCP server" }
        val probe = runCatching { http.postJson(mcpUrl, INIT, mapOf("Accept" to "application/json, text/event-stream")) }.getOrNull()
        val challenge = if (probe?.code == 401) parseChallenge(probe.header("WWW-Authenticate")) else null
        val prmUrls = (listOfNotNull(challenge?.resourceMetadata?.takeIf(::isHttps)) + defaultResourceMetadataUrls(mcpUrl)).distinct()
        // MCPX-A6-c (RV-MCPX2 SHOULD-1, RFC 9728 §3.3/§7.3): a PRM that names another resource is ignored.
        val prm = prmUrls.firstNotNullOfOrNull { u -> runCatching { http.get(u) }.getOrNull()?.takeIf { it.code == 200 }?.let { parseProtectedResource(it.body) } }
            ?.takeIf { resourceMatches(it.resource, mcpUrl) }
        val origin = origin(URI(mcpUrl))
        val issuers = ((prm?.authorizationServers ?: emptyList()).filter(::isHttps) + origin).distinct()
        for (issuer in issuers) {
            for (u in metadataUrls(issuer)) {
                val r = runCatching { http.get(u) }.getOrNull() ?: continue
                if (r.code != 200) continue
                val server = parseAuthServer(r.body, issuer) ?: continue
                val scope = challenge?.scope ?: prm?.scopes?.takeIf { it.isNotEmpty() }?.joinToString(" ")
                return Discovery(prm?.resource ?: mcpUrl, scope, server)
            }
        }
        throw OAuthException(OAuthException.Kind.DISCOVERY, "no usable OAuth authorization server for this MCP server")
    }

    // ---- registration ----------------------------------------------------------------------------------------
    /** RFC 7591 public-client registration; a refused redirect is [OAuthException.Kind.REDIRECT_REFUSED]. */
    fun register(server: AuthServer, redirect: String, scope: String?, http: OAuthHttp): String {
        val endpoint = server.registrationEndpoint
            ?: throw OAuthException(OAuthException.Kind.REGISTRATION, "the authorization server offers no client registration")
        val body = JSONObject()
            .put("client_name", CLIENT_NAME)
            .put("redirect_uris", JSONArray().put(redirect))
            .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", JSONArray().put("code"))
            .put("token_endpoint_auth_method", "none")
        if (!scope.isNullOrBlank()) body.put("scope", scope)
        val r = http.postJson(endpoint, body.toString())
        if (r.code == 200 || r.code == 201) {
            val id = runCatching { JSONObject(r.body).optString("client_id") }.getOrNull()
            if (!id.isNullOrBlank()) return id
            throw OAuthException(OAuthException.Kind.REGISTRATION, "registration answered without a client_id")
        }
        val err = errorCode(r.body)
        if (err == "invalid_redirect_uri" || (r.code == 400 && errorText(r.body).contains("redirect", ignoreCase = true)))
            throw OAuthException(OAuthException.Kind.REDIRECT_REFUSED, "redirect refused (${err ?: "HTTP ${r.code}"})")
        throw OAuthException(OAuthException.Kind.REGISTRATION, "registration refused (${err ?: "HTTP ${r.code}"})")
    }

    /** The redirect chain: custom scheme first, loopback (RFC 8252 §7.3) when the server refuses it. */
    fun registerWithFallback(server: AuthServer, redirects: List<String>, scope: String?, http: OAuthHttp): Pair<String, String> {
        var last: OAuthException? = null
        for ((i, redirect) in redirects.withIndex()) {
            try {
                return register(server, redirect, scope, http) to redirect
            } catch (e: OAuthException) {
                // v22-mcp: Dropbox answers the custom scheme with 403 `registration_not_supported` and registers the
                // loopback redirect (read live 2026-10-26): a refused registration also moves on to the next redirect.
                if (e.kind != OAuthException.Kind.REDIRECT_REFUSED && !(e.kind == OAuthException.Kind.REGISTRATION && i < redirects.lastIndex)) throw e
                last = e
            }
        }
        throw last ?: OAuthException(OAuthException.Kind.REDIRECT_REFUSED, "no redirect to try")
    }

    // ---- PKCE + authorize ------------------------------------------------------------------------------------
    class Pkce(val verifier: String, val challenge: String) {
        override fun toString() = "Pkce(S256)"
    }

    private val rnd = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    fun pkce(random: SecureRandom = rnd): Pkce {
        val v = ByteArray(32).also(random::nextBytes)
        val verifier = b64.encodeToString(v)
        return Pkce(verifier, challengeOf(verifier))
    }

    fun challengeOf(verifier: String): String = b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    fun newState(random: SecureRandom = rnd): String = b64.encodeToString(ByteArray(16).also(random::nextBytes))

    fun authorizeUrl(server: AuthServer, clientId: String, redirect: String, challenge: String, state: String, resource: String, scope: String?): String {
        val q = linkedMapOf(
            "response_type" to "code",
            "client_id" to clientId,
            "redirect_uri" to redirect,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "state" to state,
            "resource" to resource,
        )
        if (!scope.isNullOrBlank()) q["scope"] = scope
        val sep = if (server.authorizationEndpoint.contains('?')) "&" else "?"
        return server.authorizationEndpoint + sep + form(q)
    }

    // ---- tokens ----------------------------------------------------------------------------------------------
    /** Tokens as char arrays (wiped by the store once in the vault); [toString] never shows them. */
    class TokenSet(val accessToken: CharArray, val refreshToken: CharArray?, val expiresInSec: Long?, val email: String?) {
        override fun toString() = "TokenSet(access=***, refresh=${if (refreshToken != null) "***" else "none"}, expiresIn=$expiresInSec)"
        fun wipe() { accessToken.fill('\u0000'); refreshToken?.fill('\u0000') }
    }

    fun exchange(server: AuthServer, clientId: String, code: String, verifier: String, redirect: String, resource: String, http: OAuthHttp): TokenSet =
        parseToken(http.postForm(server.tokenEndpoint, linkedMapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirect,
            "client_id" to clientId,
            "code_verifier" to verifier,
            "resource" to resource,
        )))

    fun refresh(server: AuthServer, clientId: String, refreshToken: String, resource: String, http: OAuthHttp): TokenSet =
        parseToken(http.postForm(server.tokenEndpoint, linkedMapOf(
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
            "client_id" to clientId,
            "resource" to resource,
        )))

    fun parseToken(r: OAuthHttp.Reply): TokenSet {
        if (r.code !in 200..299) {
            val err = errorCode(r.body)
            val kind = if (err == "invalid_grant") OAuthException.Kind.INVALID_GRANT else OAuthException.Kind.TOKEN
            throw OAuthException(kind, "token request refused (${err ?: "HTTP ${r.code}"})")
        }
        val o = runCatching { JSONObject(r.body) }.getOrNull() ?: throw OAuthException(OAuthException.Kind.TOKEN, "token answer is not JSON")
        val access = o.optString("access_token")
        if (access.isBlank()) throw OAuthException(OAuthException.Kind.TOKEN, "token answer without an access token")
        val type = o.optString("token_type", "Bearer")
        if (!type.equals("bearer", ignoreCase = true)) throw OAuthException(OAuthException.Kind.TOKEN, "unsupported token type")
        val refresh = o.optString("refresh_token").ifBlank { null }
        val expires = if (o.has("expires_in")) o.optLong("expires_in", 0L).takeIf { it > 0 } else null
        return TokenSet(access.toCharArray(), refresh?.toCharArray(), expires, emailOf(o.optString("id_token").ifBlank { null }))
    }

    /** The `email` claim of an id_token, for display only (« Connecté · <email> »); the token itself is not kept. */
    fun emailOf(idToken: String?): String? = runCatching {
        val payload = idToken?.split('.')?.getOrNull(1) ?: return null
        JSONObject(String(Base64.getUrlDecoder().decode(payload.padEnd((payload.length + 3) / 4 * 4, '=')))).optString("email").ifBlank { null }
    }.getOrNull()

    // ---- helpers ---------------------------------------------------------------------------------------------
    /** MCPX-A6-c: the PRM's `resource` is the MCP URL itself or a path prefix of it on the same https origin. */
    fun resourceMatches(resource: String?, mcpUrl: String): Boolean {
        if (!isHttps(resource) || !isHttps(mcpUrl)) return false
        val r = runCatching { URI(resource!!) }.getOrNull() ?: return false
        val m = runCatching { URI(mcpUrl) }.getOrNull() ?: return false
        if (!origin(r).equals(origin(m), ignoreCase = true)) return false
        val rp = r.rawPath.orEmpty().trimEnd('/')
        val mp = m.rawPath.orEmpty().trimEnd('/')
        return mp == rp || mp.startsWith("$rp/")
    }

    /** MCPX-A6-d (RV-MCPX2 SHOULD-2): a redirect hop for an OAuth GET; a hop that leaves https is refused. */
    fun redirectTarget(from: String, location: String): String {
        val next = java.net.URL(java.net.URL(from), location).toString()
        if (!isHttps(next)) throw java.io.IOException("an OAuth redirect to a non-https address was refused")
        return next
    }

    fun isHttps(url: String?): Boolean = runCatching { URI(url!!).let { it.scheme.equals("https", true) && !it.host.isNullOrBlank() } }.getOrDefault(false)

    private fun origin(u: URI): String = u.scheme.lowercase() + "://" + u.rawAuthority

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }

    private fun errorCode(body: String): String? = runCatching { JSONObject(body).optString("error").ifBlank { null } }.getOrNull()
        ?.takeIf { Regex("[a-z_]{1,64}").matches(it) }

    private fun errorText(body: String): String = runCatching { JSONObject(body).optString("error_description") }.getOrDefault("").take(200)

    fun form(m: Map<String, String>): String = m.entries.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

class OAuthException(val kind: Kind, message: String) : Exception(message) {
    enum class Kind { DISCOVERY, REDIRECT_REFUSED, REGISTRATION, TOKEN, INVALID_GRANT, STATE, NOT_CONNECTED }
}

/** The OAuth client's only I/O (fake in tests). Bodies are never logged. */
interface OAuthHttp {
    class Reply(val code: Int, val headers: Map<String, List<String>>, val body: String) {
        fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
    }

    fun get(url: String): Reply
    fun postForm(url: String, form: Map<String, String>): Reply
    fun postJson(url: String, json: String, extraHeaders: Map<String, String> = emptyMap()): Reply
}

/** [OAuthHttp] on HttpURLConnection (no new dependency, plan §5.4). */
object UrlConnectionOAuthHttp : OAuthHttp {
    override fun get(url: String) = call(url, "GET", null, null, emptyMap())
    override fun postForm(url: String, form: Map<String, String>) = call(url, "POST", McpOAuth.form(form), "application/x-www-form-urlencoded", emptyMap())
    override fun postJson(url: String, json: String, extraHeaders: Map<String, String>) = call(url, "POST", json, "application/json", extraHeaders)

    private fun call(url: String, method: String, body: String?, type: String?, extra: Map<String, String>, hops: Int = 0): OAuthHttp.Reply {
        // MCPX-A5-b: OAuth endpoints come from the server's own metadata, so they get the MCP server's destination check and
        // pin (MCPX-A4-b): public addresses only (never the phone's loopback/LAN/metadata IPs), resolved once per request;
        // a GET redirect is followed by hand and re-checked at every hop (at most 3).
        val pin = McpDestination.pin(url, allowPrivate = false)
        val bytes = body?.toByteArray()
        val c = McpDestination.open(url, pin).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            extra.forEach { (k, v) -> setRequestProperty(k, v) }
            // MCPFIX-c: a streamed body is never silently re-POSTed by the HTTP stack (a replayed refresh could burn a
            // rotated refresh token, a replayed registration could register twice).
            if (bytes != null) { doOutput = true; setRequestProperty("Content-Type", type); setFixedLengthStreamingMode(bytes.size) }
        }
        try {
            if (bytes != null) c.outputStream.use { it.write(bytes) }
            val code = c.responseCode
            val location = c.getHeaderField("Location")
            if (method == "GET" && code in 300..399 && location != null && hops < 3) {
                return call(McpOAuth.redirectTarget(url, location), method, body, type, extra, hops + 1)
            }
            val text = runCatching { (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { r -> r.readText().take(256_000) } }.getOrNull().orEmpty()
            val headers = HashMap<String, List<String>>()
            c.headerFields.forEach { (k: String?, v: List<String>) -> if (k != null) headers[k] = v }
            return OAuthHttp.Reply(code, headers, text)
        } finally {
            c.disconnect()
        }
    }
}
