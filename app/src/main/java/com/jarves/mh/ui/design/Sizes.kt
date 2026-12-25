package com.jarves.mh.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.jarves.mh.R
import java.text.NumberFormat
import java.util.Locale

/**
 * FD4 (critique R4-M6): the one byte-size formatter of the UI: "74 Mo", "1,5 Go", "320 ko" in French,
 * "74 MB" in English, decimals from the locale, units from strings_d04 (d04_size_* / fd4_size_gb).
 * SI units (1 Mo = 1,000,000 bytes) like Android's own Formatter, so the setup screen, the Linux upgrade
 * card and the system's storage screen all say the same number for the same file. One decimal under 10,
 * none above ("9,8 Mo", "74 Mo").
 */
object ByteSize {
    enum class Unit { BYTES, KB, MB, GB }

    /** The number and unit to show for [bytes]. */
    fun split(bytes: Long): Pair<Double, Unit> {
        val b = bytes.coerceAtLeast(0L).toDouble()
        return when {
            b < 1_000.0 -> b to Unit.BYTES
            b < 999_500.0 -> b / 1_000.0 to Unit.KB
            b < 999_500_000.0 -> b / 1_000_000.0 to Unit.MB
            else -> b / 1_000_000_000.0 to Unit.GB
        }
    }

    /** "74" / "1,5" in [locale]. */
    fun number(value: Double, locale: Locale): String {
        val nf = NumberFormat.getNumberInstance(locale)
        nf.minimumFractionDigits = 0
        nf.maximumFractionDigits = if (value < 10.0) 1 else 0
        return nf.format(value)
    }

    /** Pure form for tests and non-Compose callers: [pattern] maps a unit to its "%1\$s Mo" template. */
    fun format(bytes: Long, locale: Locale, pattern: (Unit) -> String): String {
        val (value, unit) = split(bytes)
        val shown = if (unit == Unit.BYTES) value.toLong().toString() else number(value, locale)
        return pattern(unit).replace("%1\$s", shown).replace("%1\$d", shown)
    }

    fun format(context: android.content.Context, bytes: Long): String {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        return format(bytes, locale) { unit -> context.getString(resOf(unit)) }
    }

    fun resOf(unit: Unit): Int = when (unit) {
        Unit.BYTES -> R.string.fd4_size_bytes_raw
        Unit.KB -> R.string.d04_size_kb
        Unit.MB -> R.string.d04_size_mb
        Unit.GB -> R.string.fd4_size_gb
    }
}

/** "74 Mo" for [bytes] in the UI's language (see [ByteSize]). */
@Composable
@ReadOnlyComposable
fun byteSizeLabel(bytes: Long): String {
    LocalConfiguration.current // re-read when the language changes
    return ByteSize.format(LocalContext.current, bytes)
}
