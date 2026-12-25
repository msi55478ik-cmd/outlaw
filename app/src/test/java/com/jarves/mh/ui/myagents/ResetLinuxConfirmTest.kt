package com.jarves.mh.ui.myagents

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.LinuxResetPhase
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Critic F4 S5/S10: « Réinitialiser Linux » checks what runs BEFORE its confirmation (busy: no dialog, the reason shows
 * as a toast from the controller), and nothing is erased until « Réinitialiser » is tapped in the dialog.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ResetLinuxConfirmTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun busyOpensNoConfirmation() {
        var resets = 0
        var asked = 0
        compose.setContent { ScreenshotFrame(dark = false) { ResetLinux(LinuxResetPhase.Idle, { resets++ }, {}, busy = false, canReset = { asked++; false }) } }
        compose.onNodeWithTag(AGENT_COMPUTER_RESET_TAG).performClick()
        compose.waitForIdle()
        assertEquals(1, asked)
        compose.onNodeWithTag(AGENT_COMPUTER_RESET_CONFIRM_TAG).assertDoesNotExist()
        assertEquals(0, resets)
    }

    @Test fun nothingIsErasedBeforeTheDialogsReset() {
        var resets = 0
        compose.setContent { ScreenshotFrame(dark = false) { ResetLinux(LinuxResetPhase.Idle, { resets++ }, {}, busy = false, canReset = { true }) } }
        compose.onNodeWithTag(AGENT_COMPUTER_RESET_TAG).performClick()
        compose.waitForIdle()
        assertEquals("the row only asks", 0, resets)
        compose.onNodeWithTag(AGENT_COMPUTER_RESET_CONFIRM_TAG).performClick()
        compose.waitForIdle()
        assertEquals(1, resets)
    }

    @Test fun aFailureShowsItsReason() {
        val msg = "Linux n’a pas été réinitialisé (le dossier Linux est un lien). Rien n’a été effacé."
        compose.setContent { ScreenshotFrame(dark = false) { ResetLinux(LinuxResetPhase.Failed(msg), {}, {}, busy = false, canReset = { true }) } }
        compose.onNodeWithText(msg).assertExists()
    }

    /** Critic F4 S5: every reason has its words in the 7 languages, and the card's line has a place for it. */
    @Test fun everyReasonIsSaidInEveryLanguage() {
        val res = listOf(java.io.File("src/main/res"), java.io.File("app/src/main/res")).first { it.isDirectory }
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = java.io.File(res, "$dir/strings_f4.xml").readText()
            for (k in listOf("f4_lx_why_link", "f4_lx_why_unreadable", "f4_lx_why_overlap", "f4_lx_why_move", "f4_lx_why_outside", "f4_lx_why_running")) {
                org.junit.Assert.assertTrue("$dir: $k", "name=\"$k\"" in xml)
            }
            val refused = Regex("<string name=\"f4_lx_reset_refused\">([^<]*)<").find(xml)!!.groupValues[1]
            org.junit.Assert.assertTrue("$dir: $refused", "%1\$s" in refused)
            val partial = Regex("<string name=\"f4_lx_reset_partial\">([^<]*)<").find(xml)!!.groupValues[1]
            // Arabic takes its own percent sign ٪ (UxAArabicDotScanRedTest.arabicPercentIsTheArabicSign); every other locale %%.
            val pct = if (dir == "values-ar") "٪" else "%%"
            org.junit.Assert.assertTrue("$dir: $partial (a share, not raw counts)", "%1\$d" in partial && pct in partial && "%2\$d" !in partial)
            if (dir == "values-ar") org.junit.Assert.assertTrue("$dir: $partial (no Latin %)", "%%" !in partial)
        }
        com.jarves.mh.runtime.LinuxReset.Why.entries.forEach { com.jarves.mh.ui.resetWhy(it) }
    }

    /** Critic F4 R3 N-6: a held quiet window (a Godot start) counts as busy before the confirmation. */
    @Test fun aHeldQuietWindowCountsAsBusy() {
        val src = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
        val ctl = java.io.File(src, "com/jarves/mh/ui/LinuxBaseController.kt").readText()
        val body = ctl.substring(ctl.indexOf("fun canReset()")).substringBefore("return true")
        org.junit.Assert.assertTrue("GuestQuiet.isHeld() is part of canReset's busy test", "GuestQuiet.isHeld()" in body)
    }
}
