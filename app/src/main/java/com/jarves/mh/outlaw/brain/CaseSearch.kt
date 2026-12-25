package com.jarves.mh.outlaw.brain

import java.text.Normalizer
import kotlin.math.ln

/**
 * Local keyword retrieval (Okapi BM25) over a few hundred short cases: no network, no embeddings, no model. The text of a
 * case is its title, symptom, cause, fix and rule; its tags count twice. Accents and case are folded, French and English
 * stop words dropped, and a light plural fold (« tests » = « test ») applied. Pure and deterministic: ties keep input order.
 */
object CaseSearch {
    private const val K1 = 1.2
    private const val B = 0.75

    fun tokens(text: String): List<String> {
        val folded = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")
        return SPLIT.split(folded).flatMap { t -> if (t.any(::isHan)) hanBigrams(t) else listOf(t) }.mapNotNull { t ->
            if ((t.length < 3 && !t.any(::isHan)) || t in STOP || t.all(Char::isDigit)) null
            else if (t.length > 4 && t.endsWith('s') && !t.endsWith("ss")) t.dropLast(1) else t
        }
    }

    private fun docTokens(c: BrainCase): List<String> =
        tokens(listOf(c.title, c.symptom, c.cause, c.fix, c.rule).joinToString(" ")) + tokens(c.tags.joinToString(" ")).let { it + it }

    /** The [k] cases most relevant to [query], best first; cases with no shared term are never returned. */
    fun rank(query: String, cases: List<BrainCase>, k: Int, ownBoost: Double = 1.2): List<BrainCase> {
        val q = tokens(query).distinct()
        if (q.isEmpty() || cases.isEmpty() || k <= 0) return emptyList()
        val docs = cases.map { docTokens(it) }
        val avg = docs.sumOf { it.size }.toDouble() / docs.size
        val df = HashMap<String, Int>()
        docs.forEach { d -> d.toSet().forEach { df[it] = (df[it] ?: 0) + 1 } }
        val n = docs.size
        return cases.indices.mapNotNull { i ->
            val d = docs[i]
            val tf = d.groupingBy { it }.eachCount()
            var s = 0.0
            for (t in q) {
                val f = tf[t] ?: continue
                val idf = ln(1.0 + (n - (df[t] ?: 0) + 0.5) / ((df[t] ?: 0) + 0.5))
                s += idf * (f * (K1 + 1)) / (f + K1 * (1 - B + B * d.size / avg.coerceAtLeast(1.0)))
            }
            if (s <= 0.0) null else Triple(i, if (cases[i].own) s * ownBoost else s, cases[i])
        }.sortedWith(compareByDescending<Triple<Int, Double, BrainCase>> { it.second }.thenBy { it.first }).take(k).map { it.third }
    }

    private val MARKS = Regex("\\p{Mn}+")
    // Critic S2: every script's letters and digits are terms (Arabic, Cyrillic, Devanagari…), not only a-z.
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+") // \p{M}: Devanagari vowel signs (Mc) stay inside the term (critic R2)

    private fun isHan(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN

    /** Han text has no spaces: its terms are overlapping pairs of characters (a lone character stays one term). */
    private fun hanBigrams(t: String): List<String> = if (t.length < 2) listOf(t) else (0 until t.length - 1).map { t.substring(it, it + 2) }
    private val STOP = setOf(
        "les", "des", "une", "est", "pas", "que", "qui", "pour", "dans", "sur", "avec", "par", "son", "ses", "aux", "ce", "cet", "cette",
        "mais", "ou", "donc", "car", "plus", "tout", "tous", "fait", "faire", "peux", "peut", "moi", "toi", "mon", "ton", "nos", "vos",
        "leur", "elle", "ils", "nous", "vous", "avoir", "etre", "the", "and", "for", "with", "this", "that", "from", "are", "was", "not",
        "you", "can", "how", "why", "what", "when", "into", "une", "quand", "comment", "pourquoi", "stp", "merci", "avant", "apres",
    )
}
