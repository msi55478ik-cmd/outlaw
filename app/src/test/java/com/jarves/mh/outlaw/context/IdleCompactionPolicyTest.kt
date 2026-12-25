package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.context.IdleCompactionPolicy.Verdict
import com.jarves.mh.outlaw.run.DeviceConditions
import org.junit.Assert.assertEquals
import org.junit.Test

/** IDEAS-1 (1): idle compaction only on Wi-Fi or charging, never on metered battery, offline, power-save or busy. */
class IdleCompactionPolicyTest {
    private val idle = IdleCompactionPolicy.IDLE_MS
    private val big = IdleCompactionPolicy.MIN_TOKENS
    private fun d(on: Boolean = true, wifi: Boolean = false, charging: Boolean = false, save: Boolean = false) =
        DeviceConditions(online = on, unmetered = wifi, charging = charging, powerSave = save)

    @Test fun compactsOnWifi_orWhileCharging() {
        assertEquals(Verdict.COMPACT, IdleCompactionPolicy.decide(true, idle, big, false, d(wifi = true)))
        assertEquals(Verdict.COMPACT, IdleCompactionPolicy.decide(true, idle, big, false, d(charging = true)))
    }

    @Test fun neverOnMeteredBattery_offline_orPowerSave() {
        assertEquals(Verdict.WAIT_WIFI_OR_CHARGING, IdleCompactionPolicy.decide(true, idle, big, false, d()))
        assertEquals(Verdict.WAIT_WIFI_OR_CHARGING, IdleCompactionPolicy.decide(true, idle, big, false, d(on = false, wifi = true)))
        assertEquals(Verdict.WAIT_WIFI_OR_CHARGING, IdleCompactionPolicy.decide(true, idle, big, false, d(wifi = true, save = true)))
    }

    @Test fun waitsForIdle_andSkipsWhenOffBusyOrSmall() {
        assertEquals(Verdict.WAIT_IDLE, IdleCompactionPolicy.decide(true, idle - 1, big, false, d(wifi = true)))
        assertEquals(Verdict.SKIP, IdleCompactionPolicy.decide(false, idle, big, false, d(wifi = true)))
        assertEquals(Verdict.SKIP, IdleCompactionPolicy.decide(true, idle, big, true, d(wifi = true)))
        assertEquals(Verdict.SKIP, IdleCompactionPolicy.decide(true, idle, big - 1, false, d(wifi = true)))
    }
}
