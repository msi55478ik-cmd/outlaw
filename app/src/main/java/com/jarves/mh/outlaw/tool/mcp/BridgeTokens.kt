package com.jarves.mh.outlaw.tool.mcp

import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * v22-mcp R2 (critic 2-S1): the bridge's tokens, one per (project, engine session), never one per project shared by every
 * engine. Claude, agy and each ACP engine of a project get their own random 256-bit token, so a token found in one engine's
 * config opens only that engine's session of that project, and [forget] revokes every token of a project at once (project
 * deleted, bridge closed). A token is stable for the life of the process so a warm engine keeps its config (its warm key
 * includes the config text: a new token per turn would restart it every turn).
 *
 * What this cannot do, said plainly: inside PRoot every agent runs under the same Linux uid, so file modes (0600/0700)
 * keep tokens away from other users and apps, not from an agent of another project that goes looking. That agent would
 * still get only the token's own project and engine session, and every non-read call still goes through the approval
 * gate in that project's mode.
 */
class BridgeTokens(private val random: SecureRandom = SecureRandom()) {
    data class Key(val projectId: String, val session: String)

    private val byKey = ConcurrentHashMap<Key, String>()

    /** The token of [projectId]'s [session] (minted on first use). */
    fun tokenFor(projectId: String, session: String): String =
        byKey.computeIfAbsent(Key(projectId, normalize(session))) { newToken() }

    /** The (project, session) a presented token belongs to; null for an unknown or revoked token. Constant-time compare. */
    fun find(token: String): Key? {
        if (token.isEmpty()) return null
        val presented = token.toByteArray(Charsets.UTF_8)
        var hit: Key? = null
        for ((k, v) in byKey) if (java.security.MessageDigest.isEqual(v.toByteArray(Charsets.UTF_8), presented)) hit = k
        return hit
    }

    /** Revokes every session token of [projectId]. */
    fun forget(projectId: String) { byKey.keys.removeIf { it.projectId == projectId } }

    fun clear() = byKey.clear()

    private fun newToken(): String = ByteArray(32).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    companion object {
        const val CLAUDE = "claude"
        const val AGY = "agy"
        /** A session name for an ACP engine (`acp:cursor`, `acp:copilot`…). */
        fun acp(engine: String): String = "acp:" + normalize(engine)

        internal fun normalize(session: String): String =
            session.lowercase().filter { it.isLetterOrDigit() || it == ':' || it == '-' || it == '_' }.ifBlank { "default" }
    }
}
