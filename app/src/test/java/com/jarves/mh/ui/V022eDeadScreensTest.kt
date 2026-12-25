package com.jarves.mh.ui

import com.jarves.mh.R
import com.jarves.mh.runtime.ClaudeSignIn
import com.jarves.mh.ui.engines.claudeSignInWhyRes
import com.jarves.mh.ui.myagents.ToolboxRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 A3-9 (Guest's audit 3, « écrans morts »). */
class V022eDeadScreensTest {
    private fun src(p: String) = java.io.File("src/main/java/com/jarves/mh/$p").readText()

    @Test fun aRefusedCodeSaysWhyAndOffersRetryAndBack() {
        assertEquals(R.string.v022e_signin_why_refused, claudeSignInWhyRes(ClaudeSignIn.Reason.CODE_REFUSED))
        ClaudeSignIn.Reason.values().forEach { claudeSignInWhyRes(it) }
        val row = src("ui/engines/ClaudeSignInRow.kt")
        assertTrue(".testTag(CLAUDE_SIGNIN_RETRY_TAG)" in row)
        assertTrue(".testTag(CLAUDE_SIGNIN_BACK_TAG)" in row)
        assertTrue("onClaudeSignInDismiss = { com.jarves.mh.ui.ClaudeSignInHub.current?.cancel() }" in src("ui/engines/EnginesScreen.kt"))
    }

    @Test fun theVerifyCaptionNeverSaysNoneUnderASwitchThatIsOn() {
        val sheet = src("ui/ModelSheet.kt")
        assertFalse("R.string.chat_verify_none" in sheet)
        assertTrue("R.string.v022e_verify_needs_command" in sheet)
    }

    @Test fun theModeSentenceWrapsInsteadOfBeingCut() {
        val sheet = src("ui/ModelSheet.kt")
        val body = sheet.substringAfter("private fun ModeDescription(").substringBefore("\n}\n")
        assertFalse("maxLines = 1" in body)
    }

    @Test fun aToolIsNamedByWhatItDoesNotByItsPackage() {
        assertEquals("Rendre un SVG en PNG à la taille voulue", ToolboxRow.labelOf("`rsvg-convert` : rendre un SVG en PNG à la taille voulue."))
        assertEquals("Conversion vers et depuis WebP", ToolboxRow.labelOf("`cwebp` et `dwebp` : conversion vers et depuis WebP, avec ou sans perte."))
        assertEquals("Bibliothèque Python de couleur", ToolboxRow.labelOf("Bibliothèque Python de couleur : contraste WCAG"))
        assertTrue("R.string.v022e_not_installed" in src("ui/myagents/AgentBrainUi.kt"))
    }
}
