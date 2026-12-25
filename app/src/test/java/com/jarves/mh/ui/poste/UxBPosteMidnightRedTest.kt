package com.jarves.mh.ui.poste

import com.jarves.mh.ui.ChatAge
import com.jarves.mh.ui.chatAge
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * RV_UXB1 SHOULD (UXB8): Récent's date sections only moved while a mission ticked; idle overnight, « Aujourd’hui » stayed
 * yesterday’s. Now a tick lands at each local midnight. Clock and sleep are injected: no endless loop, a few ticks only.
 */
class UxBPosteMidnightRedTest {
    private val paris = ZoneId.of("Europe/Paris")
    private fun at(zone: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    @Test fun nextMidnightIsTheZonesOwnStartOfDay() {
        assertEquals(30_000L, PosteModel.millisUntilNextMidnight(at(paris, 2026, 10, 22, 23, 59, 30), paris))
        // 29 March 2026 is a 23 h day in Paris (DST): from 00:30 the next midnight is 22 h 30 away, not 23 h 30.
        assertEquals((22 * 60 + 30) * 60_000L, PosteModel.millisUntilNextMidnight(at(paris, 2026, 3, 29, 0, 30), paris))
        // 25 October 2026 is a 25 h day.
        assertEquals(25 * 3_600_000L, PosteModel.millisUntilNextMidnight(at(paris, 2026, 10, 25, 0, 0), paris))
    }

    @Test fun ticksAtEachMidnightEvenWhenIdleAndRebucketsToday() = runBlocking {
        val zone = ZoneId.systemDefault() // chatAge reads the device zone
        val start = at(zone, 2026, 10, 22, 23, 59)
        var clock = start
        val slept = mutableListOf<Long>()
        val ticks = midnightTicks({ clock }, { zone }, sleep = { ms -> slept += ms; clock += ms }).take(3).toList()
        assertEquals(listOf(start, at(zone, 2026, 10, 23, 0, 0), at(zone, 2026, 10, 24, 0, 0)), ticks)
        assertEquals(60_000L, slept.first())
        val chat = start - 60_000
        assertEquals(ChatAge.TODAY, chatAge(chat, ticks[0]))
        assertEquals("after midnight, with no mission running, yesterday’s chat moves to « Hier »", ChatAge.YESTERDAY, chatAge(chat, ticks[1]))
    }
}
