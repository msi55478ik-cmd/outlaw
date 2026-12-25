package com.jarves.mh.harness

import com.jarves.mh.model.PhoneNetworkCut
import com.jarves.mh.model.StopReason

/**
 * Turns a runtime's raw failure line into a typed [StopReason] (critique M10). This is the one
 * place that reads the runtimes' own words (agy logs, bridge messages); everything downstream
 * (the stop card's copy and actions, the toast) keys on the enum. Pure, unit-tested.
 */
object StopReasons {
    private val network = listOf(
        "connection reset", "connection refused", "no such host", "network is unreachable",
        "unexpected eof", "tls handshake", "temporary failure in name resolution", "unknownhost",
        "network error", "le réseau a coupé", "network dropped",
        // beta2 (Guest 2026-10-24, 4G over IPv6): Go's socket words for a line that went away mid-stream.
        "connection abort", "software caused connection abort", "broken pipe", "no route to host", "network is down",
        "i/o timeout", "server misbehaving", "http2: client connection lost", "read: eof", ": eof",
    )
    private val timeout = listOf("context deadline exceeded", "i/o timeout", "timed out", "timeout", "délai dépassé", "did not answer")
    private val quota = listOf("out of credits", "quota", "resource_exhausted", "resource exhausted", "rate limit", "too many requests")
    private val auth = listOf("sign in", "sign-in", "not logged", "user not found", "api key", "authentication", "unauthenticated", "unauthorized")
    private val model = listOf("model is unavailable", "model unavailable", "model not found", "unknown model")

    fun classify(raw: String): StopReason {
        val text = raw.trim().lowercase()
        if (text.isEmpty()) return StopReason.UNKNOWN
        // FL5: Google's account refusal wins ("try signing in with another account" is not AUTH).
        if (AgyAccountErrors.isAccountNotEligible(raw)) return StopReason.ACCOUNT_NOT_ELIGIBLE
        return when {
            text == "stopped by user" || text.contains("stopped by user") -> StopReason.USER
            text.contains("not installed") -> StopReason.NOT_INSTALLED
            text.contains("60-minute") || text.contains("task limit") -> StopReason.TIME_LIMIT
            quota.any(text::contains) -> StopReason.QUOTA
            model.any(text::contains) -> StopReason.MODEL_UNAVAILABLE
            auth.any(text::contains) -> StopReason.AUTH
            // v2j: the phone cut an open connection (ECONNABORTED / ECONNRESET / EPIPE): its own reason and words.
            PhoneNetworkCut.matches(text) -> StopReason.PHONE_NETWORK
            text.contains("could not reach google") -> StopReason.UNREACHABLE
            network.any(text::contains) -> StopReason.NETWORK
            timeout.any(text::contains) -> StopReason.TIMEOUT
            Regex("exit(ed)? (with )?code -?\\d+").containsMatchIn(text) -> StopReason.CRASH
            else -> StopReason.UNKNOWN
        }
    }

    /** Whether the stop card should offer "Change model". */
    fun suggestsModelChange(reason: StopReason?): Boolean = reason == StopReason.QUOTA || reason == StopReason.MODEL_UNAVAILABLE
}
