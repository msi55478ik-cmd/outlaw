package com.jarves.mh.outlaw.vault

import java.io.File
import android.content.Context
import android.content.SharedPreferences
import com.jarves.mh.outlaw.provider.ApiKeyVaultBackend
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** What the « Coffre » list shows: never the value (the last 4 come from [lastFour], computed on demand). */
data class VaultEntryInfo(val handle: SecretHandle, val label: String, val service: String, val storedAtMs: Long)

/**
 * MCPX-A (plan §3.2): the secret vault. The UI (vault card, « Coffre » page) and the transport edge are its only callers;
 * nothing a model can read ever receives a value from it. [store] takes ownership of [secret] and zero-fills it.
 * Every stored or resolved value is registered with [VaultMask] so any accidental echo is masked before it is
 * journaled or sent to a model. Blocking calls (the Keystore AES/GCM work is sub-millisecond; DECISION MCPX-A1).
 */
interface SecretVault {
    fun store(namespace: String, slot: String, label: String, secret: CharArray, service: String = ""): SecretHandle
    fun resolve(handle: SecretHandle): CharArray?
    fun exists(handle: SecretHandle): Boolean
    fun remove(handle: SecretHandle)
    fun list(): List<VaultEntryInfo>
}

/** « ••••1234 »: the last four characters only, or null when the handle does not resolve (or the value is too short). */
fun SecretVault.lastFour(handle: SecretHandle): String? {
    val v = resolve(handle) ?: return null
    return try { if (v.size >= 8) String(v, v.size - 4, 4) else null } finally { v.fill('\u0000') }
}

/** Tests and previews. Same contract as [KeystoreSecretVault]. */
class InMemorySecretVault(private val clock: () -> Long = System::currentTimeMillis) : SecretVault {
    private val values = ConcurrentHashMap<String, CharArray>()
    private val infos = ConcurrentHashMap<String, VaultEntryInfo>()

    override fun store(namespace: String, slot: String, label: String, secret: CharArray, service: String): SecretHandle {
        val h = SecretHandle.of(namespace, slot)
        try {
            require(secret.isNotEmpty()) { "empty secret" }
            values.put(h.ref, secret.copyOf())?.fill('\u0000')
            infos[h.ref] = VaultEntryInfo(h, label, service, clock())
            VaultMask.remember(secret)
        } finally { secret.fill('\u0000') }
        return h
    }

    override fun resolve(handle: SecretHandle): CharArray? = values[handle.ref]?.copyOf()?.also { VaultMask.remember(it) }
    override fun exists(handle: SecretHandle): Boolean = values.containsKey(handle.ref)
    override fun remove(handle: SecretHandle) {
        values.remove(handle.ref)?.fill('\u0000')
        infos.remove(handle.ref)
    }
    override fun list(): List<VaultEntryInfo> = infos.values.sortedBy { it.handle.ref }
}

/**
 * The device vault: values on [ApiKeyVaultBackend] (AES/GCM with the Android Keystore key, the provider keys' vault),
 * namespace [BACKEND_NS]; the handle -> backend id index (ids, labels, dates — no value) in a private prefs file.
 */
class KeystoreSecretVault(
    // SEC12 (RV-SEC12 MUST-1): any SecretBackend (production passes ApiKeyVaultBackend, unchanged); lets a test fail an add.
    private val backend: com.jarves.mh.outlaw.provider.SecretBackend,
    private val index: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
) : SecretVault {
    private val lock = Any()

    override fun store(namespace: String, slot: String, label: String, secret: CharArray, service: String): SecretHandle {
        val h = SecretHandle.of(namespace, slot)
        try {
            require(secret.isNotEmpty()) { "empty secret" }
            synchronized(lock) {
                // SEC12 (RV-MCPX S-10): add, then point the index at it, THEN remove the old value — a failed add leaves the
                // old key in place and resolvable (was: removed first, so a failed add lost it). The frozen API is unchanged.
                val oldId = entry(h)?.optString("id")?.takeIf { it.isNotEmpty() }
                VaultMask.remember(secret)
                val id = backend.add(BACKEND_NS, h.ref, secret.copyOf())
                val o = JSONObject().put("id", id).put("label", label).put("service", service).put("at", clock())
                index.edit().putString(h.ref, o.toString()).apply()
                if (oldId != null && oldId != id) runCatching { backend.remove(BACKEND_NS, oldId) }
            }
        } finally { secret.fill('\u0000') }
        return h
    }

    override fun resolve(handle: SecretHandle): CharArray? {
        val id = entry(handle)?.optString("id")?.takeIf { it.isNotEmpty() } ?: return null
        return backend.get(BACKEND_NS, id)?.also { VaultMask.remember(it) }
    }

    override fun exists(handle: SecretHandle): Boolean = entry(handle) != null

    override fun remove(handle: SecretHandle) = synchronized(lock) {
        entry(handle)?.let { runCatching { backend.remove(BACKEND_NS, it.getString("id")) } }
        index.edit().remove(handle.ref).apply()
    }

    override fun list(): List<VaultEntryInfo> = index.all.keys.mapNotNull { k ->
        val h = SecretHandle.parse(k) ?: return@mapNotNull null
        val o = entry(h) ?: return@mapNotNull null
        VaultEntryInfo(h, o.optString("label"), o.optString("service"), o.optLong("at"))
    }.sortedBy { it.handle.ref }

    private fun entry(h: SecretHandle): JSONObject? = index.getString(h.ref, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    companion object {
        const val BACKEND_NS = "outlaw.vault"
        @Volatile private var app: KeystoreSecretVault? = null
        fun forApp(context: Context): KeystoreSecretVault = app ?: synchronized(this) {
            McpKeyOrigins.appFile = File(context.filesDir, "mcp_key_origins.json") // MCPX-A7-c
            app ?: KeystoreSecretVault(
                ApiKeyVaultBackend(com.jarves.mh.data.ApiKeyVault(context.applicationContext)),
                context.applicationContext.getSharedPreferences("outlaw_secret_vault", Context.MODE_PRIVATE),
            ).also { app = it }
        }
    }
}
