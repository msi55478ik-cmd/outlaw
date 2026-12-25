package com.jarves.mh.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import java.text.Normalizer

/**
 * 2.1 finesse (Guest 2026-10-25 15:51Z, ChatGPT's « Rechercher dans les paramètres »): Réglages' search. While the query
 * is not blank, every grouped [ListRow] whose title or subtitle does not contain it (case and accents ignored) draws
 * nothing, and the section titles, dividers and the identity cell step aside; [hits] counts the rows still shown so the
 * page can say « Aucun résultat ». Pure matching in [matches] (unit-tested).
 */
class SettingsFilter(val query: String) {
    val active: Boolean get() = query.isNotBlank()
    private val needle = fold(query.trim())
    internal val hits = mutableStateListOf<Any>()
    val hitCount: Int get() = hits.size

    /** [searchTerms]: words the row is also found by, never drawn (beta-4 F3: the copy cut removed the subtitles). */
    fun matches(title: String, subtitle: String?, searchTerms: String? = null): Boolean =
        !active || fold(title).contains(needle) || (subtitle != null && fold(subtitle).contains(needle)) ||
            (searchTerms != null && fold(searchTerms).contains(needle))

    companion object {
        private val MARKS = Regex("\\p{Mn}+")
        fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase()
    }
}

val LocalSettingsFilter = staticCompositionLocalOf<SettingsFilter?> { null }

/** Registers a row that is shown under an active filter (so the page knows it has results). */
@Composable
internal fun SettingsFilterHit(filter: SettingsFilter) {
    val key = remember { Any() }
    DisposableEffect(filter, key) {
        filter.hits.add(key)
        onDispose { filter.hits.remove(key) }
    }
}

/**
 * A Réglages control that is not a [ListRow] (the theme picker, the text-size slider, the glass row) under the search:
 * shown, and counted as a hit, only when one of [titles] matches the query; always shown when no search is active.
 */
@Composable
fun SettingsFilterGate(vararg titles: String, content: @Composable () -> Unit) {
    val filter = LocalSettingsFilter.current
    if (filter != null && filter.active) {
        if (titles.none { filter.matches(it, null) }) return
        SettingsFilterHit(filter)
    }
    content()
}

/** Helper copy (footnotes, spacers) that steps aside while a search is active. */
@Composable
fun SettingsFilterHidden(content: @Composable () -> Unit) {
    if (LocalSettingsFilter.current?.active == true) return
    content()
}
