package com.jarves.mh.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import java.text.NumberFormat
import java.util.Locale

/*
 * DRFIX12 (RV-DRFIX10 MUST 1 + SHOULD 1): every caption joined in Kotlin takes its separator from ONE localized resource
 * (R.string.ui_join_sep: a middle dot, an em dash in Arabic, where a dot beside a digit reads as Arabic zero) and every
 * percent from the locale's own number format (French « 42 % » with a narrow no-break space, Arabic « ٤٢٪ »).
 */

/** The separator between two parts built in code, in the UI language. */
@Composable
@ReadOnlyComposable
fun joinSeparator(): String = stringResource(R.string.ui_join_sep)

/** The UI language's locale (the one the string resources resolve against). */
@Composable
@ReadOnlyComposable
fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

/** Parts joined with [joinSeparator]. */
@Composable
@ReadOnlyComposable
fun joinParts(vararg parts: String): String = parts.joinToString(joinSeparator())

/** A whole percent in [locale]'s own digits and percent sign. */
fun localizedPercent(percent: Int, locale: Locale): String {
    val text = NumberFormat.getPercentInstance(locale).format(percent / 100.0)
    // UXB1 (DR-DRFIX14 NIT C): French « 42 % » takes the same narrow no-break space (U+202F) as « 88 Mo », whichever
    // CLDR version formats it (the JVM gives U+00A0, recent Android ICU U+202F).
    return if (locale.language == "fr") text.replace('\u00a0', '\u202f') else text
}

/** The download caption (percent, then bytes) with the localized separator and digits. */
@Composable
@ReadOnlyComposable
fun localizedProgressCaption(fraction: Float, bytes: String): String = progressCaption(fraction, bytes, joinSeparator(), currentLocale())

/**
 * beta2 gauntlet design M3: a version (« 2.0.0-beta2 », « 0.1.2-rc.1 ») or any other left-to-right token put into a
 * translated sentence, wrapped in a left-to-right isolate (U+2066 … U+2069). In Arabic the bidi algorithm otherwise
 * reorders its runs and shows « beta2-2.0.0 ». Invisible in left-to-right languages.
 */
fun ltrIsolate(text: String): String = if (text.isEmpty()) text else "\u2066" + text + "\u2069"
