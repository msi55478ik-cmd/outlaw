package com.jarves.mh.runtime

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HF126d (RV-126 design check): the « Auto only » block message — French « ne fonctionne que », a non-breaking space
 * before « : », and « Auto » quoted the way each language quotes the « Demander » mode name, in all 7 languages.
 */
class Hf126dDshCopyTest {
    private fun msg(lang: String): String {
        val path = "res/values$lang/strings_hf126.xml"
        val f = listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }
        return Regex("""<string name="md_reason_dsh_auto_only">([^<]*)</string>""").find(f.readText())!!.groupValues[1]
    }

    @Test
    fun frenchCopy() {
        val fr = msg("-fr")
        assertTrue(fr.contains("ne fonctionne que"))
        assertFalse(fr.contains("ne marche que"))
        assertTrue("non-breaking space before « : »", fr.contains("\u00A0:") || fr.contains("\u202F:"))
        assertFalse("plain space before « : »", fr.contains(" :"))
        assertTrue(fr.contains("«\u202FAuto\u202F»"))
    }

    @Test
    fun autoIsQuotedInEveryLanguage() {
        mapOf("" to "\\\"Auto\\\"", "-es" to "«Auto»", "-ar" to "«Auto»", "-ru" to "«Auto»", "-hi" to "“Auto”", "-zh" to "“Auto”").forEach { (lang, quoted) ->
            assertTrue("values$lang", msg(lang).contains(quoted))
        }
    }
}
