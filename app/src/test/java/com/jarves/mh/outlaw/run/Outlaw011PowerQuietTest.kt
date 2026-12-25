package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Outlaw 0.1.1 final, item 19 (Guest 4:52 / 4:53 PM: « optimiser pour que ça décharge moins et chauffe moins » — invisible
 * efficiency only). AUDIT_PERF P1-7: the thermal headroom was read on every battery / network event (Android answers NaN past one call a second, read as « cool ») and every event woke the queue. RED on 8d521352 (no ThermalSampler; push() always published).
 */
class Outlaw011PowerQuietTest {
    @Test fun theHeadroomIsReadAtMostOncePer10s_andANaNKeepsTheLastValue() {
        var t = 0L
        var answer: Float? = 0.7f
        val s = ThermalSampler(now = { t }, read = { answer })
        repeat(100) { t += 50; s.headroom() } // 100 battery/network events in 5 s
        assertEquals("one real read in 5 s", 1, s.reads)
        assertEquals(0.7f, s.headroom(), 0f)
        t += 10_000; answer = Float.NaN
        assertEquals("NaN keeps the last real value (never « cool »)", 0.7f, s.headroom(), 0f)
        assertEquals(2, s.reads)
    }

    @Test fun onlyAChangeThatMattersIsPublished() {
        val a = DeviceConditions(batteryPercent = 81, thermalHeadroom = 0.31f)
        assertEquals("81 → 80 % : same 5 % step", DeviceMonitor.significant(a), DeviceMonitor.significant(a.copy(batteryPercent = 80)))
        assertEquals("a headroom wobble inside 0.1", DeviceMonitor.significant(a), DeviceMonitor.significant(a.copy(thermalHeadroom = 0.34f)))
        assertNotEquals("charging matters", DeviceMonitor.significant(a), DeviceMonitor.significant(a.copy(charging = true)))
        assertNotEquals("offline matters", DeviceMonitor.significant(a), DeviceMonitor.significant(a.copy(online = false)))
    }

}
