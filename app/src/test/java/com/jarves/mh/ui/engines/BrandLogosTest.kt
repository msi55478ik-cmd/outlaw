package com.jarves.mh.ui.engines

import com.jarves.mh.outlaw.provider.ProviderId
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LOGOS-1: every engine and key provider the app lists maps to an official logo or to an explicitly decided letter
 * badge, every logo resource ships, raster marks stay small, and every mark has its entry in THIRD_PARTY_NOTICES.
 */
class BrandLogosTest {
    private fun file(rel: String): File =
        listOf(File(rel), File("app/$rel")).firstOrNull { it.exists() } ?: error("missing $rel")

    private val notices by lazy { file("src/main/assets/licenses/THIRD_PARTY_NOTICES.txt").readText() }

    @Test
    fun everyEngineAndProviderHasALogoOrADecidedLetterBadge() {
        val marks = EngineId.entries.map { it.logo() } + ProviderId.entries.map { it.logo() }
        marks.forEach { mark ->
            if (mark.treatment == LogoTreatment.LETTER) {
                assertTrue("$mark is a letter badge without a decision", mark in BrandLogo.LETTER_BADGE_DECISIONS)
            } else {
                assertNotNull("$mark has no light logo", mark.light)
                assertNotNull("$mark has no dark logo", mark.dark)
            }
        }
        // Every decided letter badge really is one (no stale decision hides a missing mark).
        BrandLogo.LETTER_BADGE_DECISIONS.forEach { assertEquals(LogoTreatment.LETTER, it.treatment) }
        assertEquals("Outlaw shows its own mark", BrandLogo.OUTLAW, EngineId.OUTLAW.logo())
    }

    @Test
    fun everyLogoHasItsNoticesEntry() {
        BrandLogo.entries.filter { it.treatment != LogoTreatment.LETTER }.forEach { mark ->
            assertTrue("THIRD_PARTY_NOTICES lacks « Logo: ${mark.noticeKey} »", notices.contains("Logo: ${mark.noticeKey}\n"))
        }
        assertTrue(notices.contains("nominative use"))
        assertTrue(notices.contains("no endorsement"))
    }

    @Test
    fun everyLogoFileIsNamedInTheNoticesAndRastersStaySmall() {
        val res = file("src/main/res")
        val logos = res.listFiles()!!.filter { it.name.startsWith("drawable") }
            .flatMap { d -> d.listFiles()!!.filter { it.name.startsWith("logo_") } }
        assertTrue("no logo resources found", logos.size >= 10)
        logos.forEach { f ->
            assertTrue("${f.name} is not named in THIRD_PARTY_NOTICES", notices.contains(f.name))
            if (f.extension == "png") assertTrue("${f.name} is ${f.length()} bytes (> 20 KB)", f.length() <= 20 * 1024)
        }
    }

    /** DR-ENGM MUST-2 / LOGOS2-e: the experimental rows show their official marks, not letter badges (ENGM5-b). */
    @Test
    fun experimentalEngineRowsShowTheirOfficialMarks() {
        assertEquals(BrandLogo.MAUSBOT, ExperimentalEngineMarks.mausBot)
        assertEquals(BrandLogo.OPENBOT, ExperimentalEngineMarks.openBot)
        listOf(ExperimentalEngineMarks.mausBot, ExperimentalEngineMarks.openBot).forEach { mark ->
            assertTrue("$mark must not be a letter badge", mark.treatment != LogoTreatment.LETTER)
            assertTrue("$mark must not be in the letter decisions", mark !in BrandLogo.LETTER_BADGE_DECISIONS)
            assertNotNull("$mark has no light logo", mark.light)
            assertNotNull("$mark has no dark logo", mark.dark)
            assertTrue("THIRD_PARTY_NOTICES lacks « Logo: ${mark.noticeKey} »", notices.contains("Logo: ${mark.noticeKey}\n"))
        }
        assertTrue(notices.contains("logo_mausbot.png"))
        assertTrue(notices.contains("logo_openbot.png"))
    }

    /** ENGM6-d (DR-ENGM2 SHOULD-2): the black-tiled MausBot mark gets the dark-mode hairline; only own-tile marks can. */
    @Test
    fun theBlackTiledMausBotMarkHasADarkModeEdge() {
        assertTrue("MausBot's black tile needs its dark-mode edge", BrandLogo.MAUSBOT.darkTileEdge)
        BrandLogo.entries.filter { it.darkTileEdge }.forEach {
            assertEquals("$it: the edge is for marks with their own tile", LogoTreatment.OWN_TILE, it.treatment)
        }
    }
}
