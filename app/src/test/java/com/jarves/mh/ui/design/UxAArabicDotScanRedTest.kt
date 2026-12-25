package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX10 (DR-DRFIX8 N1, RV-DRFIX8 SHOULD 5): in Arabic a U+00B7 middle dot beside a number reads as the Arabic zero
 * « ٠ » (« متصل · ٣ أدوات » read « ٣٠ »). DRFIX8 fixed three hand-picked %d/%f strings; this scans EVERY string and
 * plural item of every values-ar file: no « · » may touch (ignoring spaces, NBSP and bidi marks) a digit or a %d / %s /
 * %f placeholder (a %s is often a size, a speed or a version), a run of middle dots must not mask digits, a percent is
 * « ٪ », and the approvals summary is no longer built in Kotlin with « · » and Western digits. RED on 3f049946 and 8fdd995e.
 */
class UxAArabicDotScanRedTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val main = res.parentFile!!
    private val element = Regex("""<(string|item)\b[^>]*>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL)
    private val num = """(?:%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[dsfx]|[0-9\u0660-\u0669\u06F0-\u06F9])"""
    private val gap = """[\s\u00A0\u202F\u2009\u200E\u200F\u061C]*"""
    private val touching = Regex("$num$gap·|·$gap$num")

    private fun arabicTexts(): List<Pair<String, String>> =
        res.listFiles()!!.filter { it.name == "values-ar" || it.name.startsWith("values-ar-") }.flatMap { d ->
            d.listFiles()!!.filter { it.extension == "xml" }.sortedBy { it.name }.flatMap { f ->
                element.findAll(f.readText()).map { f.name to it.groupValues[2].replace("&#160;", "\u00A0").replace("\\u00a0", "\u00A0") }
            }
        }

    @Test fun noMiddleDotTouchesANumberInAnyArabicString() {
        val texts = arabicTexts()
        assertTrue("the scan must see the Arabic resources (${texts.size})", texts.size > 1000)
        val offenders = texts.filter { touching.containsMatchIn(it.second) }.map { "${it.first}: ${it.second.trim().take(70)}" }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun theMcpToolCountReadsThreeNotThirty() {
        val d04 = res.resolve("values-ar/strings_d04.xml").readText()
        val plural = Regex("""<plurals name="d6_mcp_status_connected_tools">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).find(d04)!!.groupValues[1]
        assertTrue(plural, "·" !in plural && "— %d" in plural)
    }

    @Test fun arabicPercentIsTheArabicSign() {
        val offenders = arabicTexts().filter { Regex("""%%|$num$gap%(?![\d$])""").containsMatchIn(it.second) }.map { it.first + ": " + it.second.take(70) }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun theApprovalsRowCarriesNoKotlinJoinedSummary() {
        // beta-4 F1 (critic F1 M1, root decision): the row's « Demander · 2 · Plan · 1 » summary named the removed A2
        // modes, so it is gone (Guest: no subtitles); no summary may come back as a Kotlin-joined string either.
        listOf("ui/settings/SettingsSections.kt", "ui/SettingsScreen.kt").forEach { f ->
            val src = main.resolve("java/com/jarves/mh/$f").readText()
            assertTrue(f, "approvalsSummary" !in src && "\" · \"" !in src.substringAfter("s4_approvals_row").take(400))
        }
    }
}
