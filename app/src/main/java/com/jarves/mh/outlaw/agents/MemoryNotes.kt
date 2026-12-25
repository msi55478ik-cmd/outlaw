package com.jarves.mh.outlaw.agents

import java.text.Normalizer
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * OUTLAW 0.2.0 A6 (Guest 2 Nov: « comme pour Meta Muse aussi mémoire soul et mémoires », « Oui » to the memory graph):
 * an agent's MEMORY.md read as notes — one per bullet or paragraph line, under its heading — for the Mémoire tab's
 * « Liste » (each note with « Oublier ») and « Graphe » (the agent in the middle, its headings around it, each note a dot
 * linked to its heading, each @name a person linked to the notes that name it). Pure and deterministic: the same text
 * always gives the same notes, the same dots at the same places.
 */
object MemoryNotes {
    enum class Kind { PERSON, PROJECT, PREFERENCE, NOTE }

    /** One note: its words as written (inline Markdown kept for drawing), the plain words, its heading, its source lines. */
    data class Note(
        val id: Int,
        val raw: String,
        val text: String,
        val section: String?,
        val kind: Kind,
        val lines: IntRange,
        val people: List<String>,
    )

    enum class Type { CENTER, GROUP, PERSON, NOTE }

    /** A dot at ([x], [y]) in a unit square (left-to-right; the page mirrors it in RTL); [notes] = the notes it opens. */
    data class Node(val key: String, val label: String, val type: Type, val kind: Kind, val notes: List<Int>, val x: Float, val y: Float)
    data class Edge(val from: String, val to: String)
    data class Graph(val nodes: List<Node>, val edges: List<Edge>)

    const val CENTER_KEY = "c"
    /** The note dots drawn at most (each keeps a 48 dp target on the ring); the rest open from their heading or the middle. */
    const val MAX_NOTE_DOTS = 16
    const val MAX_PEOPLE = 6
    const val MAX_GROUP_DOTS = 8
    const val MAX_INNER_DOTS = 10

    private val HEADING = Regex("^#{1,6}\\s+(.*)$")
    private val BOLD_HEADING = Regex("^(\\*\\*|__)([^*_]+)(\\*\\*|__)\\s*:?$")
    private val BULLET = Regex("^([-*+]|\\d+[.)])\\s+(.*)$")
    private val RULE = Regex("^([-*_]\\s*){3,}$")
    private val MENTION = Regex("@([\\p{L}][\\p{L}\\p{N}_.\\-]*)")

    fun notes(markdown: String): List<Note> {
        val lines = markdown.replace("\r", "").split('\n')
        val out = ArrayList<Note>()
        var section: String? = null
        var sectionKind = Kind.NOTE
        var fence = false
        var last: Note? = null
        lines.forEachIndexed { i, line ->
            val t = line.trim()
            if (t.startsWith("```")) { fence = !fence; last = null; return@forEachIndexed }
            if (fence) return@forEachIndexed
            if (t.isEmpty() || RULE.matches(t)) { last = null; return@forEachIndexed }
            val h = HEADING.find(t)?.groupValues?.get(1) ?: BOLD_HEADING.find(t)?.groupValues?.get(2)
            if (h != null) {
                section = plain(h).trimEnd(':', ' ').ifEmpty { null }
                sectionKind = section?.let(::kindOfHeading) ?: Kind.NOTE
                last = null
                return@forEachIndexed
            }
            val b = BULLET.find(t)
            val prev = last
            // A line indented under a bullet (not a bullet itself) continues that note.
            if (b == null && prev != null && line.firstOrNull()?.isWhitespace() == true) {
                val raw = prev.raw + " " + t.removePrefix("> ")
                val merged = prev.copy(raw = raw, text = plain(raw), lines = prev.lines.first..i, people = mentions(raw))
                out[out.lastIndex] = merged.copy(kind = kindOf(merged.text, merged.people, sectionKind))
                last = out.last()
                return@forEachIndexed
            }
            val raw = (b?.groupValues?.get(2) ?: t.removePrefix("> ")).trim()
            val text = plain(raw)
            if (text.isEmpty()) { last = null; return@forEachIndexed }
            val people = mentions(raw)
            val n = Note(out.size, raw, text, section, kindOf(text, people, sectionKind), i..i, people)
            out += n
            last = n
        }
        return out
    }

    /**
     * The Mémoire without [note] (matched by its source lines and words); its heading goes too when nothing is left under
     * it. Unchanged when the note is no longer there (the text changed meanwhile).
     */
    fun forget(markdown: String, note: Note): String {
        val current = notes(markdown).firstOrNull { it.lines == note.lines && it.text == note.text } ?: return markdown
        val lines = markdown.replace("\r", "").split('\n').toMutableList()
        val drop = current.lines.toMutableSet()
        if (current.section != null) {
            val left = notes(markdown).filter { it.section == current.section && it.id != current.id && sameBlock(markdown, it, current) }
            if (left.isEmpty()) {
                // Its heading: the nearest real heading line above the note (never a « # » line inside a code block).
                val h = headingLineOf(markdown, current.lines.first)
                if (h >= 0) drop += h
            }
        }
        val kept = lines.filterIndexed { i, _ -> i !in drop }
        // No run of more than one blank line, no blank line first.
        val tidy = ArrayList<String>()
        kept.forEach { l -> if (l.isBlank() && (tidy.isEmpty() || tidy.last().isBlank())) return@forEach; tidy += l }
        val endsWithNewline = markdown.endsWith("\n")
        while (tidy.isNotEmpty() && tidy.last().isBlank()) tidy.removeAt(tidy.lastIndex)
        return tidy.joinToString("\n") + if (endsWithNewline && tidy.isNotEmpty()) "\n" else ""
    }

    /** Two notes under the same heading line (a heading text used twice is two blocks). */
    private fun sameBlock(markdown: String, a: Note, b: Note): Boolean =
        headingLineOf(markdown, a.lines.first) == headingLineOf(markdown, b.lines.first)

    /**
     * Gauntlet R3 (code S4): the line of the heading [line] sits under, or -1 — read top-down with the code-block state, as
     * [notes] reads it, so a « # comment » inside a ``` block is never taken for a heading.
     */
    internal fun headingLineOf(markdown: String, line: Int): Int {
        val lines = markdown.replace("\r", "").split('\n')
        var fence = false
        var heading = -1
        for (i in 0 until minOf(line, lines.size)) {
            val t = lines[i].trim()
            if (t.startsWith("```")) { fence = !fence; continue }
            if (fence) continue
            if (HEADING.matches(t) || BOLD_HEADING.matches(t)) heading = i
        }
        return heading
    }

    /**
     * Gauntlet R4: what « Enregistrer » writes — [edited], plus whatever was appended to the file since the editor opened on
     * [opened] (a running turn's new notes); a file changed in any other way keeps the person's text.
     */
    fun mergeEdit(opened: String, edited: String, now: String): String {
        if (now == opened || !now.startsWith(opened)) return edited
        val added = now.removePrefix(opened).trim('\n')
        return if (added.isEmpty()) edited else edited.trimEnd('\n') + "\n\n" + added + "\n"
    }

    /** Gauntlet R3: a note dot's caption — its first two words (a long first word is ellipsized by the view). */
    private val SMALL_WORDS = setOf("le", "la", "les", "l’", "l'", "un", "une", "des", "du", "de", "d’", "ta", "ton", "tes", "sa", "son", "ses", "mon", "ma", "mes", "the", "a", "an", "of", "el", "los", "las")

    fun shortLabel(text: String): String {
        // No « @ », stop at the first comma or colon (« @Awa, ta voisine » says « Awa »), at most 3 words / 16 characters.
        val parts = text.trim().split(',', ';', ':', '.', '—', '(').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        // Gauntlet R4: « @Awa, ta sœur… » is about Awa, whose own dot already says « Awa »: the words after the comma.
        val head = if (parts[0].startsWith("@") && ' ' !in parts[0] && parts.size > 1) parts[1] else parts[0]
        val words = head.replace("@", "").split(Regex("\\s+")).filter { it.isNotEmpty() }.dropWhile { it.lowercase() in SMALL_WORDS }
        val out = ArrayList<String>()
        for (w in words.take(3)) { if (out.isNotEmpty() && out.sumOf { it.length + 1 } + w.length > 16) break; out += w }
        // No caption ends on « les », « du », « en »…
        while (out.size > 1 && (out.last().length <= 3 || out.last().lowercase() in SMALL_WORDS)) out.removeAt(out.lastIndex)
        return out.joinToString(" ")
    }

    /** The graph of [markdown]: the agent ([centerLabel]) in the middle, headings around it, notes on the outer ring. */
    fun graph(markdown: String, centerLabel: String): Graph {
        val all = notes(markdown)
        val shown = all.take(MAX_NOTE_DOTS)
        val nodes = ArrayList<Node>()
        val edges = ArrayList<Edge>()
        nodes += Node(CENTER_KEY, centerLabel, Type.CENTER, Kind.NOTE, all.map { it.id }, 0.5f, 0.5f)
        if (all.isEmpty()) return Graph(nodes, edges)
        // Notes on the outer ring, grouped by heading (in order of first appearance), evenly spaced, the first at the top.
        val sections = all.mapNotNull { it.section }.distinct()
        val ordered = shown.sortedWith(compareBy<Note>({ n -> n.section?.let { sections.indexOf(it) } ?: Int.MAX_VALUE }, { it.id }))
        val step = 2 * PI / ordered.size
        val angle = HashMap<Int, Double>()
        ordered.forEachIndexed { i, n -> angle[n.id] = -PI / 2 + i * step }
        fun at(a: Double, r: Double) = (0.5 + r * cos(a)).toFloat() to (0.5 + r * sin(a)).toFloat()
        // People: each @name once (as first written).
        val people = LinkedHashMap<String, String>()
        all.forEach { n -> n.people.forEach { p -> people.putIfAbsent(p.lowercase(), p) } }
        // At most 10 dots fit on the inner ring with their 48 dp: headings first (8 at most), then people.
        val shownSections = sections.take(MAX_GROUP_DOTS)
        val personKeys = people.keys.take(minOf(MAX_PEOPLE, MAX_INNER_DOTS - shownSections.size))
        // Headings and people share the inner ring, each at the mean angle of its shown notes, kept apart so every dot
        // keeps a 48 dp target (0.6 rad on this ring ≈ 50 dp at a 312 dp graph).
        val inner = spread(
            shownSections.map { s -> "g:$s" to (ordered.filter { it.section == s }.map { angle.getValue(it.id) }.takeIf { it.isNotEmpty() }?.let(::meanAngle) ?: -PI / 2) } +
                personKeys.map { k -> "p:$k" to (ordered.filter { n -> n.people.any { it.lowercase() == k } }.map { angle.getValue(it.id) }.takeIf { it.isNotEmpty() }?.let(::meanAngle) ?: (PI / 2)) },
            minGap = 0.6,
        )
        shownSections.forEach { s ->
            val (x, y) = at(inner.getValue("g:$s"), INNER_RING)
            nodes += Node("g:$s", s, Type.GROUP, kindOfHeading(s), all.filter { it.section == s }.map { it.id }, x, y)
            edges += Edge(CENTER_KEY, "g:$s")
        }
        ordered.forEach { n ->
            val (x, y) = at(angle.getValue(n.id), NOTE_RING)
            nodes += Node("n:${n.id}", n.text, Type.NOTE, n.kind, listOf(n.id), x, y)
            edges += Edge(n.section?.takeIf { it in shownSections }?.let { "g:$it" } ?: CENTER_KEY, "n:${n.id}")
        }
        val shownIds = ordered.map { it.id }.toSet()
        personKeys.forEach { k ->
            val (x, y) = at(inner.getValue("p:$k"), INNER_RING)
            val named = all.filter { n -> n.people.any { it.lowercase() == k } }
            nodes += Node("p:$k", people.getValue(k), Type.PERSON, Kind.PERSON, named.map { it.id }, x, y)
            named.filter { it.id in shownIds }.forEach { edges += Edge("p:$k", "n:${it.id}") }
            if (named.none { it.id in shownIds }) edges += Edge(CENTER_KEY, "p:$k")
        }
        return Graph(nodes, edges)
    }

    const val INNER_RING = 0.27
    const val NOTE_RING = 0.43

    /** [items] sorted by angle, each pushed forward until it is at least [minGap] radians after the previous one. */
    private fun <K> spread(items: List<Pair<K, Double>>, minGap: Double): Map<K, Double> {
        if (items.isEmpty()) return emptyMap()
        val gap = minOf(minGap, 2 * PI / items.size)
        val sorted = items.sortedBy { norm(it.second) }
        val out = LinkedHashMap<K, Double>()
        var prev = Double.NEGATIVE_INFINITY
        sorted.forEach { (k, a0) ->
            var a = norm(a0)
            if (a - prev < gap) a = prev + gap
            out[k] = a
            prev = a
        }
        // Around the circle the last one must also stay clear of the first: else evenly spaced from the first.
        val first = out.values.first()
        if (out.size > 1 && first + 2 * PI - prev < gap) {
            val even = 2 * PI / out.size
            out.keys.toList().forEachIndexed { i, k -> out[k] = first + i * even }
        }
        return out
    }

    private fun norm(a: Double): Double { var x = a; while (x < -PI / 2) x += 2 * PI; while (x >= 3 * PI / 2) x -= 2 * PI; return x }

    private fun meanAngle(a: List<Double>): Double = atan2(a.sumOf { sin(it) }, a.sumOf { cos(it) })

    fun mentions(raw: String): List<String> = MENTION.findAll(raw).map { it.groupValues[1].trimEnd('.', '-', '_') }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.toList()

    /** The words without their Markdown marks (bold, code, links' brackets). */
    fun plain(s: String): String = s.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace("**", "").replace("__", "").replace("`", "").replace(Regex("\\s+"), " ").trim()

    private fun fold(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private val PEOPLE_WORDS = listOf("personne", "people", "person", "contact", "equipe", "team", "famille", "family", "amis", "friends", "clients", "collegues", "colleagues", "persona", "gente", "люди", "контакт", "команд", "人", "联系", "团队", "लोग", "संपर्क", "टीम", "أشخاص", "الناس", "فريق", "جهات")
    private val PROJECT_WORDS = listOf("projet", "project", "proyecto", "travail", "work", "trabajo", "chantier", "проект", "работ", "项目", "工作", "परियोजना", "प्रोजेक्ट", "काम", "مشروع", "مشاريع", "عمل")
    private val PREFERENCE_WORDS = listOf("prefer", "gout", "aime", "likes", "style", "habitude", "habit", "gusta", "toujours", "jamais", "always", "never", "plutot", "rather", "предпоч", "люб", "喜欢", "偏好", "पसंद", "يفضل", "تفضيل", "يحب")

    private fun kindOfHeading(h: String): Kind {
        val f = fold(h)
        return when {
            PEOPLE_WORDS.any { f.contains(it) } -> Kind.PERSON
            PROJECT_WORDS.any { f.contains(it) } -> Kind.PROJECT
            PREFERENCE_WORDS.any { f.contains(it) } -> Kind.PREFERENCE
            else -> Kind.NOTE
        }
    }

    private fun kindOf(text: String, people: List<String>, sectionKind: Kind): Kind {
        if (sectionKind != Kind.NOTE) return sectionKind
        val f = fold(text)
        val words = f.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        fun has(list: List<String>) = list.any { k -> words.any { w -> w.startsWith(k) } || (k.any { it.code > 0x2FFF } && f.contains(k)) }
        return when {
            people.isNotEmpty() -> Kind.PERSON
            has(PREFERENCE_WORDS) -> Kind.PREFERENCE
            has(PROJECT_WORDS) -> Kind.PROJECT
            else -> Kind.NOTE
        }
    }
}
