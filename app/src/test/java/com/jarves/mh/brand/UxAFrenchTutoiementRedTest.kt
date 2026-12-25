package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UXA DS-E #6 (DESIGN_AUDIT #6): the app says « tu » everywhere; 16 French texts (first run, project sheet, model picker)
 * still said « vous / votre / vos » or an imperative in -ez. Reads the real resource files that ship. RED on 3f049946.
 */
class UxAFrenchTutoiementRedTest {
    private fun resDir(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val vous = Regex("""(?i)(?<![\p{L}-])(vous|votre|vos)(?![\p{L}])""")
    private val imperative = Regex("""(?<![\p{L}])(Connectez|Ajoutez|Choisissez|Saisissez|Donnez|Vérifiez|Partez|apportez|réessayez|réglez)(?![\p{L}])""")

    @Test
    fun frenchTextsSayTu() {
        val files = resDir().listFiles { f -> f.isDirectory && (f.name == "values-fr" || f.name.startsWith("values-fr-")) }.orEmpty()
            .flatMap { d -> d.listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList() }
        assertTrue("French resource files found", files.isNotEmpty())
        val bad = files.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (line.contains("translatable=\"false\"")) null
                else if (vous.containsMatchIn(line) || imperative.containsMatchIn(line)) "${f.name}:${i + 1}" else null
            }
        }
        assertTrue("vouvoiement in French texts: $bad", bad.isEmpty())
    }
}
