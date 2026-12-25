package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UXA DS-E #39 (DESIGN_AUDIT #39): in French a number and its unit never split across two lines (« environ 60⏎Mo. »):
 * a no-break space (U+00A0) before Mo/Go/Ko/s/min/h/ms and a narrow one (U+202F) before %. Reads the real resource files
 * that ship. RED on 3f049946 (11 lines).
 */
class UxAFrenchUnitNbspRedTest {
    private fun resDir(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val plainSpace = Regex("""[0-9] (Mo|Go|Ko|s|min|h|ms|%)(?![\p{L}])""")

    @Test
    fun numbersStayWithTheirUnit() {
        val files = resDir().listFiles { f -> f.isDirectory && (f.name == "values-fr" || f.name.startsWith("values-fr-")) }.orEmpty()
            .flatMap { d -> d.listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList() }
        assertTrue("French resource files found", files.isNotEmpty())
        val bad = files.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (line.contains("translatable=\"false\"")) null
                else if (plainSpace.containsMatchIn(line)) "${f.name}:${i + 1}" else null
            }
        }
        assertTrue("number and unit split by an ordinary space: $bad", bad.isEmpty())
    }
}
