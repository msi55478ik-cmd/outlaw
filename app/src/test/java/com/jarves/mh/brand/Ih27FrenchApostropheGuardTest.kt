package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * IH27 (DR-IH26 NIT-2): the French strings keep the typographic ’. Fails if any values-fr*.xml string has a straight
 * apostrophe (escaped \' or bare ') between two letters. XML comments and tags are ignored; only the text is checked.
 * IH28 (DR-IH27 NIT-3): the XML entity forms &apos;, &#39; and &#x27; between letters are flagged too.
 */
class Ih27FrenchApostropheGuardTest {
    private val straight = Regex("""\p{L}(?:\\?'|&apos;|&#39;|&#[xX]27;)\p{L}""")

    private fun resDir(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    /** The text of an XML file with comments blanked (line numbers kept) and tags removed, line by line. */
    private fun textLines(xml: String): List<String> =
        xml.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)) { m -> "\n".repeat(m.value.count { it == '\n' }) }
            .lines().map { it.replace(Regex("<[^>]*>"), " ") }

    @Test fun theGuardSeesBothStraightFormsAndAcceptsTheTypographicOne() {
        assertTrue(straight.containsMatchIn("""L\'agent"""))
        assertTrue(straight.containsMatchIn("L'agent"))
        assertFalse(straight.containsMatchIn("L’agent"))
        assertFalse(straight.containsMatchIn("« d ' »"))
        assertTrue(straight.containsMatchIn("L&apos;agent"))
        assertTrue(straight.containsMatchIn("L&#39;agent"))
        assertTrue(straight.containsMatchIn("L&#x27;agent"))
        assertFalse(straight.containsMatchIn("« &apos; »"))
        val sample = "<!-- don't -->\n<r>\n  <string name=\"a\">L\\'x</string>\n  <string name=\"b\">L’x</string>\n</r>"
        val flagged = textLines(sample).withIndex().filter { straight.containsMatchIn(it.value) }.map { it.index + 1 }
        assertEquals(listOf(3), flagged)
    }

    @Test fun noFrenchStringHasAStraightApostropheBetweenLetters() {
        val files = resDir().listFiles { f -> f.isDirectory && (f.name == "values-fr" || f.name.startsWith("values-fr-")) }.orEmpty()
            .flatMap { d -> d.listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList() }
        assertTrue("no values-fr*/ xml found", files.isNotEmpty())
        val hits = files.sortedBy { it.path }.flatMap { f ->
            textLines(f.readText()).mapIndexedNotNull { i, line ->
                if (straight.containsMatchIn(line)) "${f.parentFile?.name}/${f.name}:${i + 1}: ${line.trim()}" else null
            }
        }
        assertTrue("straight apostrophe in French strings (use ’):\n" + hits.joinToString("\n"), hits.isEmpty())
    }
}
