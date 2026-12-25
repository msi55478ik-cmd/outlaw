package com.jarves.mh.hooks

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * SEC-P5e (RV-125 MUST-2) — the requests the APP itself wrote into the guest's `requests/` folder (the native port
 * [com.jarves.mh.outlaw.tool.BrokerApprovalPort] and the ACP gate [com.jarves.mh.runtime.acp.AcpPermissionGate]),
 * kept in the app process by (approvals dir, id) → the exact body written.
 *
 * The folder is guest-writable: a Linux process can swap `requests/<id>.json` between the app's write and the broker's
 * next poll. For an id registered here the broker matches the « Toujours » list and draws the card from this copy and
 * treats the file as a mirror only; the hook channel never serves these ids to the guest. The broker records the
 * sha-256 of the body it judged with the allow ([AllowLedger]); the writer accepts the allow only for its own body.
 * Registered BEFORE the file exists, forgotten after it is removed. Lost on process death = the request is gone.
 */
object OwnedRequests {
    private class Owned(val body: String, val at: Long)
    private val entries = ConcurrentHashMap<String, Owned>()

    /** ARCH-H (RV-125b #4): the app-chosen absolute path, no file I/O and nothing the guest can re-point. */
    private fun key(dir: File, id: String): String = dir.absolutePath + "\u0000" + id

    fun register(dir: File, id: String, body: String) {
        LedgerCap.trim(entries) { it.at }
        entries[key(dir, id)] = Owned(body, System.nanoTime())
    }

    /** The body the app wrote for this request, or null when the app did not write it (a hook's request). */
    fun body(dir: File, id: String): String? = entries[key(dir, id)]?.body

    fun isOwned(dir: File, id: String): Boolean = entries.containsKey(key(dir, id))

    fun forget(dir: File, id: String) { entries.remove(key(dir, id)) }

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** sha-256 of the registered body, or null when the app did not write this request. */
    fun sha256Of(dir: File, id: String): String? = body(dir, id)?.let(::sha256)
}

/**
 * ARCH-H (RV-125b #4): the in-process ledgers never drop live entries in bulk. Past [MAX] entries, the ones older than
 * a request can live are removed first; only if still full is the single oldest dropped (it fails closed: refused).
 */
internal object LedgerCap {
    const val MAX = 4096
    private val STALE_NS = (ApprovalProtocol.WAIT_SECONDS + 120) * 1_000_000_000L

    fun <V> trim(map: MutableMap<String, V>, at: (V) -> Long) {
        if (map.size < MAX) return
        val now = System.nanoTime()
        map.entries.removeIf { now - at(it.value) > STALE_NS }
        while (map.size >= MAX) {
            val oldest = map.entries.minByOrNull { at(it.value) }?.key ?: break
            map.remove(oldest)
        }
    }
}
