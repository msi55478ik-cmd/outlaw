package com.jarves.mh.hooks

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.ui.DANGER_NOLOCK_ALLOW_TAG
import com.jarves.mh.ui.DANGER_NOLOCK_WORD_TAG
import com.jarves.mh.ui.DangerNoLockPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 item 6, root steer (Nov 7): with no screen lock, one tap on « Autoriser » is too weak for a risky step. The person
 * types the confirm word (« CONFIRMER » in French) before « Autoriser » can be pressed; anything else keeps it off.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025DangerNoLockTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun theWordMustBeTyped() {
        assertTrue(DangerousApproval.typedConfirms("CONFIRMER", "CONFIRMER"))
        assertTrue("case and spaces do not matter", DangerousApproval.typedConfirms("  confirmer ", "CONFIRMER"))
        assertFalse(DangerousApproval.typedConfirms("", "CONFIRMER"))
        assertFalse(DangerousApproval.typedConfirms("CONFIRME", "CONFIRMER"))
        assertFalse(DangerousApproval.typedConfirms("oui", "CONFIRMER"))
        assertFalse("no word, never confirmed", DangerousApproval.typedConfirms("", ""))
    }

    @Test fun allowStaysOffUntilTheWord() {
        var allowed = 0
        val r = ToolRequest(approvalId = "a1", sessionId = "s", toolName = "Bash", explanation = "x", commandPreview = "rm -rf build/", risk = RiskLevel.HIGH)
        compose.setContent { DangerNoLockPanel(r, onAllow = { allowed++ }, onDismiss = {}) }
        val allow = compose.onNode(hasTestTag(DANGER_NOLOCK_ALLOW_TAG), useUnmergedTree = true)
        allow.assertIsNotEnabled()
        compose.onNode(hasTestTag(DANGER_NOLOCK_WORD_TAG), useUnmergedTree = true).performTextInput("oui")
        allow.assertIsNotEnabled()
        compose.onNode(hasTestTag(DANGER_NOLOCK_WORD_TAG), useUnmergedTree = true).performTextInput(" confirmer")
        allow.assertIsNotEnabled()
        compose.onNode(hasTestTag(DANGER_NOLOCK_WORD_TAG), useUnmergedTree = true).performTextClearance()
        compose.onNode(hasTestTag(DANGER_NOLOCK_WORD_TAG), useUnmergedTree = true).performTextInput("confirmer")
        allow.assertIsEnabled().performClick()
        assertEquals(1, allowed)
    }
}
