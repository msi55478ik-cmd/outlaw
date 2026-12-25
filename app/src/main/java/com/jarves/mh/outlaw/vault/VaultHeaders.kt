package com.jarves.mh.outlaw.vault

/** A handle that does not resolve: its message names the ref only. */
class MissingSecretException(val handle: SecretHandle) : IllegalStateException("missing vault entry ${handle.ref}")

/**
 * MCPX-A (plan §3.3): the transport edge. Header (or env) values may carry a handle (`Bearer vault:outlaw.mcp/x`);
 * each is replaced by its value here, right before the request is built, and nowhere earlier.
 */
object VaultHeaders {
    fun hasHandle(value: String): Boolean = SecretHandle.IN_TEXT.containsMatchIn(value)

    fun resolveValue(value: String, vault: SecretVault): String {
        if (!hasHandle(value)) return value
        return SecretHandle.IN_TEXT.replace(value) { m ->
            val h = SecretHandle(m.value)
            val v = vault.resolve(h) ?: throw MissingSecretException(h)
            try { String(v) } finally { v.fill('\u0000') }
        }
    }

    fun resolve(headers: Map<String, String>, vault: SecretVault): Map<String, String> =
        if (headers.values.none(::hasHandle)) headers else headers.mapValues { (_, v) -> resolveValue(v, vault) }
}
