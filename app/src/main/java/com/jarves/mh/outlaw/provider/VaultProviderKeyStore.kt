package com.jarves.mh.outlaw.provider

import android.content.Context
import androidx.core.content.edit
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.runtime.AgyKeyMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Where secrets live (encrypted). [namespace] groups keys per vendor so a CLI bridge can read the same pool. */
interface SecretBackend {
    fun add(namespace: String, label: String, secret: CharArray): String
    fun get(namespace: String, id: String): CharArray?
    fun remove(namespace: String, id: String)
}

/** Where the non-secret key metadata (label, hint, base URL, status) lives, as one small JSON document. */
interface KeyMetaStore {
    fun load(): String?
    fun save(json: String)
}

/**
 * The « Clés & moteurs » key store (§7.2). Secrets are encrypted by [ApiKeyVault] (AES-GCM with an Android Keystore
 * key, never exported) and only leave through [secret] for one request; metadata (label, last-4 hint, base URL, status)
 * is kept apart so the UI can list keys without decrypting anything. Nothing here logs a secret; [ProviderKey.hint] is
 * the last 4 characters only. One Gemini key serves both the native engine and agy's `modelProvider gemini` route
 * (namespace [AgyKeyMode.VAULT_ID]); every other vendor gets its own « outlaw.<id> » pool. New app: starts empty, no 0.4 import.
 */
class VaultProviderKeyStore(
    private val backend: SecretBackend,
    private val meta: KeyMetaStore,
    /** One cheap authenticated call; default = list models through [ProviderModels]. */
    private val checker: suspend (ProviderId, String, CharArray) -> KeyStatus,
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ProviderKeyStore {
    private val mutex = Mutex()
    private val state = MutableStateFlow(readMeta())
    override val keys: StateFlow<List<ProviderKey>> = state

    override suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String): String = withContext(io) {
        mutex.withLock {
            try {
                val url = baseUrl.trim().trimEnd('/').ifEmpty { provider.defaultBaseUrl }
                // RV-H2 MUST 6: a typed URL that is empty or not absolute http(s) is refused here, not at the first request.
                // RV-H2b SHOULD: checked before the key is copied, so a refusal leaves no cleaned copy behind.
                require(isValidBaseUrl(url)) { "adresse du serveur invalide (https://…)" }
                val clean = clean(secret)
                try {
                    require(clean.isNotEmpty()) { "clé vide" }
                    val ns = namespaceFor(provider)
                    val id = backend.add(ns, label.trim().ifEmpty { provider.stableId }.take(60), clean)
                    val alias = "${provider.stableId}:$id"
                    val key = ProviderKey(
                        alias = alias,
                        provider = provider,
                        label = label.trim().ifEmpty { defaultLabel(provider, state.value) }.take(60),
                        hint = String(clean.copyOfRange((clean.size - 4).coerceAtLeast(0), clean.size)),
                        baseUrl = url,
                        status = KeyStatus.UNCHECKED,
                    )
                    write(state.value + key)
                    alias
                } finally {
                    clean.fill('\u0000')
                }
            } finally {
                secret.fill('\u0000')
            }
        }
    }

    override suspend fun secret(alias: String): CharArray? = withContext(io) {
        val key = state.value.firstOrNull { it.alias == alias } ?: return@withContext null
        runCatching { backend.get(namespaceFor(key.provider), alias.substringAfter(':')) }.getOrNull()
    }

    override suspend fun check(alias: String): KeyStatus {
        val key = state.value.firstOrNull { it.alias == alias } ?: return KeyStatus.INVALID
        // RV-H1b2 MUST 1a: a secret the phone cannot read right now (Keystore hiccup, device locked) says nothing about
        // the key at the provider: reported as UNREACHABLE for this check, and the stored status is left as it was.
        val s = secret(alias)?.takeIf { it.isNotEmpty() } ?: return KeyStatus.UNREACHABLE
        val status = try {
            checker(key.provider, key.baseUrl, s)
        } finally {
            s.fill('\u0000')
        }
        setStatus(alias, status)
        return status
    }

    override suspend fun remove(alias: String) = withContext(io) {
        mutex.withLock {
            val key = state.value.firstOrNull { it.alias == alias } ?: return@withLock
            runCatching { backend.remove(namespaceFor(key.provider), alias.substringAfter(':')) }
            write(state.value.filterNot { it.alias == alias })
        }
    }

    /** Renames a key (the person's own label). */
    suspend fun rename(alias: String, label: String) = withContext(io) {
        mutex.withLock { write(state.value.map { if (it.alias == alias) it.copy(label = label.trim().take(60).ifEmpty { it.label }) else it }) }
    }

    /** The first usable key for a vendor (OK first, then unchecked), for the default route. */
    fun firstFor(provider: ProviderId): ProviderKey? =
        state.value.filter { it.provider == provider && it.status != KeyStatus.INVALID }.minByOrNull { if (it.status == KeyStatus.OK) 0 else 1 }

    override suspend fun markStatus(alias: String, status: KeyStatus) {
        if (state.value.any { it.alias == alias }) setStatus(alias, status)
    }

    private suspend fun setStatus(alias: String, status: KeyStatus) = withContext(io) {
        mutex.withLock { write(state.value.map { if (it.alias == alias) it.copy(status = status, checkedAtMillis = clock()) else it }) }
    }

    private fun write(list: List<ProviderKey>) {
        val arr = JSONArray()
        list.forEach { k ->
            arr.put(
                JSONObject().put("alias", k.alias).put("provider", k.provider.stableId).put("label", k.label).put("hint", k.hint)
                    .put("baseUrl", k.baseUrl).put("status", k.status.name).put("checkedAt", k.checkedAtMillis ?: 0L),
            )
        }
        meta.save(JSONObject().put("v", 1).put("keys", arr).toString())
        state.value = list
    }

    private fun readMeta(): List<ProviderKey> = runCatching {
        val arr = JSONObject(meta.load() ?: return emptyList()).optJSONArray("keys") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val provider = ProviderId.entries.firstOrNull { it.stableId == o.optString("provider") } ?: return@mapNotNull null
            ProviderKey(
                alias = o.optString("alias"),
                provider = provider,
                label = o.optString("label"),
                hint = o.optString("hint"),
                baseUrl = o.optString("baseUrl").ifEmpty { provider.defaultBaseUrl },
                status = runCatching { KeyStatus.valueOf(o.optString("status")) }.getOrDefault(KeyStatus.UNCHECKED),
                checkedAtMillis = o.optLong("checkedAt").takeIf { it > 0 },
            )
        }
    }.getOrDefault(emptyList())

    companion object {
        /** An absolute http(s) URL with a host (what UrlConnectionTransport can open). */
        fun isValidBaseUrl(url: String): Boolean = runCatching {
            val u = java.net.URI(url)
            // RV-H2b SHOULD: java.net.URI leaves host null for names it cannot parse as a server (e.g. "my_server:8080",
            // a local OpenAI-compatible server); fall back to the authority's host part. Cleartext http is allowed by
            // res/xml/network_security_config.xml (base-config cleartextTrafficPermitted), so 127.0.0.1/Ollama works.
            val host = u.host ?: u.rawAuthority?.substringAfterLast('@')?.substringBefore(':')
            (u.scheme == "https" || u.scheme == "http") && !host.isNullOrEmpty() && host.all { it.isLetterOrDigit() || it in "._-[]" }
        }.getOrDefault(false)

        fun namespaceFor(provider: ProviderId): String = if (provider == ProviderId.GEMINI) AgyKeyMode.VAULT_ID else "outlaw.${provider.stableId}"

        /** Keys never contain whitespace; a pasted « Bearer » prefix or a wrapped line is cleaned (as ApiKeyVault does). */
        fun clean(secret: CharArray): CharArray {
            val s = secret.filterNot(Char::isWhitespace).toCharArray()
            val bearer = s.size > 7 && String(s, 0, 6).equals("Bearer", ignoreCase = true)
            return if (bearer) s.copyOfRange(6, s.size).also { s.fill('\u0000') } else s
        }

        private fun defaultLabel(provider: ProviderId, existing: List<ProviderKey>): String {
            val n = existing.count { it.provider == provider }
            return if (n == 0) "Perso" else "Clé ${n + 1}"
        }

        /** The production store: ApiKeyVault (Android Keystore) + a private SharedPreferences file for metadata. */
        fun android(context: Context, models: ProviderModels = ProviderModels()): VaultProviderKeyStore {
            val vault = ApiKeyVault(context)
            val prefs = context.getSharedPreferences("outlaw_provider_keys", Context.MODE_PRIVATE)
            return VaultProviderKeyStore(
                backend = ApiKeyVaultBackend(vault),
                meta = object : KeyMetaStore {
                    override fun load(): String? = prefs.getString("meta", null)
                    override fun save(json: String) { prefs.edit { putString("meta", json) } }
                },
                checker = { provider, baseUrl, secret ->
                    when (val r = models.list(provider, baseUrl, String(secret))) {
                        is ModelListResult.Ok -> KeyStatus.OK
                        is ModelListResult.Failed -> r.status
                    }
                },
            )
        }
    }
}

/** [SecretBackend] over the app's existing [ApiKeyVault] (AES-GCM, Android Keystore). */
class ApiKeyVaultBackend(private val vault: ApiKeyVault) : SecretBackend {
    override fun add(namespace: String, label: String, secret: CharArray): String = vault.add(namespace, label, String(secret)).id
    override fun get(namespace: String, id: String): CharArray? = vault.credentials(namespace).firstOrNull { it.id == id }?.secret?.toCharArray()
    override fun remove(namespace: String, id: String) = vault.remove(namespace, id)
}
