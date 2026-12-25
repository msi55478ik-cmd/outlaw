package com.jarves.mh.ui.firstrun

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F4 (audit B #26 P0, #27; steer 3): the first run must not promise a Claude sign-in « juste après l’installation
 * d’Ubuntu ». Since F8 the sign-in is « Se connecter » in Moteurs, and the first run says nothing about Claude's token.
 */
class ClaudeSignInHonestTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val locales = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")

    private fun string(dir: String, file: String, name: String): String {
        val xml = File(res, "$dir/$file").readText()
        return Regex("<string name=\"$name\">([^<]*)</string>").find(xml)?.groupValues?.get(1) ?: error("$name missing in $dir/$file")
    }

    /**
     * v23-int (root decision 3b): F8 signs Claude in on the phone (« Se connecter » in Moteurs), so F4's first-run line
     * saying a Claude token is made « sur un ordinateur » goes in all 7 locales, with no replacement.
     */
    @Test fun theFirstRunHasNoClaudeTokenLine() {
        for (l in locales) {
            val xml = File(res, "$l/strings_onb3.xml").readText()
            assertFalse("$l still has onb3_ai_account_sub", "name=\"onb3_ai_account_sub\"" in xml)
            assertFalse("$l: a first-run line still talks about setup-token", "setup-token" in xml)
        }
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val users = src.walkTopDown().filter { it.isFile && it.extension == "kt" }.filter { "onb3_ai_account_sub" in it.readText() }.toList()
        assertTrue("still drawn by $users", users.isEmpty())
    }

    /** v23-int: F8 (NIT-7) dropped the unused token hint; it must not come back in any locale (a helper sentence). */
    @Test fun theTokenHintIsGone() {
        for (l in locales) {
            assertFalse("$l still has st_claude_setup_token_hint", "name=\"st_claude_setup_token_hint\"" in File(res, "$l/strings_settings.xml").readText())
        }
    }
}
