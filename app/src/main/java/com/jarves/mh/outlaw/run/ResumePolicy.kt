package com.jarves.mh.outlaw.run

import com.jarves.mh.model.StopReason
import kotlin.random.Random

/**
 * 4G resume (scope 5, NATIVE_HARNESS §11): a submitted run whose engine lost the network goes WAITING_NETWORK « En attente
 * du réseau »; the host tries to resume it after 5 s, 10 s, … capped at 2 min (spread by the [NetworkWeather] on a bad
 * link), at most [maxTries] times, then it stays « En pause · réseau » until the network comes back. A resume never
 * re-sends a prompt the engine acknowledged (the engine session / native transcript continues) and never replays an
 * approval (a call that waited is answered "not done" and asked again through the broker; old asks are refused).
 */
class ResumePolicy(
    val maxTries: Int = 10,
    val baseMs: Long = 5_000,
    val maxMs: Long = 120_000,
    private val weather: NetworkWeather? = null,
    private val random: Random = Random.Default,
) {
    fun delayMs(attempt: Int): Long =
        weather?.retryDelayMs(attempt, random, baseMs, maxMs) ?: (baseMs shl attempt.coerceIn(0, 16)).coerceAtMost(maxMs)

    fun exhausted(tries: Int): Boolean = tries >= maxTries

    companion object {
        fun isNetworkDrop(kind: StopReason?): Boolean = kind == StopReason.NETWORK || kind == StopReason.UNREACHABLE || kind == StopReason.PHONE_NETWORK
    }
}
