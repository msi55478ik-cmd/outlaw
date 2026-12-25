package com.jarves.mh.brand

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * 2.2 copy cut (Guest 2026-10-26: « Enlève les petites phrases sur tous les layouts, utilise ce que font les géants de la
 * tech »), lint-style: reads the Kotlin sources and values-fr, no Android needed.
 *
 *  - a row's `value` (InsetGroupedRow, ListRow, OutlawRow, PremiumSummaryRow) and an EmptyState's title are short states:
 *    at most 4 words, no final period — never a description;
 *  - a group has no footer any more; the one `consequence` line allowed under a group is on an explicit list;
 *  - the row composables no longer take a `subtitle`.
 *
 * A value built at run time (an account, a size, a host) is data, not copy, and is not read here.
 */
class CopyRulesTest {
    private val app = listOf(File("."), File("app")).first { File(it, "src/main/java").isDirectory }
    private val javaRoot = File(app, "src/main/java")
    private val fr: Map<String, String> by lazy { loadStrings(File(app, "src/main/res/values-fr")) }
    private val sources: List<Pair<File, String>> by lazy {
        javaRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.map { it to it.readText() }.toList()
    }

    private val valueSlots = mapOf(
        "InsetGroupedRow" to Slot(named = "value"),
        "ListRow" to Slot(named = "value"),
        "OutlawRow" to Slot(named = "value"),
        "PremiumSummaryRow" to Slot(named = "value"),
        "EmptyState" to Slot(named = "title", positional = 1),
    )

    /** The only keys allowed in a group's `consequence` line: a consequence the person must read before acting. */
    private val consequenceAllowed = emptySet<String>() // beta-4 F3 sentence purge: the last one (s3_mcp_project_footer) went

    @Test fun rowValuesAndEmptyTitlesAreShortStates() {
        val bad = mutableListOf<String>()
        var checked = 0
        for ((file, text) in sources) for ((name, slot) in valueSlots) for (call in calls(text, name)) {
            val expr = slot.expression(call.args) ?: continue
            for (key in keysIn(expr)) {
                val s = fr[key] ?: continue
                checked++
                problem(s)?.let { bad += "${file.name}:${call.line} $name.${slot.named} R.string.$key « $s » — $it" }
            }
            for (lit in literalsIn(expr)) problem(lit)?.let { bad += "${file.name}:${call.line} $name.${slot.named} \"$lit\" — $it" }
        }
        assertTrue("the scan found no slot strings — the parser is broken", checked >= 10)
        assertTrue("decorative sentences left in short-state slots:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun onlyListedConsequencesSitUnderAGroup() {
        val bad = mutableListOf<String>()
        for ((file, text) in sources) for (call in calls(text, "InsetGroupedSection")) {
            val expr = named(call.args, "consequence") ?: continue
            val keys = keysIn(expr)
            if (keys.isEmpty() || keys.any { it !in consequenceAllowed }) bad += "${file.name}:${call.line} consequence = $expr"
        }
        assertTrue("group footers are gone; a consequence line must be on the list:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun rowsTakeNoSubtitleAndGroupsNoFooter() {
        val bad = mutableListOf<String>()
        for ((file, text) in sources) {
            for (name in valueSlots.keys + "InsetGroupedSection") {
                val sig = Regex("""fun\s+$name\s*\(""").find(text) ?: continue
                val params = balanced(text, sig.range.last) ?: continue
                for (p in listOf("subtitle", "footer", "description", "body")) {
                    if (Regex("""(^|[\s,(])$p\s*:""").containsMatchIn(params)) bad += "${file.name}: $name($p: …)"
                }
            }
        }
        assertTrue("row/group APIs must not offer a sentence slot:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    // ---- rules ----

    private fun problem(raw: String): String? {
        val s = raw.replace("\\'", "'").replace("\\n", " ").trim()
        val words = s.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() || it == '%' } }
        return when {
            words > 4 -> "$words words (max 4)"
            s.endsWith(".") && !s.endsWith("…") && !s.endsWith("...") -> "ends with a period"
            else -> null
        }
    }

    // ---- a small Kotlin call reader (strings, chars and comments aware) ----

    private data class Slot(val named: String, val positional: Int? = null) {
        fun expression(args: String): String? =
            named(args, named) ?: positional?.let { i -> splitTop(args).getOrNull(i)?.takeIf { !Regex("""^\s*\w+\s*=[^=]""").containsMatchIn(it) } }
    }

    private data class Call(val args: String, val line: Int)

    private fun calls(text: String, name: String): List<Call> {
        val out = mutableListOf<Call>()
        Regex("""(?<![\w.])$name\s*\(""").findAll(text).forEach { m ->
            val before = text.substring(maxOf(0, m.range.first - 4), m.range.first)
            if (before.endsWith("fun ")) return@forEach
            val args = balanced(text, m.range.last) ?: return@forEach
            out += Call(args, text.substring(0, m.range.first).count { it == '\n' } + 1)
        }
        return out
    }

    companion object {
        /** The text between the '(' at [open] and its matching ')'. */
        fun balanced(text: String, open: Int): String? {
            var depth = 0
            var i = open
            while (i < text.length) {
                val ch = text[i]
                when {
                    text.startsWith("\"\"\"", i) -> { val e = text.indexOf("\"\"\"", i + 3); if (e < 0) return null; i = e + 2 }
                    ch == '"' -> i = skipString(text, i)
                    ch == '\'' -> { i++; while (i < text.length && text[i] != '\'') { if (text[i] == '\\') i++; i++ } }
                    text.startsWith("//", i) -> { val e = text.indexOf('\n', i); i = if (e < 0) text.length else e }
                    text.startsWith("/*", i) -> { val e = text.indexOf("*/", i + 2); i = if (e < 0) text.length else e + 1 }
                    ch == '(' || ch == '[' || ch == '{' -> depth++
                    ch == ')' || ch == ']' || ch == '}' -> { depth--; if (depth == 0) return text.substring(open + 1, i) }
                }
                i++
            }
            return null
        }

        private fun skipString(text: String, start: Int): Int {
            var i = start + 1
            while (i < text.length && text[i] != '"') {
                if (text[i] == '\\') i++
                else if (text.startsWith("\${", i)) { var d = 0; while (i < text.length) { if (text[i] == '{') d++; if (text[i] == '}') { d--; if (d == 0) break }; i++ } }
                i++
            }
            return i
        }

        fun splitTop(args: String): List<String> {
            val out = mutableListOf<String>()
            var depth = 0
            var last = 0
            var i = 0
            while (i < args.length) {
                val ch = args[i]
                when {
                    ch == '"' -> i = skipString(args, i)
                    ch == '(' || ch == '[' || ch == '{' -> depth++
                    ch == ')' || ch == ']' || ch == '}' -> depth--
                    ch == ',' && depth == 0 -> { out += args.substring(last, i); last = i + 1 }
                }
                i++
            }
            if (args.substring(last).isNotBlank()) out += args.substring(last)
            return out
        }

        fun named(args: String, name: String): String? =
            splitTop(args).firstNotNullOfOrNull { a -> Regex("""^\s*$name\s*=(?!=)\s*(.*)$""", RegexOption.DOT_MATCHES_ALL).find(a)?.groupValues?.get(1) }

        fun keysIn(expr: String): List<String> = Regex("""R\.(?:string|plurals)\.(\w+)""").findAll(expr).map { it.groupValues[1] }.toList()

        /** Plain string literals of an expression (no templates: a template is data). */
        fun literalsIn(expr: String): List<String> =
            Regex("\"((?:[^\"\\\\$]|\\\\.)*)\"").findAll(expr).map { it.groupValues[1] }.filter { it.any(Char::isLetter) }.toList()

        fun loadStrings(dir: File): Map<String, String> {
            val out = HashMap<String, String>()
            val dbf = DocumentBuilderFactory.newInstance()
            dir.listFiles { f -> f.extension == "xml" }.orEmpty().forEach { f ->
                val root = dbf.newDocumentBuilder().parse(f).documentElement
                val nodes = root.childNodes
                for (i in 0 until nodes.length) {
                    val e = nodes.item(i) as? Element ?: continue
                    when (e.tagName) {
                        "string" -> out[e.getAttribute("name")] = e.textContent
                        "plurals" -> {
                            val items = e.getElementsByTagName("item")
                            val other = (0 until items.length).map { items.item(it) as Element }.firstOrNull { it.getAttribute("quantity") == "other" }
                            if (other != null) out[e.getAttribute("name")] = other.textContent
                        }
                    }
                }
            }
            return out
        }
    }
}
