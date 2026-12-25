package com.jarves.mh.ui

import java.util.Locale
import kotlin.math.roundToLong

/**
 * UXA DS-E #38 (DESIGN_AUDIT #38): one byte-size formatter for the whole app.
 * French: o / Ko / Mo / Go, a narrow no-break space (U+202F) before the unit, one decimal only under 10 and never « ,0 »
 * (« 88 Mo sur 212 Mo », « 7,4 Mo »). Other languages: B / KB / MB / GB after a no-break space, same rounding.
 * Binary steps (1 024), as before. Replaces the old « %.1f MB » helpers that printed « 88,0 MB » in French.
 */
internal object ByteSize {
    private val FR_UNITS = listOf("o", "Ko", "Mo", "Go", "To")
    private val EN_UNITS = listOf("B", "KB", "MB", "GB", "TB")

    fun format(bytes: Long, locale: Locale): String {
        val french = locale.language == "fr"
        val units = if (french) FR_UNITS else EN_UNITS
        val space = if (french) "\u202F" else "\u00A0"
        if (bytes < 1_024) return "${bytes.coerceAtLeast(0)}$space${units[0]}"
        var value = bytes.toDouble()
        var unit = 0
        // Never four digits: from 1 000 of a unit the next unit is used (1 023,4 Ko is 0,999 Mo and reads « 1 Mo »).
        while (value >= 1_000 && unit < units.lastIndex) { value /= 1_024; unit++ }
        // One decimal under 10, rounded first so 9,96 Mo reads « 10 Mo ».
        var tenths = (value * 10).roundToLong()
        if (tenths >= 100) {
            var whole = (value).roundToLong()
            if (whole >= 1_000 && unit < units.lastIndex) { unit++; whole = 1 }
            return "$whole$space${units[unit]}"
        }
        if (tenths % 10 == 0L) return "${tenths / 10}$space${units[unit]}"
        val text = String.format(locale, "%.1f", tenths / 10.0)
        return "$text$space${units[unit]}"
    }
}
