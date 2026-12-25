package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX1 (DR-UXA MUST 12, copy blockers): the user-facing name is « Antigravity », never the CLI nickname « agy »
 * (the stall card read « ni réponse d’agy »), and the model picker no longer promises a date it never shows
 * (« (dernière actualisation) »). Reads the shipped strings of every locale. RED on 3f049946.
 */
class UxACopyAntigravityRedTest {
    private fun res(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val text = Regex("<string name=\"([^\"]+)\"[^>]*>([^<]*)</string>")

    @Test
    fun noStringShowsTheCliNicknameAgy() {
        val bad = res().listFiles { f -> f.isDirectory && f.name.startsWith("values") }!!.flatMap { dir ->
            dir.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }!!.flatMap { f ->
                text.findAll(f.readText()).filter { Regex("\\bagy\\b").containsMatchIn(it.groupValues[2]) }
                    .map { "${dir.name}/${f.name}:${it.groupValues[1]}" }.toList()
            }
        }
        assertTrue("strings still say agy: $bad", bad.isEmpty())
    }

    @Test
    fun stallCardNamesAntigravityWithElision() {
        // 2.2 copy cut: the stall card body is a state (« Aucune activité »), no sentence and never the nickname.
        val fr = File(res(), "values-fr/strings_l03.xml").readLines().single { "name=\"l03_review_stall_body\"" in it }
        assertFalse(fr, Regex("\\bagy\\b").containsMatchIn(fr))
        assertTrue(fr, ">Aucune activité<" in fr)
    }

    @Test
    fun pickerLineHasNoDatelessRefreshClaim() {
        val fr = File(res(), "values-fr/strings_picker.xml").readText()
        val line = fr.lines().single { "name=\"picker_provider_discovered\"" in it }
        assertFalse(line, "actualisation" in line)
        assertTrue(line, "Liste lue chez le fournisseur." in line)
    }
}
