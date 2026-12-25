package com.jarves.mh.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 0.2.2 polish A1 (MUST, Guest's capture: « 31/10/2026 » everywhere): one way to say when something happened, the way
 * Grok Bot's list does (« 8:41 », « Hier », « mardi »):
 * - under a minute: « à l’instant »;
 * - today: the time, « 14:02 »;
 * - yesterday: « Hier »;
 * - under a week: the weekday, « mardi »;
 * - this year: « 31 oct. »;
 * - else: « 31 oct. 2025 ».
 * Pure (clock, locale and zone are parameters) so a golden never drifts and every locale is testable.
 */
object RelativeTime {
    /** The two words that are not dates. Empty words fall back to the time (now) and the weekday (yesterday). */
    data class Words(val now: String, val yesterday: String) {
        companion object { val NONE = Words("", "") }
    }

    fun format(at: Long, now: Long, words: Words, locale: Locale = Locale.getDefault(), zone: ZoneId = ZoneId.systemDefault()): String {
        val ago = now - at
        if (ago in 0 until 60_000L && words.now.isNotEmpty()) return words.now
        val a = Instant.ofEpochMilli(at).atZone(zone)
        val n = Instant.ofEpochMilli(now).atZone(zone)
        val days = ChronoUnit.DAYS.between(a.toLocalDate(), n.toLocalDate())
        val tz = TimeZone.getTimeZone(zone)
        fun skeleton(s: String): String {
            val pattern = runCatching { android.text.format.DateFormat.getBestDateTimePattern(locale, s) }.getOrNull() ?: if (s == "dMMM") "d MMM" else "d MMM y"
            return SimpleDateFormat(pattern, locale).apply { timeZone = tz }.format(Date(at))
        }
        return when {
            days <= 0L -> java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale).apply { timeZone = tz }.format(Date(at))
            days == 1L && words.yesterday.isNotEmpty() -> words.yesterday.replaceFirstChar { it.titlecase(locale) }
            days < 7L -> a.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
            a.year == n.year -> skeleton("dMMM")
            else -> skeleton("dMMMy")
        }
    }

    /** « depuis 5 min », « depuis 2 h », « depuis 3 j » (polish A2: never « depuis 4227 min »): the unit and its count. */
    enum class Unit { MINUTES, HOURS, DAYS }

    fun sinceUnit(minutes: Int): Pair<Unit, Int> = when {
        minutes < 60 -> Unit.MINUTES to minutes
        minutes < 24 * 60 -> Unit.HOURS to minutes / 60
        else -> Unit.DAYS to minutes / (24 * 60)
    }
}

/** The words of [RelativeTime] in the app's language. */
@Composable
fun relativeWords(): RelativeTime.Words = RelativeTime.Words(stringResource(R.string.ab2_time_now), stringResource(R.string.ab2_time_yesterday))
