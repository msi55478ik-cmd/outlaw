package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * UXA A4 (UX_CHAT #7): the « Taille du texte » sample looked like a real request (« Ajoute un bouton « Payer avec
 * Wave » au panier. ») and its » could wrap alone. It is now a neutral sentence about the text size. Reads the shipped
 * French string. RED on 3f049946.
 */
class UxATextSizeSampleRedTest {
    private fun res(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    @Test
    fun frenchSampleIsANeutralSentence() {
        val line = File(res(), "values-fr/strings_d04.xml").readLines().single { it.contains("name=\"d6_st_text_sample\"") }
        val text = line.substringAfter(">").substringBeforeLast("</string>")
        assertEquals("Aperçu du texte", text)
    }
}
