package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 (Guest's beta-3 Réglages capture, 2026-10-27: five « Bientôt » rows — Canaux de messagerie, Verrouillage de
 * l'app, Portefeuille, Automatisations, Appareils): nothing fake ships. No « Bientôt » / « soon » label in any locale,
 * and no « …_soon » test tag left on a row that cannot be used.
 */
class NoSoonRowGuardTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun `no soon label in the 7 locales`() {
        val words = mapOf(
            "values" to Regex("""(?i)\b(coming )?soon\b"""), "values-fr" to Regex("""(?i)bientôt"""), "values-es" to Regex("""(?i)pronto"""),
            "values-ru" to Regex("""(?i)(^|[^\p{L}])скоро([^\p{L}]|$)"""), "values-zh" to Regex("""即将推出|敬请期待"""), "values-hi" to Regex("""जल्द"""), "values-ar" to Regex("""قريبًا|قريبا"""),
        )
        val bad = words.flatMap { (dir, w) ->
            File(main, "res/$dir").listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { f ->
                Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText())
                    .filter { w.containsMatchIn(it.groupValues[2]) }.map { "$dir/${f.name} ${it.groupValues[1]}: ${it.groupValues[2].take(60)}" }.toList()
            }
        }
        assertTrue("« Bientôt » labels:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun `no soon row is left in the UI`() {
        val bad = File(main, "java").walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> Regex(""""[a-z0-9_]*_soon"|R\.string\.[a-z0-9_]*soon\b""").containsMatchIn(l) }.map { (i, l) -> "${f.name}:${i + 1}: ${l.trim()}" }
        }.toList()
        assertTrue("soon rows:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
