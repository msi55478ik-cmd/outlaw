package com.jarves.mh.ui.design

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** 0.2.2 polish MUSTs A1 (relative dates), A2 (plain durations), B3 (no technical line in the thread). */
@RunWith(AndroidJUnit4::class)
class V022ePolishTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val fr = RelativeTime.Words("à l’instant", "hier")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()
    private val now = ms(2026, 11, 4, 15, 0) // a Wednesday

    private fun f(at: Long, locale: Locale = Locale.FRENCH, words: RelativeTime.Words = fr) = RelativeTime.format(at, now, words, locale, zone)

    @Test fun frenchReadsLikeGrokBot() {
        assertEquals("à l’instant", f(now - 20_000))
        assertEquals("14:02", f(ms(2026, 11, 4, 14, 2)))
        assertEquals("Hier", f(ms(2026, 11, 3, 9, 0)))
        assertEquals("lundi", f(ms(2026, 11, 2, 9, 0)))
        // Saturday 31 Oct is four days back: its weekday. Two weeks back: the short date, never « 20/10/2026 ».
        assertEquals("samedi", f(ms(2026, 10, 31, 9, 0)))
        val oct = f(ms(2026, 10, 20, 9, 0))
        assertTrue("« $oct »", oct.contains("20") && oct.contains("oct") && !oct.contains("2026") && !oct.contains("/"))
        assertTrue(f(ms(2025, 10, 31, 9, 0)).contains("2025"))
    }

    @Test fun everyLocaleGivesAWordNeverASlashDate() {
        listOf("en", "fr", "es", "ar", "hi", "ru", "zh").forEach { tag ->
            val l = Locale.forLanguageTag(tag)
            listOf(ms(2026, 11, 2, 9, 0), ms(2026, 10, 31, 9, 0), ms(2025, 3, 1, 9, 0)).forEach { at ->
                val s = f(at, l, RelativeTime.Words.NONE)
                assertTrue("$tag: « $s »", s.isNotBlank() && !Regex("""\d{1,2}/\d{1,2}/\d{2,4}""").containsMatchIn(s))
            }
        }
    }

    @Test fun durationsGrowIntoHoursAndDays() {
        assertEquals(RelativeTime.Unit.MINUTES to 5, RelativeTime.sinceUnit(5))
        assertEquals(RelativeTime.Unit.HOURS to 2, RelativeTime.sinceUnit(130))
        assertEquals(RelativeTime.Unit.DAYS to 2, RelativeTime.sinceUnit(4227))
    }

    @Test fun theFourDateSitesUseTheOneRule() {
        listOf("ui/myagents/MyAgentsHost.kt", "ui/myagents/AgentsHomeB2.kt", "ui/myagents/Pay020.kt", "ui/myagents/Memory020.kt").forEach { p ->
            val s = java.io.File("src/main/java/com/jarves/mh/$p").readText()
            assertTrue(p, "RelativeTime.format(" in s)
            assertFalse(p, "DateFormat.SHORT)" in s)
        }
        assertTrue("R.plurals.v022e_since_days" in java.io.File("src/main/java/com/jarves/mh/ui/myagents/AgentPage020.kt").readText())
    }

    @Test fun aStoppedTurnSaysStoppedWithoutTimeOrSteps() {
        val s = java.io.File("src/main/java/com/jarves/mh/ui/v021/turn/TurnWork.kt").readText()
        assertTrue("group.stopped -> stringResource(R.string.v022e_stopped)" in s)
        assertFalse("R.string.v021t_worked_stopped" in s)
    }
}
