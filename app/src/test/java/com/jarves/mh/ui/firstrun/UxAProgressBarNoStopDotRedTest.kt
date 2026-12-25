package com.jarves.mh.ui.firstrun

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX2 (DR-UXA MUST 11, DS-T E6): on 3f049946 the first-run download bar was Material 3's LinearProgressIndicator
 * (amber end stop dot on a brown track) with only « 88 Mo sur 212 Mo » under it. Reads the shipped FirstRunScreens.kt.
 * RED on 3f049946.
 */
class UxAProgressBarNoStopDotRedTest {
    private fun src(): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/jarves/mh/ui/firstrun/FirstRunScreens.kt").readText()

    @Test fun downloadUsesTheOutlawBar() {
        val s = src()
        assertTrue("OutlawProgressBar(fraction, fill = fill)" in s)
        assertFalse("LinearProgressIndicator(progress =" in s)
    }
}
