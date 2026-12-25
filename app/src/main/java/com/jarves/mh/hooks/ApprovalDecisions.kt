package com.jarves.mh.hooks

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * SEC-P5 (P5) — the app-process record of every answer given to an approval request (approvals dir + id → reply
 * JSON), first answer wins. This, not `replies/<id>.json`, is what every reader trusts: the reply directory lives in
 * the Linux guest's HOME and any guest process can write there, so a reply file is only an informational mirror.
 * Readers: the hook channel ([ApprovalChannel], agy and Claude Code), the ACP gate and the native port. An allow is
 * only ever offered here by [AllowReplyWriter] (through [ApprovalBroker.writeReplyFile]); readers still confirm it
 * with [AllowLedger]. Lost on process death = no answer = refused.
 */
object ApprovalDecisions {
    private val lock = ReentrantLock()
    private val answered = lock.newCondition()
    private val entries = LinkedHashMap<String, String>()

    private fun key(dir: File, id: String): String =
        (runCatching { dir.canonicalPath }.getOrNull() ?: dir.absolutePath) + "\u0000" + id

    /** Records [json] as the answer for this request unless one is already recorded. true = this answer won. */
    fun offer(dir: File, id: String, json: String): Boolean = lock.withLock {
        val k = key(dir, id)
        if (entries.containsKey(k)) return false
        if (entries.size > 4096) entries.remove(entries.keys.first()) // only stale, never-read answers pile up
        entries[k] = json
        answered.signalAll()
        true
    }

    /** The recorded answer, or null; left in place (first answer wins until [forget]). */
    fun peek(dir: File, id: String): String? = lock.withLock { entries[key(dir, id)] }

    fun forget(dir: File, id: String) { lock.withLock { entries.remove(key(dir, id)) } }

    /**
     * ARCH-H (RV-125 #5): the request ids of [dir] that hold a recorded answer, whoever gave it (the card, the
     * notification's « Refuser », the unlock-allow). The broker drops those whose request file is gone.
     */
    fun idsIn(dir: File): List<String> = lock.withLock {
        val prefix = key(dir, "")
        entries.keys.filter { it.startsWith(prefix) }.map { it.substring(prefix.length) }
    }

    /**
     * Blocks the calling thread until an answer is recorded, [stillWaiting] says the request is gone, or [timeoutMs]
     * passes. null = no answer (the caller refuses).
     */
    fun await(dir: File, id: String, timeoutMs: Long, stillWaiting: () -> Boolean = { true }): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val k = key(dir, id)
        lock.withLock {
            while (true) {
                entries[k]?.let { return it }
                val left = deadline - System.currentTimeMillis()
                if (left <= 0 || !stillWaiting()) return null
                answered.await(minOf(left, 250L), TimeUnit.MILLISECONDS)
            }
        }
    }
}
