package com.jarves.mh.ui.search

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import java.text.Normalizer

/**
 * OUTLAW 0.2.0 CO « recherche façon WhatsApp » : the matched words are bold in the results (accents and case ignored, so
 * « ecole » bolds « École »), and a project's folder-style name (« site-boulangerie ») reads as words (« Site boulangerie »).
 */
object SearchWords {
    /** One char per char of [s] (NFD + marks dropped per char), lower-cased; indices line up with [s]. */
    fun fold(s: String): String = buildString(s.length) {
        for (ch in s) {
            val base = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD).firstOrNull { Character.getType(it) != Character.NON_SPACING_MARK.toInt() } ?: ch
            append(base.lowercaseChar())
        }
    }

    /** Char ranges of [text] matching [query] (folded), non-overlapping, in order. */
    fun matches(text: String, query: String): List<IntRange> {
        val q = fold(query.trim())
        if (q.isEmpty()) return emptyList()
        val t = fold(text)
        val out = ArrayList<IntRange>()
        var from = 0
        while (true) {
            val i = t.indexOf(q, from)
            if (i < 0) break
            out += i until i + q.length
            from = i + q.length
        }
        return out
    }

    /** [text] with every match of [query] in [weight] (the row's own colour and size stay). */
    fun highlight(text: String, query: String, weight: FontWeight = FontWeight.W700): AnnotatedString = buildAnnotatedString {
        append(text)
        matches(text, query).forEach { addStyle(SpanStyle(fontWeight = weight), it.first, it.last + 1) }
    }

    private val folderLike = Regex("^[a-z0-9]+([-_.][a-z0-9]+)+$")

    /** « site-boulangerie » → « Site boulangerie »; a name typed by the person (« Site de la boulangerie ») is kept as is. */
    fun humanProjectName(name: String): String {
        val n = name.trim()
        if (!folderLike.matches(n)) return n
        return n.replace(Regex("[-_.]+"), " ").replaceFirstChar { it.uppercaseChar() }
    }
}
