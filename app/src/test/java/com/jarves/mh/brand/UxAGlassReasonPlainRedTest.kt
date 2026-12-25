package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * UXA A4 (UX_CHAT #6, glass part): Réglages › Apparence › « Effets de verre » showed « Réduits · Saccades mesurées »,
 * a technician's word. The reason now says why in plain French. Reads the shipped French string. RED on 3f049946.
 */
class UxAGlassReasonPlainRedTest {
    private fun res(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    @Test
    fun jankReasonIsPlainFrench() {
        val line = File(res(), "values-fr/strings_dslead.xml").readLines().single { it.contains("name=\"ds_glass_reason_jank\"") }
        assertEquals("Pour garder l\u2019appli fluide", line.substringAfter(">").substringBeforeLast("</string>"))
    }
}
