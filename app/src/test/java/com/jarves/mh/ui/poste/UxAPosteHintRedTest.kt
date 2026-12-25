package com.jarves.mh.ui.poste

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX6 (DR-DRFIX N3): on 3f049946 Poste's composer hint carried the project name (« Confie une mission à %1$s… »)
 * and was cut mid-word (« Confie une mission à boutiq… »). Reads the shipped composer and French strings. RED on 3f049946.
 */
class UxAPosteHintRedTest {
    private fun main(path: String): String = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun theHintIsShortAndCarriesNoName() {
        val fr = main("res/values-fr/strings_05n.xml")
        // DR_UXB1 NIT3 (UXB8): the short « Nouvelle mission… » gave way to the one placeholder « Écris ta demande… ».
        assertTrue("<string name=\"n_composer_hint_none\">Message</string>" in fr) // 2.2 copy cut: the placeholder is « Message »
        assertFalse("name=\"n_composer_hint\"" in fr)
        assertFalse("R.string.n_composer_hint, projectName" in main("java/com/jarves/mh/ui/poste/PosteComposer.kt"))
    }
}
