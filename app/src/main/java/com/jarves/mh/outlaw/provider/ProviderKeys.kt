package com.jarves.mh.outlaw.provider

import kotlinx.coroutines.flow.StateFlow

/**
 * The provider-key model behind the single « Clés & moteurs » screen (C25 22:23Z). One list for every key the person
 * gave Outlaw, whichever engine uses it: the native engine reads it through [ProviderKeyStore.secret]; CLI engines
 * (Claude Code, dsh, agy's Gemini-key route) get the same secret injected into their environment by their bridge.
 * Secrets are encrypted with an Android Keystore key (H2's implementation); the UI only ever sees [ProviderKey].
 */
data class ProviderKey(
    val alias: String,
    val provider: ProviderId,
    /** The person's own name for it (« Perso », « Boulot »). */
    val label: String,
    /** Last 4 characters, for display only. */
    val hint: String,
    val baseUrl: String,
    val status: KeyStatus,
    val checkedAtMillis: Long? = null,
)

enum class KeyStatus { UNCHECKED, OK, INVALID, NO_QUOTA, UNREACHABLE }

interface ProviderKeyStore {
    val keys: StateFlow<List<ProviderKey>>
    /** Stores (encrypts) [secret]; the array is wiped by the store after use. Returns the new alias. */
    suspend fun put(provider: ProviderId, label: String, secret: CharArray, baseUrl: String = provider.defaultBaseUrl): String
    /** The decrypted secret for one request; null when the alias is gone or the Keystore key was invalidated. */
    suspend fun secret(alias: String): CharArray?
    /** One cheap authenticated call (list models) and the resulting status, also written into [keys]. */
    suspend fun check(alias: String): KeyStatus
    suspend fun remove(alias: String)
    /**
     * What a real request just learned about the key (a confirmed AUTH refusal → INVALID, a QUOTA refusal → NO_QUOTA),
     * written into [keys] so the next run ranks it accordingly. Abstract on purpose (RV-H1b2 SHOULD 3): a store that
     * cannot record it must say so in its own body, never lose the marks silently. A no-op for an unknown alias.
     */
    suspend fun markStatus(alias: String, status: KeyStatus)
}
