package com.jarves.mh.runtime

import com.jarves.mh.harness.AgyMode
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.4.3 (REL-043): « Valider » (AgyMode.REVIEW) and agy's launch flag tell the same truth. agy 1.3.5 `--help`:
 * `--mode … (accept-edits, auto, plan)`; no value asks per command, so REVIEW keeps accept-edits and the
 * description says edits are applied then kept/undone, and that commands are not asked here.
 */
class AgyModeTruthTest {
    private fun modeArg(command: List<String>): String? = command.indexOf("--mode").takeIf { it >= 0 }?.let { command[it + 1] }

    @Test fun reviewLaunchesAcceptEditsAndNothingElse() {
        val command = antigravityCommand("", "high", null, mode = AgyMode.REVIEW)
        assertEquals("accept-edits", modeArg(command))
        assertEquals(AGY_REVIEW_MODE_FLAG, modeArg(command))
        assertEquals(1, command.count { it == "--mode" })
        assertFalse("--dangerously-skip-permissions" in command)
    }

    @Test fun everyModeFlagIsOneAgy135Accepts() {
        assertEquals(setOf("accept-edits", "auto", "plan"), AGY_MODE_FLAG_VALUES)
        for (mode in AgyMode.entries) {
            val command = antigravityCommand("", "", null, mode = mode)
            modeArg(command)?.let { assertTrue("$mode -> $it", it in AGY_MODE_FLAG_VALUES) }
        }
        assertEquals("plan", modeArg(antigravityCommand("", "", null, mode = AgyMode.PLAN)))
        assertTrue("--dangerously-skip-permissions" in antigravityCommand("", "", null, mode = AgyMode.AUTO))
    }

    private val res: File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    private fun string(locale: String, file: String, name: String): String {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$locale/$file"))
        val nodes = doc.getElementsByTagName("string")
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.attributes.getNamedItem("name").nodeValue == name) return n.textContent.replace("\\'", "'").replace("\\\"", "\"")
        }
        error("$name missing in $locale/$file")
    }

    private val locales = listOf("values", "values-fr", "values-es", "values-ru", "values-zh", "values-ar", "values-hi")

    @Test fun reviewDescriptionSaysEditsAreAppliedAndCommandsAreNotAskedInEveryLanguage() {
        for (loc in locales) {
            val desc = string(loc, "strings_l03.xml", "l03_mode_review_desc_agy")
            // 2.2 copy cut: two facts, no sentence — edits applied, commands not asked.
            assertTrue("$loc has two parts: $desc", desc.split(" · ").size == 2)
            assertFalse("$loc no full stop: $desc", desc.endsWith("."))
        }
        assertEquals("Edits applied · commands not asked", string("values", "strings_l03.xml", "l03_mode_review_desc_agy"))
    }

    @Test fun frenchDescriptionIsHonestAndTypographic() {
        val nb = '\u00A0'
        val fr = string("values-fr", "strings_l03.xml", "l03_mode_review_desc_agy")
        assertEquals("Modifications appliquées · commandes non demandées", fr)
        assertFalse("never a space before ; : ? ! « » without a no-break", Regex(" [;:?!»]|« ").containsMatchIn(fr))
        assertFalse(nb in fr)
        // 0.5: the label is « Demander »; for agy (no ask mode until H0) the description stays 0.4.3's (REVIEW_A item 2).
        assertEquals("Demander", string("values-fr", "strings_l03.xml", "l03_mode_review"))
    }
}
