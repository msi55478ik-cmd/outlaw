package com.jarves.mh.ui.agy

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import com.jarves.mh.R

/**
 * Critic R3 N1: how old saved /usage rows are, for a short label (« il y a 3 min »): whole minutes under an hour, whole
 * hours under a day, then days. Under a minute the rows are current and carry no label (a clock that went back: none).
 */
internal data class AgyReportAge(val span: Span, val count: Int) {
    enum class Span { MINUTES, HOURS, DAYS }
}

internal fun agyReportAge(ageMs: Long): AgyReportAge? {
    val minutes = ageMs / 60_000L
    return when {
        ageMs < 60_000L -> null
        minutes < 60 -> AgyReportAge(AgyReportAge.Span.MINUTES, minutes.toInt())
        minutes < 24 * 60 -> AgyReportAge(AgyReportAge.Span.HOURS, (minutes / 60).toInt())
        else -> AgyReportAge(AgyReportAge.Span.DAYS, (minutes / (24 * 60)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }
}

@PluralsRes
private fun AgyReportAge.plural(): Int = when (span) {
    AgyReportAge.Span.MINUTES -> R.plurals.ag_report_age_minutes
    AgyReportAge.Span.HOURS -> R.plurals.ag_report_age_hours
    AgyReportAge.Span.DAYS -> R.plurals.ag_report_age_days
}

/** The label in [resources]' language (its own plural forms; the number sits in an LTR isolate), or null under a minute. */
internal fun agyReportAgeText(resources: Resources, ageMs: Long): String? =
    agyReportAge(ageMs)?.let { resources.getQuantityString(it.plural(), it.count, it.count) }

/** [agyReportAgeText] in the composition's language. */
@Composable
internal fun agyReportAgeLabel(ageMs: Long): String? =
    agyReportAge(ageMs)?.let { pluralStringResource(it.plural(), it.count, it.count) }
