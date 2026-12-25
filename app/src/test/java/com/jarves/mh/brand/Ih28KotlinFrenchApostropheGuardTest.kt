package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IH28 (DR-IH27 SHOULD-1, NIT-3): French text in Kotlin keeps the typographic ’ like values-fr does. Fails if a string
 * literal in app/src/main (Kotlin) has a French elision with a straight apostrophe — l', d', n', s', c', j', m', t', qu',
 * jusqu', lorsqu', puisqu', quoiqu' (bare or escaped \') right before a letter. English (don't, project's) does not match:
 * an elision letter must start a word. Comments are skipped; only string literals ("…" and """…""") are read.
 *
 * Text that is NOT shown to the person keeps its straight apostrophe on purpose and is listed in [allowed]: prompts sent to
 * a model, regexes and keyword lists that match what people or models type, and machine formats. Each entry names the
 * file and a fragment of the literal; an entry that no longer matches anything fails the test, so the list cannot rot.
 */
class Ih28KotlinFrenchApostropheGuardTest {
    private val elision = Regex("""(?<!\p{L})(?:[cdjlmnstCDJLMNST]|[Qq]u|[Jj]usqu|[Ll]orsqu|[Pp]uisqu|[Qq]uoiqu)\\?'(?=\p{L})""")

    /** File (path under com/jarves/mh/) -> fragments of the literals allowed to keep the straight '. Keep it small. */
    private val allowed: Map<String, List<String>> = mapOf(
        // Prompts sent to a model (C-rule: prompts are not edited for typography).
        "harness/ContextCompaction.kt" to listOf("Résume notre conversation pour qu'une", "Ne modifie aucun fichier et n'exécute"),
        "outlaw/run/adapters/CliEngineAdapter.kt" to listOf("tu t'étais arrêté", "elle n'a PAS été donnée"),
        "outlaw/provider/codec/OpenAiResponsesCodec.kt" to listOf("(images produites par l'outil"),
        "outlaw/bench/BenchTasks.kt" to listOf("Ne change rien d'autre", "une liste d'au moins 3", "Supprime l'ancien module"),
        "outlaw/ux/Commands.kt" to listOf("S'il y a des échecs"),
        "outlaw/ux/SpecWorkflow.kt" to listOf("critères d'acceptation", "N'écris rien d'autre.", "dépend d'une autre. Puis", "Demande-moi d'abord", "dépend d'une autre. Ne"),
        "outlaw/ux/Suggestions.kt" to listOf("Tu réécris la demande d'un"),
        "outlaw/hermes/BoundedMemory.kt" to listOf("Notes de l'agent (MEMORY.md)", "via l'outil `memory`"), // memory block of the prompt; the UI title comes from resources
        "outlaw/ux/RepoExtensions.kt" to listOf("## Quand l'utiliser"), // SKILL.md written for the agent
        // 0.2.2: regexes that read what the person or the agent TYPED (a keyboard's straight ' must match), and the key-env
        // line of the agent's prompt (never shown on screen).
        // Text printed to the agent by the andon hook script; AndonTest pins it equal to the asset script's copy.
        "hooks/AndonProtocol.kt" to listOf("choisis l'option la plus prudente"),
        // Regexes and keyword lists that match typed text (TaskKindPicker folds ’ to ' before matching, IH28-c).
        "harness/TurnReview.kt" to listOf("""c\'est bon"""),
        "outlaw/agent/TaskKindPicker.kt" to listOf("qu'est-ce que", "c'est quoi"),
        // 0.2.5 team watchdog: the words an agent TYPES to say it finished (both apostrophes on purpose); never shown.
        "outlaw/team/TeamWork.kt" to listOf("c'est fait|c’est fait"),
        // Machine format (date pattern), not French.
        "outlaw/devtools/BugReportTool.kt" to listOf("yyyy-MM-dd'T'HH"),
    )

    /** (line, text) of every string literal in Kotlin source; comments skipped; ${…} templates blanked. */
    internal fun literals(src: String): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        var i = 0
        var line = 1
        val n = src.length
        while (i < n) {
            val c = src[i]
            when {
                c == '\n' -> { line++; i++ }
                src.startsWith("//", i) -> { val j = src.indexOf('\n', i); i = if (j < 0) n else j }
                src.startsWith("/*", i) -> {
                    val j = src.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    line += src.substring(i, j).count { it == '\n' }; i = j
                }
                src.startsWith("\"\"\"", i) -> {
                    var j = src.indexOf("\"\"\"", i + 3).let { if (it < 0) n else it }
                    while (j + 3 < n && src[j + 3] == '"') j++
                    out += line to src.substring(i + 3, j)
                    line += src.substring(i, j).count { it == '\n' }; i = minOf(n, j + 3)
                }
                c == '"' -> {
                    val sb = StringBuilder()
                    var j = i + 1
                    while (j < n && src[j] != '"' && src[j] != '\n') {
                        if (src[j] == '\\' && j + 1 < n) { sb.append(src, j, j + 2); j += 2; continue }
                        if (src.startsWith("\${", j)) {
                            var depth = 0
                            while (j < n) {
                                if (src[j] == '{') depth++ else if (src[j] == '}') { depth--; if (depth == 0) { j++; break } }
                                j++
                            }
                            sb.append(" ")
                            continue
                        }
                        sb.append(src[j]); j++
                    }
                    out += line to sb.toString()
                    i = j + 1
                }
                c == '\'' -> i += when { // a char literal: 'x', '\'', '\u2019'
                    i + 1 < n && src[i + 1] == '\\' -> if (i + 2 < n && src[i + 2] == 'u') 8 else 4
                    i + 2 < n && src[i + 2] == '\'' -> 3
                    else -> 1
                }
                else -> i++
            }
        }
        return out
    }

    private fun srcDir(): File = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @Test fun theScannerReadsLiteralsSkipsCommentsAndFindsBothStraightForms() {
        val src = "// l'avis\n/* d'abord */ val a = \"Ouvrir l'app\"\nval b = 'x'; val q = '\\''\n" +
            "val c = \"\"\"\nRéécrire l\\'historique\"\"\"\nval d = \"don't \${x(\"y\")} l’app\"\n"
        val lits = literals(src)
        assertEquals(listOf(2 to "Ouvrir l'app", 4 to "\nRéécrire l\\'historique", 6 to "don't   l’app"), lits)
        assertEquals(listOf(true, true, false), lits.map { elision.containsMatchIn(it.second) })
        assertTrue(elision.containsMatchIn("Qu'est-ce") && elision.containsMatchIn("jusqu'au"))
        assertTrue(!elision.containsMatchIn("the project's rule") && !elision.containsMatchIn("can't") && !elision.containsMatchIn("l’app"))
    }

    @Test fun noUserVisibleFrenchKotlinLiteralHasAStraightApostrophe() {
        val root = srcDir()
        val files = root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
        assertTrue("no Kotlin source found under ${root.path}", files.size > 100)
        val used = mutableSetOf<Pair<String, String>>()
        val hits = mutableListOf<String>()
        for (f in files.sortedBy { it.path }) {
            val rel = f.relativeTo(root).invariantSeparatorsPath.substringAfter("com/jarves/mh/")
            val ok = allowed[rel].orEmpty()
            for ((ln, text) in literals(f.readText())) {
                if (!elision.containsMatchIn(text)) continue
                val frag = ok.firstOrNull { text.contains(it) }
                if (frag != null) used += rel to frag else hits += "$rel:$ln: ${text.trim().take(120)}"
            }
        }
        assertTrue("straight apostrophe in French Kotlin text (use ’, or allow-list a prompt/regex with a reason):\n" +
            hits.joinToString("\n"), hits.isEmpty())
        val stale = allowed.flatMap { (f, l) -> l.map { f to it } }.filter { it !in used }
        assertTrue("allow-list entries that match nothing (remove them): $stale", stale.isEmpty())
    }
}
