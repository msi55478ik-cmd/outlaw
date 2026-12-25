package com.jarves.mh.outlaw.run

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.provider.ModelProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.random.Random

/** « Météo réseau » (scope 21, MASTER_SPEC 9.4): how good the link is now. */
enum class NetQuality { OFFLINE, POOR, FAIR, GOOD }

/**
 * The network weather: the default network's downstream bandwidth estimate, the round trip of the last model requests
 * (time to the first streamed event, smoothed) and the recent network failures. On a bad link it shrinks the model's
 * maxOutputTokens, turns off image inputs (an image is replaced by a one-line note to the model) and spreads retries
 * so phones that lost the same cell do not come back in lockstep. A metered network alone changes nothing (no « Mode Sobre », Guest 10-27); the weather never caps
 * the model's output for data (a few KB of text saves no data and would cut a file edit in half).
 */
class NetworkWeather(private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile var online: Boolean = true
        private set
    @Volatile var unmetered: Boolean = true
        private set
    @Volatile var downKbps: Int? = null
        private set

    private val lock = Any()
    private var rttMs: Double? = null
    private val failures = ArrayDeque<Long>()

    fun onNetwork(online: Boolean, unmetered: Boolean, downKbps: Int?) {
        this.online = online
        this.unmetered = unmetered
        this.downKbps = downKbps
    }

    fun recordRtt(ms: Long) = synchronized(lock) {
        val m = ms.coerceAtLeast(0).toDouble()
        rttMs = rttMs?.let { it * (1 - ALPHA) + m * ALPHA } ?: m
    }

    fun recordFailure() = synchronized(lock) {
        failures.addLast(clock())
        trim()
    }

    fun rtt(): Long? = synchronized(lock) { rttMs?.toLong() }

    fun quality(): NetQuality {
        if (!online) return NetQuality.OFFLINE
        val kbps = downKbps
        val rtt = rtt()
        val fails = synchronized(lock) { trim(); failures.size }
        return when {
            fails >= POOR_FAILURES || (kbps != null && kbps <= POOR_KBPS) || (rtt != null && rtt >= POOR_RTT_MS) -> NetQuality.POOR
            (kbps != null && kbps <= FAIR_KBPS) || (rtt != null && rtt >= FAIR_RTT_MS) -> NetQuality.FAIR
            else -> NetQuality.GOOD
        }
    }

    fun maxOutputTokens(requested: Int): Int {
        val cap = when (quality()) {
            NetQuality.GOOD -> Int.MAX_VALUE
            NetQuality.FAIR -> FAIR_MAX_TOKENS
            NetQuality.POOR, NetQuality.OFFLINE -> POOR_MAX_TOKENS
        }
        return requested.coerceAtMost(cap)
    }

    fun allowImages(): Boolean {
        val q = quality()
        return q != NetQuality.POOR && q != NetQuality.OFFLINE
    }

    /** Backoff for attempt [attempt] (0-based): base·2^n capped; spread over [d/2, 3d/2] on a poor link, 10 % jitter else. */
    fun retryDelayMs(attempt: Int, random: Random = Random.Default, baseMs: Long = 5_000, maxMs: Long = 120_000): Long {
        val exp = (baseMs shl attempt.coerceIn(0, 16)).coerceAtMost(maxMs)
        return when (quality()) {
            NetQuality.POOR, NetQuality.OFFLINE -> (exp / 2 + random.nextLong(exp + 1)).coerceAtMost(maxMs)
            else -> exp - random.nextLong(exp / 10 + 1)
        }
    }

    /** The request as the weather allows it now (same request when nothing changes). */
    fun adapt(request: ModelRequest): ModelRequest {
        val tokens = maxOutputTokens(request.maxOutputTokens)
        val images = allowImages()
        if (tokens == request.maxOutputTokens && images) return request
        val messages = if (images) request.messages else request.messages.map { m ->
            when (m) {
                is ModelMessage.User -> if (m.imagePaths.isEmpty()) m else m.copy(text = m.text + "\n" + imageNote(m.imagePaths.size), imagePaths = emptyList())
                is ModelMessage.ToolReply -> if (m.imagePaths.isEmpty()) m else m.copy(content = m.content + "\n" + imageNote(m.imagePaths.size), imagePaths = emptyList())
                else -> m
            }
        }
        return request.copy(maxOutputTokens = tokens, messages = messages)
    }

    internal fun reset() = synchronized(lock) {
        rttMs = null; failures.clear(); online = true; unmetered = true; downKbps = null
    }

    private fun trim() {
        val since = clock() - FAILURE_WINDOW_MS
        while (failures.isNotEmpty() && failures.first() < since) failures.removeFirst()
    }

    companion object {
        private const val ALPHA = 0.3
        const val POOR_KBPS = 400
        const val FAIR_KBPS = 2_000
        const val POOR_RTT_MS = 2_500L
        const val FAIR_RTT_MS = 900L
        const val POOR_FAILURES = 2
        const val FAILURE_WINDOW_MS = 120_000L
        const val FAIR_MAX_TOKENS = 4_096
        const val POOR_MAX_TOKENS = 2_048

        fun imageNote(n: Int): String = "[$n image(s) not sent: the phone's network is too slow right now (Météo réseau)]"
    }
}

/** A model provider under the network weather: the request is adapted, its round trip and network failures are measured. */
class WeatherAwareProvider(
    private val inner: ModelProvider,
    private val weather: NetworkWeather,
    private val clock: () -> Long = System::currentTimeMillis,
) : ModelProvider {
    override val config get() = inner.config

    override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
        val t0 = clock()
        var first = true
        inner.stream(weather.adapt(request)).collect { e ->
            if (first) { first = false; weather.recordRtt(clock() - t0) }
            if (e is ModelEvent.Failed && e.error.kind == ProviderErrorKind.NETWORK) weather.recordFailure()
            emit(e)
        }
    }
}
