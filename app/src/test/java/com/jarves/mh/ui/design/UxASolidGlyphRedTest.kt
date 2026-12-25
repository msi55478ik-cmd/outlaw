package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DRFIX8 (DR-DRFIX6 M1): Material « Outlined » glyphs that still render solid or heavy beside the thin Lucide set (leaf,
 * gauge, bars, server, compass, bug, pencil, download/upload, refresh, globe, mic). On 4376118f (and 3f049946) Réglages,
 * Poste, Files, the model sheet, Git and OpenCode used them. Reads the shipped sources. RED there.
 * DRFIX10 (RV-DRFIX8 SHOULD 6): the ban covers every Material family (Default/Filled/Rounded/Sharp/TwoTone/AutoMirrored),
 * not only Outlined, so `Icons.Default.Refresh` cannot slip through.
 */
class UxASolidGlyphRedTest {
    @Test fun noOutlinedGlyphThatRendersSolid() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val banned = Regex("""Icons\.(?:AutoMirrored\.)?(?:Outlined|Default|Filled|Rounded|Sharp|TwoTone)\.(Refresh|Eco|NetworkCheck|BarChart|Storage|TravelExplore|BugReport|Edit|Download|Upload|Web|Language|Mic\w*)\b""")
        val offenders = root.walkTopDown().filter { it.extension == "kt" }
            .flatMap { f -> banned.findAll(f.readText()).map { f.name + ":" + it.groupValues[1] } }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}
