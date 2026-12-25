package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Design critic B1 R3 S2 + S4: the Approbations list sits over rules from several projects, so its header says « Toujours
 * autorisé », not « pour ce projet »; a family reads « tout npm », not « npm (projet) » (a package named « projet »?); the
 * agent's Modifier page is titled « Modifier », not « Réglages » next to the app's own Réglages.
 */
class ApprWordsB1R6Test {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private fun str(dir: String, key: String): String = File(res, dir).listFiles { f -> f.name.endsWith(".xml") }!!.firstNotNullOf { f ->
        Regex("""<string name="$key"[^>]*>([^<]*)</string>""").find(f.readText())?.groupValues?.get(1)
    }

    @Test fun headerFamilyAndModifierTitle() {
        // B4.4 C: a grant lasts 7 days now, and the header says so.
        assertEquals("Autorisé 7\\u00A0jours", str("values-fr", "appr_always_section"))
        assertEquals("tout %1\$s", str("values-fr", "appr_family_project"))
        assertEquals("Modifier", str("values-fr", "ab2_settings_title"))
        for (d in listOf("values", "values-ar", "values-es", "values-fr", "values-hi", "values-ru", "values-zh")) {
            val fam = str(d, "appr_family_project")
            assertFalse("$d: the family has no bracketed project: $fam", fam.contains("(") || fam.contains("（"))
        }
    }
}
