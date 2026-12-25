package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.run.DeviceConditions

/**
 * IDEAS-1 (1) « compaction au repos » (Claude Code idea, own implementation). A chat idle for [IDLE_MS] is compacted in
 * the background ONLY when the phone is on Wi-Fi (unmetered) or charging, so the next turn on 4G sends a short context
 * instead of the whole history. Never on a metered network on battery, never offline, never in power-save, never while a
 * turn runs, and never when the person turned it off in Réglages.
 */
object IdleCompactionPolicy {
    const val IDLE_MS = 10 * 60_000L
    /** Below this many history tokens a compaction would not save anything worth a model call. */
    const val MIN_TOKENS = 8_000

    enum class Verdict { COMPACT, WAIT_IDLE, WAIT_WIFI_OR_CHARGING, SKIP }

    fun decide(
        enabled: Boolean,
        idleMs: Long,
        historyTokens: Int,
        busy: Boolean,
        conditions: DeviceConditions,
    ): Verdict = when {
        !enabled || busy || historyTokens < MIN_TOKENS -> Verdict.SKIP
        idleMs < IDLE_MS -> Verdict.WAIT_IDLE
        !conditions.online || conditions.powerSave -> Verdict.WAIT_WIFI_OR_CHARGING
        conditions.unmetered || conditions.charging -> Verdict.COMPACT
        else -> Verdict.WAIT_WIFI_OR_CHARGING
    }
}

/** IDEAS-1b (1): the person's switch (Réglages › Autonomie), mirrored from AppPreferences.idleCompaction for the chats. */
object IdleCompactionSettings {
    @Volatile var enabled: Boolean = true
}
