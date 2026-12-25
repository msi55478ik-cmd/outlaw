package com.jarves.mh.ui.engines

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F3 (r3, LOOKED at ar_light_gemini_engine_card): the key card's button read « Save the key » in Arabic.
 * strings_acp.xml (sign-in and key card of Cursor, Copilot, Hermes, OpenClaw, Gemini CLI) was English in ar, hi, ru and zh.
 * Every string but the brand names must be in the locale's own language.
 */
class F3AcpStringsTranslatedTest {
    private fun strings(f: File) = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        .findAll(f.readText()).associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun theAcpSignInAndKeyStringsAreTranslatedInEveryLocale() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val en = strings(File(res, "values/strings_acp.xml"))
        for (loc in listOf("fr", "es", "ar", "hi", "ru", "zh")) {
            val local = strings(File(res, "values-$loc/strings_acp.xml"))
            assertTrue("$loc has every key", local.keys.containsAll(en.keys))
            val english = en.filterKeys { !it.startsWith("agent_title_") }.filter { (k, v) -> local[k] == v }.keys
            assertTrue("$loc still English: $english", english.isEmpty())
        }
    }

    /** The same scan app-wide found three more English leftovers in es, hi, ru and zh. */
    @Test fun theApprovalsSectionAndHermesErrorsAreTranslated() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val keys = mapOf("strings.xml" to listOf("s4_approvals_section_modes"), "strings_hermes.xml" to listOf("hm_err_unsafe_path", "hm_err_missing_file"))
        for ((file, names) in keys) {
            val en = strings(File(res, "values/$file"))
            for (loc in listOf("fr", "es", "ar", "hi", "ru", "zh")) {
                val local = strings(File(res, "values-$loc/$file"))
                for (n in names) assertTrue("$loc $n still English: ${local[n]}", local[n] != null && local[n] != en[n])
            }
        }
    }
}
