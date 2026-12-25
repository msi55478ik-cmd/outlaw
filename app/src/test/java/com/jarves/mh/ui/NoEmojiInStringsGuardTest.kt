package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta-4 F3 (AUDIT B #42, « 📲 Installer l’APK »): no emoji in any string of the 7 locales — chrome speaks in words and icons. */
class NoEmojiInStringsGuardTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun `no emoji in the 7 locales`() {
        val emoji = Regex("""[\x{1F300}-\x{1FAFF}\x{2600}-\x{27BF}\x{2B50}\x{2705}\x{274C}]""")
        val bad = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh").flatMap { dir ->
            File(main, "res/$dir").listFiles { f -> f.extension == "xml" }.orEmpty().flatMap { f ->
                Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(f.readText())
                    .filter { emoji.containsMatchIn(it.groupValues[2]) }.map { "$dir/${f.name} ${it.groupValues[1]}: ${it.groupValues[2].take(60)}" }.toList()
            }
        }
        assertTrue("emoji in strings:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
