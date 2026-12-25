package com.jarves.mh.outlaw.tool.mcp.oauth

import java.net.URI

/**
 * MCPX-B: one MCP server's OAuth connection, start to finish — [begin] (discovery + registration with the redirect
 * fallback chain + PKCE + state) returns the URL to open; [complete] takes the redirect's code/state; [authorization]
 * is the header VALUE an [com.jarves.mh.tools.McpServer] carries — a vault handle, resolved at the transport edge;
 * [headersAfter401] is the transport's one retry after a 401 (refresh with rotation, or « reconnexion nécessaire »).
 */
class McpOAuthFlow(
    val store: OAuthStore,
    private val http: OAuthHttp = UrlConnectionOAuthHttp,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    class Begun(val authorizeUrl: String, val redirect: String) {
        override fun toString() = "Begun(redirect=$redirect)"
    }

    /** Blocking (network): call off the main thread. [redirects] = the chain, custom scheme first, then loopback. */
    fun begin(id: String, mcpUrl: String, redirects: List<String>): Begun {
        val d = McpOAuth.discover(mcpUrl, http)
        val cached = store.meta(id)
        val reuse = cached?.clientId?.takeIf { cached.issuer == d.server.issuer }?.let { cid ->
            redirects.firstOrNull { sameRedirect(it, cached.redirect) }?.let { cid to it }
        }
        val (clientId, redirect) = try {
            reuse ?: McpOAuth.registerWithFallback(d.server, redirects, d.scope, http)
        } catch (e: OAuthException) {
            if (e.kind == OAuthException.Kind.REDIRECT_REFUSED) store.setStatus(id, OAuthStore.Status.UNAVAILABLE)
            throw e
        }
        store.saveDiscovery(id, d, clientId, redirect)
        val pkce = McpOAuth.pkce()
        val state = McpOAuth.newState()
        store.savePending(id, state, redirect, pkce.verifier)
        return Begun(McpOAuth.authorizeUrl(d.server, clientId, redirect, pkce.challenge, state, d.resource, d.scope), redirect)
    }

    /**
     * The redirect came back: [params] = its query (code, state, error). Returns the server id now connected.
     * A state that matches no pending authorization is refused (CSRF); an `error` answer clears the attempt.
     */
    fun complete(params: Map<String, String>, label: (String) -> String = { it }): String {
        val state = params["state"] ?: throw OAuthException(OAuthException.Kind.STATE, "redirect without state")
        val id = store.idForState(state) ?: throw OAuthException(OAuthException.Kind.STATE, "redirect state matches no pending connection")
        val pending = store.pending(id) ?: throw OAuthException(OAuthException.Kind.STATE, "no pending connection")
        params["error"]?.let { err ->
            store.clearPending(id)
            throw OAuthException(OAuthException.Kind.TOKEN, "authorization refused (${err.filter { it.isLetter() || it == '_' }.take(64)})")
        }
        val code = params["code"]?.takeIf { it.isNotBlank() } ?: throw OAuthException(OAuthException.Kind.TOKEN, "redirect without code")
        val meta = store.meta(id) ?: throw OAuthException(OAuthException.Kind.STATE, "no registration")
        val verifier = store.pendingVerifier(id) ?: throw OAuthException(OAuthException.Kind.STATE, "pending verifier missing")
        val tokens = try {
            McpOAuth.exchange(meta.server, meta.clientId ?: throw OAuthException(OAuthException.Kind.STATE, "no client"), code, String(verifier), pending.redirect, meta.resource, http)
        } finally {
            verifier.fill('\u0000')
        }
        store.saveTokens(id, tokens, label(id))
        store.clearPending(id)
        return id
    }

    /** The Authorization header value for [id]'s server: `Bearer vault:…` (a handle, never a token), or null. */
    fun authorization(id: String): String? =
        if (store.status(id) == OAuthStore.Status.CONNECTED) "Bearer " + store.accessHandle(id).ref else null

    /** Refresh with rotation. false = not connected / the refresh token was refused (status -> NEEDS_REAUTH). */
    @Synchronized
    fun refresh(id: String): Boolean {
        val meta = store.meta(id) ?: return false
        val clientId = meta.clientId ?: return false
        val rt = store.resolveRefresh(id) ?: run { store.setStatus(id, OAuthStore.Status.NEEDS_REAUTH); return false }
        return try {
            store.saveTokens(id, McpOAuth.refresh(meta.server, clientId, String(rt), meta.resource, http), id)
            true
        } catch (e: OAuthException) {
            if (e.kind == OAuthException.Kind.INVALID_GRANT || e.kind == OAuthException.Kind.TOKEN) store.setStatus(id, OAuthStore.Status.NEEDS_REAUTH)
            false
        } catch (e: java.io.IOException) {
            false
        } finally {
            rt.fill('\u0000')
        }
    }

    /**
     * The transport got a 401 having sent [sentAuthorization] (the header as configured, before resolution). MCPX-A6-b
     * (RV-MCPX2 MUST-2): the answer is always the HANDLE (`Bearer vault:…`), never the token, so the transport-edge
     * resolver applies the vault binding to the retry too. The handle itself was sent (its token refused) -> one
     * refresh with rotation, then the handle; anything else -> the handle without a refresh. Null = give up.
     */
    @Synchronized
    fun headersAfter401(id: String, sentAuthorization: String?): Map<String, String>? {
        val handle = authorization(id) ?: return null
        if (sentAuthorization != handle) return mapOf("Authorization" to handle)
        if (!refresh(id)) return null
        return authorization(id)?.let { mapOf("Authorization" to it) }
    }

    fun disconnect(id: String) = store.disconnect(id)

    companion object {
        /** Loopback redirects match on scheme/host/path whatever the port (RFC 8252 §7.3). */
        fun sameRedirect(a: String?, b: String?): Boolean {
            if (a == null || b == null) return false
            if (a == b) return true
            val ua = runCatching { URI(a) }.getOrNull() ?: return false
            val ub = runCatching { URI(b) }.getOrNull() ?: return false
            return ua.scheme == "http" && ua.host == "127.0.0.1" && ub.scheme == "http" && ub.host == "127.0.0.1" && ua.path == ub.path
        }
    }
}
