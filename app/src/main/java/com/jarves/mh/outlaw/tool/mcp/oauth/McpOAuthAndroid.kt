package com.jarves.mh.outlaw.tool.mcp.oauth

import kotlinx.coroutines.flow.first

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import com.jarves.mh.outlaw.tool.mcp.McpHttpAuth
import com.jarves.mh.outlaw.vault.KeystoreSecretVault
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * MCPX-B: the app side of MCP OAuth. « Se connecter » opens the system browser (plain ACTION_VIEW, no new
 * dependency); the redirect comes back as `outlaw://oauth/callback` (MainActivity) or to the loopback listener.
 * Tokens go to MCPX-A's vault (Keystore) only; nothing here logs a token, a code or a verifier.
 */
object McpOAuthAndroid {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var flowInstance: McpOAuthFlow? = null
    @Volatile private var loopback: LoopbackCallback? = null

    private val _changes = MutableStateFlow(0L)
    /** Bumped on every connection change (the MCP screen re-reads its snapshot). */
    val changes: StateFlow<Long> = _changes
    private val _connecting = MutableStateFlow<Set<String>>(emptySet())
    val connecting: StateFlow<Set<String>> = _connecting
    private val _lastError = MutableStateFlow<Map<String, String>>(emptyMap())
    /** A short, secret-free reason per server id for the last failed attempt (shown under the row). */
    val lastError: StateFlow<Map<String, String>> = _lastError

    @Synchronized
    fun flow(context: Context): McpOAuthFlow = flowInstance ?: run {
        val app = context.applicationContext
        val vault = KeystoreSecretVault(
            com.jarves.mh.outlaw.provider.ApiKeyVaultBackend(com.jarves.mh.data.ApiKeyVault(app)),
            app.getSharedPreferences(VAULT_INDEX_PREFS, Context.MODE_PRIVATE),
        )
        McpOAuthFlow(OAuthStore(vault, File(app.filesDir, "outlaw/mcp_oauth.json")))
    }.also { flowInstance = it }

    /** The transport's 401 answer for OAuth presets (installed with the MCP pool). */
    fun install(context: Context) {
        val app = context.applicationContext
        // MCPX-A6-b: the person's own preset server only (scope + id + URL), answered with a handle.
        McpHttpAuth.onUnauthorized = OAuthRetry.handler({ id, sent -> flow(app).headersAfter401(id, sent) }) { bump() }
    }

    fun connect(context: Context, preset: RemotePresets.Preset) {
        val app = context.applicationContext
        if (preset.id in _connecting.value) return
        _connecting.value = _connecting.value + preset.id
        _lastError.value = _lastError.value - preset.id
        scope.launch {
            try {
                loopback?.close()
                val lb = LoopbackCallback { params -> scope.launch { finish(app, params) } }.start().also { loopback = it }
                val begun = flow(app).begin(preset.id, preset.url, listOf(McpOAuth.CUSTOM_REDIRECT, lb.redirect))
                if (begun.redirect == McpOAuth.CUSTOM_REDIRECT) { lb.close(); loopback = null }
                app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(begun.authorizeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                loopback?.close(); loopback = null
                fail(preset.id, e)
            } finally {
                bump()
            }
        }
    }

    /**
     * SEC12 (RV-MCPX S-2): [block] once [id] is CONNECTED (its access-token handle; never a value), waiting at most
     * [timeoutMs] for the person's browser sign-in. A failed or abandoned attempt calls nothing.
     */
    fun whenConnected(context: Context, id: String, timeoutMs: Long = 10 * 60_000L, block: (com.jarves.mh.outlaw.vault.SecretHandle) -> Unit) {
        val app = context.applicationContext
        scope.launch {
            val ok = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                changes.first { flow(app).store.status(id) == OAuthStore.Status.CONNECTED && id !in _connecting.value }
            } != null
            if (ok) block(flow(app).store.accessHandle(id))
        }
    }

    /** MainActivity hands every `outlaw://oauth/…` intent here; true = it was ours. */
    fun handleRedirect(context: Context, uri: String?): Boolean {
        if (!OAuthCallback.isCallback(uri)) return false
        val app = context.applicationContext
        val params = OAuthCallback.query(uri!!)
        scope.launch { finish(app, params) }
        return true
    }

    private fun finish(app: Context, params: Map<String, String>) {
        val id = params["state"]?.let { flow(app).store.idForState(it) }
        try {
            flow(app).complete(params) { pid -> RemotePresets.all.firstOrNull { it.id == pid }?.id?.replaceFirstChar(Char::uppercase) ?: pid }
            loopback?.close(); loopback = null
        } catch (e: Exception) {
            if (id != null) fail(id, e)
        } finally {
            if (id != null) _connecting.value = _connecting.value - id
            bump()
        }
    }

    fun disconnect(context: Context, id: String) {
        val app = context.applicationContext
        scope.launch { flow(app).disconnect(id); _connecting.value = _connecting.value - id; bump() }
    }

    private fun fail(id: String, e: Exception) {
        _connecting.value = _connecting.value - id
        val kind = (e as? OAuthException)?.kind?.name ?: "NETWORK"
        _lastError.value = _lastError.value + (id to kind)
    }

    private fun bump() { _changes.value = _changes.value + 1 }

    /** MCPX-A's KeystoreSecretVault index (DECISION MCPX-A1); shared so a handle resolves from either side. */
    const val VAULT_INDEX_PREFS = "outlaw_secret_vault"
}
