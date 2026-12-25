package com.jarves.mh.outlaw.tool.mcp.oauth

import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import java.io.File
import org.json.JSONObject

/**
 * MCPX-B: where an MCP server's OAuth connection lives. Secrets (access token, refresh token, the pending PKCE
 * verifier) are ONLY in the [SecretVault] (MCPX-A's API, unchanged); the small JSON [file] keeps the public facts
 * (endpoints, public client_id, redirect, expiry, the account's email, status) and never a secret.
 */
class OAuthStore(private val vault: SecretVault, private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    enum class Status { DISCONNECTED, CONNECTED, NEEDS_REAUTH, UNAVAILABLE }

    data class Meta(
        val issuer: String,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String?,
        val clientId: String?,
        val redirect: String?,
        val resource: String,
        val scope: String?,
        val expiresAtMs: Long?,
        val email: String?,
        val status: Status,
        val refreshedAtMs: Long,
    ) {
        val server: McpOAuth.AuthServer get() = McpOAuth.AuthServer(issuer, authorizationEndpoint, tokenEndpoint, registrationEndpoint, emptyList())
    }

    data class Pending(val state: String, val redirect: String, val atMs: Long)

    private val lock = Any()

    fun accessHandle(id: String) = SecretHandle.of(NS, "oauth.$id.access")
    fun refreshHandle(id: String) = SecretHandle.of(NS, "oauth.$id.refresh")
    private fun verifierHandle(id: String) = SecretHandle.of(NS, "oauth.$id.pkce")

    private fun read(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
    private fun write(o: JSONObject) { file.parentFile?.mkdirs(); com.jarves.mh.outlaw.tool.fs.writeAtomically(file, o.toString()) }
    private fun entry(id: String): JSONObject? = read().optJSONObject(id)
    private fun edit(id: String, f: (JSONObject) -> Unit) = synchronized(lock) {
        val o = read(); val e = o.optJSONObject(id) ?: JSONObject(); f(e); write(o.put(id, e))
    }

    fun meta(id: String): Meta? = synchronized(lock) {
        val e = entry(id) ?: return null
        if (e.optString("tokenEndpoint").isBlank()) return null
        Meta(
            e.optString("issuer"), e.optString("authorizationEndpoint"), e.optString("tokenEndpoint"),
            e.optString("registrationEndpoint").ifBlank { null }, e.optString("clientId").ifBlank { null },
            e.optString("redirect").ifBlank { null }, e.optString("resource"), e.optString("scope").ifBlank { null },
            if (e.has("expiresAt")) e.optLong("expiresAt") else null, e.optString("email").ifBlank { null },
            runCatching { Status.valueOf(e.optString("status")) }.getOrDefault(Status.DISCONNECTED), e.optLong("refreshedAt", 0L),
        )
    }

    fun status(id: String): Status {
        val e = synchronized(lock) { entry(id) } ?: return Status.DISCONNECTED
        val s = runCatching { Status.valueOf(e.optString("status")) }.getOrDefault(Status.DISCONNECTED)
        return if (s == Status.CONNECTED && !vault.exists(accessHandle(id))) Status.DISCONNECTED else s
    }

    fun email(id: String): String? = synchronized(lock) { entry(id)?.optString("email")?.ifBlank { null } }

    fun saveDiscovery(id: String, d: McpOAuth.Discovery, clientId: String, redirect: String) = edit(id) { e ->
        e.put("issuer", d.server.issuer).put("authorizationEndpoint", d.server.authorizationEndpoint).put("tokenEndpoint", d.server.tokenEndpoint)
            .put("registrationEndpoint", d.server.registrationEndpoint ?: "").put("clientId", clientId).put("redirect", redirect)
            .put("resource", d.resource).put("scope", d.scope ?: "")
    }

    fun savePending(id: String, state: String, redirect: String, verifier: String) {
        vault.store(NS, verifierHandle(id).slot, "OAuth PKCE · $id", verifier.toCharArray(), "oauth")
        edit(id) { e -> e.put("pending", JSONObject().put("state", state).put("redirect", redirect).put("at", clock())) }
    }

    fun pending(id: String): Pending? = synchronized(lock) {
        entry(id)?.optJSONObject("pending")?.let { Pending(it.optString("state"), it.optString("redirect"), it.optLong("at")) }
    }

    /** The server id whose pending authorization carries [state] (constant-time compare), or null. */
    fun idForState(state: String): String? = synchronized(lock) {
        val o = read()
        o.keys().asSequence().firstOrNull { k -> o.optJSONObject(k)?.optJSONObject("pending")?.optString("state")?.let { constantEq(it, state) } == true }
    }

    fun pendingVerifier(id: String): CharArray? = vault.resolve(verifierHandle(id))

    fun clearPending(id: String) {
        runCatching { vault.remove(verifierHandle(id)) }
        edit(id) { it.remove("pending") }
    }

    /** Tokens into the vault (wiped from memory after); a missing refresh token keeps the previous one (no rotation). */
    fun saveTokens(id: String, t: McpOAuth.TokenSet, label: String) {
        try {
            vault.store(NS, accessHandle(id).slot, "$label · OAuth", t.accessToken.copyOf(), "oauth")
            t.refreshToken?.let { vault.store(NS, refreshHandle(id).slot, "$label · OAuth refresh", it.copyOf(), "oauth") }
            val now = clock()
            edit(id) { e ->
                e.put("status", Status.CONNECTED.name).put("refreshedAt", now)
                if (t.expiresInSec != null) e.put("expiresAt", now + t.expiresInSec * 1000) else e.remove("expiresAt")
                t.email?.let { e.put("email", it) }
            }
        } finally { t.wipe() }
    }

    fun resolveAccess(id: String): CharArray? = vault.resolve(accessHandle(id))
    fun resolveRefresh(id: String): CharArray? = vault.resolve(refreshHandle(id))

    fun setStatus(id: String, s: Status) = edit(id) { it.put("status", s.name) }

    /** « Se déconnecter »: every secret of [id] leaves the vault; the public registration (client_id) is kept for next time. */
    fun disconnect(id: String) {
        listOf(accessHandle(id), refreshHandle(id), verifierHandle(id)).forEach { h -> runCatching { vault.remove(h) } }
        edit(id) { e -> e.put("status", Status.DISCONNECTED.name); e.remove("email"); e.remove("expiresAt"); e.remove("pending") }
    }

    companion object {
        const val NS = "outlaw.mcp"
        fun constantEq(a: String, b: String): Boolean = java.security.MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }
}
