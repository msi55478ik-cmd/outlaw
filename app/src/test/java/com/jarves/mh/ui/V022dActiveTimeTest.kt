package com.jarves.mh.ui

import com.jarves.mh.ui.v022.ActiveTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** OUTLAW 0.2.2 audit 3 A3-10 (Guest: « 48 min 37 s » after a night asleep): a duration counts active time only. */
class V022dActiveTimeTest {
    private var slept = 0L
    private val original = ActiveTime.sleepSource

    @After fun restore() { ActiveTime.sleepSource = original; ActiveTime.resetForTest() }

    @Test fun deepSleepIsNotCounted() {
        ActiveTime.resetForTest()
        ActiveTime.sleepSource = { slept }
        val start = 1_000_000L
        ActiveTime.mark(start)
        assertEquals(90_000L, ActiveTime.elapsed(start, start + 90_000L))
        slept += 8L * 3_600_000L // the phone slept 8 h
        val now = start + 90_000L + 8L * 3_600_000L + 30_000L
        assertEquals(120_000L, ActiveTime.elapsed(start, now))
    }

    @Test fun noSleepMeansWallTime() {
        ActiveTime.resetForTest()
        ActiveTime.sleepSource = { 0L }
        assertEquals(5_000L, ActiveTime.elapsed(10L, 5_010L))
        assertEquals(0L, ActiveTime.elapsed(10L, 5L))
    }
}
