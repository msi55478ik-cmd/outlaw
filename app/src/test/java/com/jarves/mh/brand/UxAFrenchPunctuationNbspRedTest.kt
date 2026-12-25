package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 (CRITIC_COPY_R2 S-R2-3): French puts a no-break space (U+00A0, or the narrow U+202F) before « : », « ? »,
 * « ! » and « ; », so the sign never starts a line alone (« Code⏎: 1234 »). The guillemet and unit tests did not cover
 * it: 156 strings in values-fr had an ordinary space. Reads the real resource files that ship, like UxAFrenchUnitNbspRedTest.
 */
class UxAFrenchPunctuationNbspRedTest {
    private fun resDir(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val element = Regex("""<(string|item)[^>]*>(.*?)(</\1>|$)""")
    private val plainSpace = Regex("""(?<=\S) [:?!;](?=[\s<"»)]|$)""")

    @Test
    fun aDoubleSignNeverFollowsAnOrdinarySpace() {
        val files = resDir().listFiles { f -> f.isDirectory && (f.name == "values-fr" || f.name.startsWith("values-fr-")) }.orEmpty()
            .flatMap { d -> d.listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList() }
        assertTrue("French resource files found", files.isNotEmpty())
        val bad = files.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (line.contains("translatable=\"false\"") || line.trimStart().startsWith("<!--")) return@mapIndexedNotNull null
                val text = element.find(line)?.groupValues?.get(2) ?: return@mapIndexedNotNull null
                if (plainSpace.containsMatchIn(text)) "${f.name}:${i + 1}" else null
            }
        }
        assertTrue("${bad.size} French strings with an ordinary space before : ? ! ; — $bad", bad.isEmpty())
    }
}
