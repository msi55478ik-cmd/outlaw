package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.0 CO « cacher la plomberie » (Guest: no geek wording, no internal names on screen): no string in the 7 locales
 * shows a connector's raw id (`mcp__…`), a hook, the PRoot sandbox, stderr, null, an Exception or a project config path.
 * « exit code » is allowed only on the code side's terminal / build / git lines (the developer side keeps its design).
 */
class NoPlumbingInUiGuardTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val dirs = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")
    private val plumbing = Regex("""(mcp__|\bhooks?\b|PRoot|stderr|\bnull\b|Exception|\.agents/|hooks\.json)""", RegexOption.IGNORE_CASE)
    private val exitCode = Regex("""exit code""", RegexOption.IGNORE_CASE)
    /** The code side's terminal, Gradle and git lines (Guest 11:55 AM: the developer side keeps its design). */
    private val codeSide = setOf("an_diag_exit_code", "d04_term_exit_code", "vm_gradle_build_failed", "vm_git_clone_failed_exit", "md_reason_agent_exit_code")

    private fun strings(dir: String): List<Pair<String, String>> =
        File(main, "res/$dir").listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { f ->
            Regex("""<(string|plurals)\s+name="([^"]+)"[^>]*>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText())
                .map { it.groupValues[2] to it.groupValues[3] }.toList()
        }

    @Test fun `no plumbing word in any locale`() {
        for (dir in dirs) {
            val bad = strings(dir).filter { (_, v) -> plumbing.containsMatchIn(v) }
            assertTrue("$dir shows plumbing: $bad", bad.isEmpty())
        }
    }

    @Test fun `exit codes only on the code side`() {
        for (dir in dirs) {
            val bad = strings(dir).filter { (k, v) -> exitCode.containsMatchIn(v) && k !in codeSide }
            assertTrue("$dir: $bad", bad.isEmpty())
        }
    }

    @Test fun `the guard sees the strings it scans`() {
        assertTrue(strings("values-fr").size > 1000)
        assertTrue(strings("values").any { it.first == "d6_hooks_title" })
    }
}
