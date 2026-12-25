package com.jarves.mh.ui.v022

/**
 * OUTLAW 0.2.2 audit 3 A3-10 (Guest 2:47 PM: the chrono said « 48 min 37 s » for a task that slept with the phone
 * overnight): durations count ACTIVE time only. The timestamps stay wall-clock (they are shown as times of day); a
 * duration subtracts the time the phone spent in deep sleep since its start was first seen — Android's
 * elapsedRealtime() keeps counting in deep sleep, uptimeMillis() does not, so their gap grows only while the phone sleeps.
 */
object ActiveTime {
    /** Deep-sleep time since boot. Replaceable in tests; 0 where Android's clock is not there (plain JVM tests). */
    @Volatile var sleepSource: () -> Long = {
        runCatching { android.os.SystemClock.elapsedRealtime() - android.os.SystemClock.uptimeMillis() }.getOrDefault(0L)
    }

    private val baselines = object : LinkedHashMap<Long, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Long>?): Boolean = size > 64
    }

    /** Remember the sleep counter when a turn (or a segment of it) starts at [startMillis]. */
    @Synchronized fun mark(startMillis: Long) { baselines.getOrPut(startMillis) { sleepSource() } }

    /** Active milliseconds from [startMillis] to [nowMillis] (wall clock), without the phone's deep sleep in between. */
    @Synchronized fun elapsed(startMillis: Long, nowMillis: Long): Long {
        val base = baselines.getOrPut(startMillis) { sleepSource() }
        val slept = (sleepSource() - base).coerceAtLeast(0L)
        return (nowMillis - startMillis - slept).coerceAtLeast(0L)
    }

    @Synchronized internal fun resetForTest() = baselines.clear()
}
