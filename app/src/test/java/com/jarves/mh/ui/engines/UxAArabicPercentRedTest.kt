package com.jarves.mh.ui.engines

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX8 (DR-DRFIX6 M3): in Arabic the U+00B7 middle dot beside Arabic-Indic digits reads as « ٠ » — the install caption
 * « جارٍ التثبيت · ٤٢ % » read « ٤٢٠ % ». Reads the shipped Arabic resources. RED on 3f049946 and 4376118f.
 */
class UxAArabicPercentRedTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    @Test fun theInstallCaptionUsesTheArabicPercentSign() {
        val line = res.resolve("values-ar/strings_engm.xml").readLines().first { "name=\"engm_installing\"" in it }
        assertTrue(line, "%1\$d٪" in line && "·" !in line)
    }

    @Test fun noMiddleDotTouchesAnArabicNumber() {
        val num = """%\d+\$(?:\.\d+)?[df]"""
        val touching = Regex("""($num(\s*%%)?(\s|&#160;)*·)|(·(\s|&#160;)*(≈\s*)?$num)""")
        val offenders = res.resolve("values-ar").listFiles()!!.filter { it.extension == "xml" }.sortedBy { it.name }
            .flatMap { f -> f.readLines().filter { touching.containsMatchIn(it) }.map { f.name + ": " + it.trim().take(80) } }
        assertEquals(emptyList<String>(), offenders)
    }
}
