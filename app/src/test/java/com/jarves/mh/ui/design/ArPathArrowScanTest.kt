package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta-4 F1 (critic B1 R5 S-R5-1): one path arrow in Arabic, drawn the same way by every renderer.
 *
 * « › » and « ‹ » are Bidi_Mirrored: whether a phone's text stack mirrors them inside an Arabic sentence is renderer
 * business (the Robolectric render drew « › » as stored, pointing back at the first step), so the ar strings disagreed
 * with each other. « ← » (U+2190) is not mirrored: it points left, the reading direction, everywhere. Each arrow is
 * flanked by RLM (U+200F) so the steps around it lay out right to left even when they are Latin (« github.com ←
 * Settings »), and a string whose first strong letter would be Latin starts with RLM so its paragraph is RTL.
 */
class ArPathArrowScanTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val rlm = '\u200F'
    private val arabic = Regex("[\\u0600-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF]")

    /** Every <string> and <item> value in values-ar, with its file and name (comments are not values). */
    private fun values(): List<Triple<String, String, String>> =
        res.resolve("values-ar").listFiles { f -> f.name.endsWith(".xml") }!!.sortedBy { it.name }.flatMap { f ->
            val text = f.readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
            Regex("<(string|item)\\b([^>]*)>([\\s\\S]*?)</\\1>").findAll(text).map { m ->
                Triple(f.name, Regex("name=\"([^\"]+)\"").find(m.groupValues[2])?.groupValues?.get(1) ?: "item", m.groupValues[3])
            }.toList()
        }

    private fun firstStrongIsRtl(v: String): Boolean {
        val bare = v.replace(Regex("%(\\d+\\$)?[sdf]"), "").replace(Regex("<[^>]+>"), "")
        for (ch in bare) {
            if (ch == rlm || arabic.matches(ch.toString())) return true
            if (ch.isLetter()) return false
        }
        return true
    }

    @Test fun noMirroredChevronInAnArabicString() {
        val bad = values().filter { (_, _, v) -> v.contains('›') || v.contains('‹') }.map { "${it.first}:${it.second}" }
        assertEquals("« › » / « ‹ » in values-ar (use « ‏←‏ »): $bad", emptyList<String>(), bad)
    }

    @Test fun everyArrowIsTheIsolatedLeftArrow() {
        val bad = values().filter { (_, _, v) ->
            v.indices.any { i -> v[i] == '←' && (i == 0 || v[i - 1] != rlm || i == v.lastIndex || v[i + 1] != rlm) }
        }.map { "${it.first}:${it.second}" }
        assertEquals("« ← » without RLM on both sides: $bad", emptyList<String>(), bad)
    }

    @Test fun aStepAndItsArrowWrapTogether() {
        // beta-4 F1 (critic F1 S4a): the arrow sat alone at a line's end (« …الوكلاء ‏←‏ » / « المؤرشفة. »); no-break
        // spaces (U+00A0) around « ‏←‏ » keep it with the step before and the step after.
        val bad = values().filter { (_, _, v) -> v.contains('←') && v.replace("\u00A0\u200F←\u200F\u00A0", "").contains('←') }
            .map { "${it.first}:${it.second}" }
        assertEquals("« ‏←‏ » without no-break spaces around it: $bad", emptyList<String>(), bad)
    }

    @Test fun aStringWithAnArrowReadsRightToLeft() {
        val bad = values().filter { (_, _, v) -> v.contains('←') && !firstStrongIsRtl(v) }.map { "${it.first}:${it.second}" }
        assertEquals("an ar path whose paragraph would be LTR (start it with RLM): $bad", emptyList<String>(), bad)
    }

    @Test fun noRightArrowInsideArabicText() {
        val bad = values().filter { (_, _, v) -> v.contains('→') && arabic.containsMatchIn(v) }.map { "${it.first}:${it.second}" }
        assertEquals("« → » points backwards in an Arabic sentence: $bad", emptyList<String>(), bad)
    }

    @Test fun theScanSeesThePaths() {
        // Not vacuous: the engine and connector paths, the Blender step and the delete body are paths. v23-int: F3's copy
        // cut removed the 12 Connecteurs help lines (cb2_help_*) that carried most of them; 16 remain after the merge.
        val arrows = values().count { it.third.contains('←') }
        assertTrue("only $arrows ar strings carry a path arrow", arrows >= 15)
    }
}
