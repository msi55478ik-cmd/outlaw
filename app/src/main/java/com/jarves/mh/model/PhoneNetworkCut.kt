package com.jarves.mh.model

/**
 * v2j (Guest 2026-10-25 10:30Z, 4G with two SIMs: `write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused
 * connection abort`): the phone itself cut an OPEN connection — ECONNABORTED (Android tears down the sockets of a network
 * that went away or changed), ECONNRESET, EPIPE. Not « Google is unreachable » and not DNS: retrying on a fresh connection,
 * or switching Wi-Fi/4G, is the answer. Pure, unit-tested (PhoneNetworkCutTest).
 */
object PhoneNetworkCut {
    private val WORDS = listOf(
        "software caused connection abort", "connection abort", "econnaborted",
        "connection reset", "econnreset",
        "broken pipe", "epipe",
        // Outlaw's own English sentence for it (ANTIGRAVITY_PHONE_NETWORK_ERROR), so it keeps its class when re-read.
        "network cut the connection",
    )

    /** The errno names (`econnaborted`…) only as whole words, so a longer identifier holding one never matches. */
    private val ERRNO_WORDS = WORDS.filter { it.startsWith("e") && ' ' !in it }.map { Regex("\\b$it\\b") }
    private val PHRASES = WORDS.filter { !(it.startsWith("e") && ' ' !in it) }

    /** Whether [raw] says an open connection was cut by the phone's network (any of the three errnos, Go's or C's words). */
    fun matches(raw: String): Boolean {
        val text = raw.lowercase()
        return PHRASES.any(text::contains) || ERRNO_WORDS.any { it.containsMatchIn(text) }
    }
}
