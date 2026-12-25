package com.jarves.mh.outlaw.run

import com.jarves.mh.ui.myagents.nextRunDay
import com.jarves.mh.ui.myagents.routineUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** OUTLAW 0.2.0 lot J1: reliable wake-ups (a bounded window, never early, no exact-alarm permission) and « Prochaine fois ». */
class Wake020Test {
    private val zone = ZoneId.of("Europe/Paris")

    @Test fun theWindowStartsOnTimeAndIsAtMostTenMinutes() {
        val at = 1_800_000_000_000L
        val (start, length) = ScheduleAlarm.window(at)
        assertEquals(at, start)
        assertTrue(length in 1..10 * 60_000L)
    }

    @Test fun noExactAlarmPermissionAndNoVisibleBatterySetting() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val m = File(main, "AndroidManifest.xml").readText()
        assertFalse(m.contains("SCHEDULE_EXACT_ALARM")); assertFalse(m.contains("USE_EXACT_ALARM"))
        val src = File(main, "java/com/jarves/mh/outlaw/run/Schedules.kt").readText()
        val arm = src.substringAfter("fun arm(context: Context, at: Long?").substringBefore("\n    }\n")
        assertTrue(arm.contains("setAndAllowWhileIdle") && arm.contains("setWindow"))
        assertFalse(src.contains("setExact"))
    }

    @Test fun nextRunTodayTomorrowOrItsDay() {
        val now = ZonedDateTime.of(2026, 11, 2, 9, 0, 0, 0, zone) // a Monday
        val s = TaskSchedule(id = "r1", projectId = "p", chatId = "c", title = "Jules · Revue de presse", prompt = "p", mode = com.jarves.mh.hooks.ProjectApprovalMode.values().first(), hour = 8, minute = 0, repeat = ScheduleRepeat.DAILY, enabled = true)
        val ui = routineUi(s, "Jules", now.toInstant().toEpochMilli(), zone)
        val next = ui.nextAt!!
        assertEquals(ZonedDateTime.of(2026, 11, 3, 8, 0, 0, 0, zone).toInstant().toEpochMilli(), next)
        assertEquals(1, nextRunDay(next, now.toInstant().toEpochMilli(), zone))
        val later = ZonedDateTime.of(2026, 11, 2, 18, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(0, nextRunDay(later, now.toInstant().toEpochMilli(), zone))
        val friday = ZonedDateTime.of(2026, 11, 6, 8, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(15, nextRunDay(friday, now.toInstant().toEpochMilli(), zone))
        assertNull("an off routine has no next time", routineUi(s.copy(enabled = false), "Jules", now.toInstant().toEpochMilli(), zone).nextAt)
    }
}
