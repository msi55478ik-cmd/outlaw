package com.jarves.mh.hooks

import java.io.File

/**
 * ADR 0007 §1 — the never-auto-approve invariant, as code.
 *
 * An allow reply file (`replies/<slug>__<id>.json` carrying `"decision":"allow"`) has exactly three writers, one per
 * [AllowSource]. They all go through [AllowReplyWriter.allow]; nothing else in the app may build an allow reply
 * (`NeverAutoApproveInvariantTest` scans every main source file and asset for allow emitters). No timeout,
 * low-memory, background, eval, self-improvement or plugin path has a source here, so none can allow.
 */
enum class AllowSource(val reason: String, /** True only for a person's own tap on this very request. */ val byPerson: Boolean) {
    /** (a) The person tapped Autoriser (or confirmed « Toujours autoriser ») on the in-app Te demande card. */
    CARD_TAP("allowed by the user in Outlaw", byPerson = true),

    /** (b) The person tapped Autoriser on the notification and the keyguard dismiss succeeded (ApproveUnlockActivity). */
    UNLOCKED_NOTIFICATION("allowed by the user from the notification, after unlocking", byPerson = true),

    /** (c) The request matches the person's own « Toujours autoriser » list for this project (the hook script checks it too). */
    ALWAYS_LIST("always allowed in Outlaw", byPerson = false),

    /**
     * (d) AGYCUT2 1.4.2 (Guest's decision 2026-10-24, DECISIONS D-AGYCUT2-SAFE): with « Mode strict » off, a request on
     * Outlaw's fixed safe list ([SafeAutoAllow]: an edit inside the active project, or one read-only command — ls, find,
     * cat, head, tail, grep, git status/diff/log, a debug build — parsed strictly, no chaining). Nothing else.
     */
    SAFE_LIST("allowed by Outlaw's safe list (Mode strict off)", byPerson = false),

    /**
     * (e) Approvals rework (Guest's decision 2026-10-26 10:18Z): the project's approval LEVEL lets this kind through —
     * « Auto » ([ApprovalPolicy]'s safe kinds: searches, reads, edits in the project, tests/builds, installs in the PRoot,
     * read-only MCP, memory reads, the Blender render) or « Libre » (everything but the hard-deny list and protected
     * files). Written only by the broker, after the hard-deny check; « Prudent » never writes it.
     */
    MODE_POLICY("allowed by the project's approval level (Auto/Libre)", byPerson = false),
}

/** Whether a request is still answerable: its file is present (the hook script removes it on exit) and younger than the hook's wait. */
object ApprovalLiveness {
    fun requestFile(dir: File, id: String): File = File(File(dir, "requests"), "$id.json")

    fun isLive(dir: File, id: String, now: Long): Boolean {
        if (!isSafeId(id)) return false
        val f = requestFile(dir, id)
        if (!f.isFile) return false
        // A negative age (clock skew between PRoot and the app) still counts as live; past the hook's wait it is dead.
        return now - f.lastModified() < ApprovalProtocol.WAIT_SECONDS * 1000L
    }

    /** `<slug>__<id>` that names a file inside requests/ or replies/ and nothing else (no path from an intent extra). */
    fun isSafeId(id: String): Boolean =
        id.length in 4..240 && ApprovalProtocol.SEP in id && !id.startsWith(".") && ".." !in id &&
            id.none { it == '/' || it == '\\' || it == '\u0000' || it.isISOControl() }
}

/** The one place an allow reply is written. Returns false (and writes nothing) when the request is no longer live. */
object AllowReplyWriter {
    fun allow(
        dir: File,
        id: String,
        source: AllowSource,
        now: Long = System.currentTimeMillis(),
        /**
         * H8 (scope 24): the hunk ids the person kept on the card's per-hunk review; null = the whole change. Only a
         * card tap can narrow a change; the ids are recorded in-process ([HunkLedger]) — the reply file's copy is
         * informational, never trusted (the file is guest-writable).
         */
        acceptedHunks: List<String>? = null,
        /**
         * SEC-P5e (RV-125 MUST-2): sha-256 of the request body the broker judged (card shown, « Toujours » matched).
         * null = the app's own copy of the request ([OwnedRequests]) when it wrote it (the notification shows that copy).
         */
        judgedSha256: String? = null,
    ): Boolean {
        if (!ApprovalLiveness.isLive(dir, id, now)) return false
        // Recorded in the app process BEFORE the file exists, so an in-process reader (the native port) never sees a
        // genuine allow it cannot confirm; dropped again when the write loses (first answer wins).
        AllowLedger.record(dir, id, source, judgedSha256 ?: OwnedRequests.sha256Of(dir, id))
        if (acceptedHunks != null) HunkLedger.record(dir, id, acceptedHunks)
        val body = ApprovalProtocol.allowJson(source.reason).let { json ->
            if (acceptedHunks == null) json
            else org.json.JSONObject(json.trim()).put("acceptedHunks", org.json.JSONArray(acceptedHunks)).toString() + "\n"
        }
        val written = ApprovalBroker.writeReplyFile(dir, id, body)
        if (!written) {
            AllowLedger.consume(dir, id)
            HunkLedger.forget(dir, id)
        }
        return written
    }
}

/**
 * RV-H3 MUST 1 — the app-process record of every allow [AllowReplyWriter] actually wrote (approvals dir + id → source).
 * The reply files live in the guest's `~/.outlaw/approvals`, writable by any process inside PRoot, so a reply's reason
 * string is not an authenticator: an in-process reader (BrokerApprovalPort) accepts an allow only when this ledger
 * confirms it, and consumes the entry (one answer, once). Lost on process death = refused, never allowed.
 */
object AllowLedger {
    /** SEC-P5e: the source, and the sha-256 of the request body that was judged (null = not known, a hook's request). */
    private data class Entry(val source: AllowSource, val judgedSha256: String?, val at: Long = System.nanoTime())

    private val entries = java.util.concurrent.ConcurrentHashMap<String, Entry>()

    /** ARCH-H (RV-125b #4): keyed on the app-chosen absolute path (no I/O, nothing the guest can re-point). */
    private fun key(dir: File, id: String): String = dir.absolutePath + "\u0000" + id

    internal fun record(dir: File, id: String, source: AllowSource, judgedSha256: String? = null) {
        LedgerCap.trim(entries) { it.at } // never a bulk clear of live allows
        entries[key(dir, id)] = Entry(source, judgedSha256)
    }

    /** The source AllowReplyWriter recorded for this request, removed on read; null = no allow was written by Outlaw. */
    fun consume(dir: File, id: String): AllowSource? = entries.remove(key(dir, id))?.source

    /**
     * SEC-P5e (RV-125 MUST-2): like [consume], for a request the app wrote itself: the allow counts only when the body
     * that was judged is exactly the one the app wrote ([expectedSha256]); a swapped request file gets null (refused).
     */
    fun consumeFor(dir: File, id: String, expectedSha256: String): AllowSource? =
        entries.remove(key(dir, id))?.takeIf { it.judgedSha256 == expectedSha256 }?.source

    /** Drops any record for this request (the port's cleanup after a refusal or cancel). */
    fun forget(dir: File, id: String) { entries.remove(key(dir, id)) }
}

/**
 * H8 (scope 24) — the app-process record of the hunk subset a person kept on a card (approvals dir + id → hunk ids).
 * Written only by [AllowReplyWriter.allow]; read once by the native port. It can only NARROW an allow the person gave:
 * no entry means "the whole change", and nothing here can turn a refusal into an allow.
 */
object HunkLedger {
    private val entries = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    private fun key(dir: File, id: String): String =
        (runCatching { dir.canonicalPath }.getOrNull() ?: dir.absolutePath) + "\u0000" + id

    internal fun record(dir: File, id: String, hunks: List<String>) {
        if (entries.size > 4096) entries.clear()
        entries[key(dir, id)] = hunks.toList()
    }

    /** The kept hunk ids for this request, removed on read; null = the person kept the whole change. */
    fun consume(dir: File, id: String): List<String>? = entries.remove(key(dir, id))

    fun forget(dir: File, id: String) { entries.remove(key(dir, id)) }
}
