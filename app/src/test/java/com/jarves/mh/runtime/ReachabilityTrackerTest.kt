package com.jarves.mh.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** N-M2: hysteresis tuned for slow 4G. */
class ReachabilityTrackerTest {
    @Test fun oneFailedProbeNeverFlipsOffline() {
        val t = ReachabilityTracker()
        assertTrue(t.onProbe(ok = false, nowMillis = 100_000))
        assertTrue(t.onProbe(ok = true, nowMillis = 110_000))
        assertTrue(t.onProbe(ok = false, nowMillis = 120_000))
    }

    @Test fun twoFailuresInARowGoOfflineAndOneSuccessComesBack() {
        val t = ReachabilityTracker()
        t.onProbe(false, 100_000)
        assertFalse(t.onProbe(false, 110_000))
        assertTrue(t.onProbe(true, 125_000))
    }

    @Test fun recentAgyTrafficOutweighsFailedProbes() {
        val t = ReachabilityTracker()
        t.onTraffic(100_000)
        t.onProbe(false, 105_000)
        assertTrue(t.onProbe(false, 115_000)) // stream bytes 15 s ago: still online
        assertFalse(t.onProbe(false, 140_000)) // 40 s of nothing: offline
    }

    @Test fun trafficBringsItBackAtOnce() {
        val t = ReachabilityTracker()
        t.onNoNetwork()
        assertFalse(t.online)
        assertTrue(t.onTraffic(200_000))
    }

    @Test fun noNetworkIsOfflineImmediately() {
        assertFalse(ReachabilityTracker().onNoNetwork())
    }
}
