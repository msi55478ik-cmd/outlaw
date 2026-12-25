package com.jarves.mh.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.LocalChatAgent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.0 CO « Oui / Non / Voir le diff », rewritten in 0.2.3 for the 0.2.2 B card: on a file edit the changes fold
 * behind one quiet 48 dp « Détails › » (the file's name stays visible in the sentence); a command is always shown on the
 * card itself; the answers keep their words (« Autoriser une fois », « Refuser » = false).
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ApprovalDiffChip020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = AgentMascot.JULES.name)

    private fun card(request: ToolRequest, answers: MutableList<Boolean> = mutableListOf()) {
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalChatAgent provides jules) {
                    ApprovalCard(request, onApproval = { answers += it }, onMyself = {})
                }
            }
        }
    }

    private val edit = ToolRequest(
        sessionId = "s", toolName = "Edit", explanation = "Changer le titre", affectedPaths = listOf("src/App.kt"),
        commandPreview = "- titre = \"Vieux\"\n+ titre = \"Neuf\"", risk = RiskLevel.REVIEW,
    )

    @Test fun fileEditFoldsItsChangesBehindAQuietChip() {
        val answers = mutableListOf<Boolean>()
        card(edit, answers)
        compose.onNodeWithText("Modifier App.kt", substring = true).assertExists()
        compose.onNodeWithText("titre = \"Neuf\"", substring = true).assertDoesNotExist()
        compose.onNodeWithTag(INLINE_APPROVAL_CHANGES_TAG).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Détails", substring = true).performClick()
        compose.onNodeWithText("titre = \"Neuf\"", substring = true).assertExists()
        compose.onNodeWithText("src/App.kt", substring = true).assertExists()
        compose.onNodeWithText("Masquer").assertExists()
        compose.onNodeWithText("Autoriser une fois").assertExists()
        compose.onNodeWithText("Refuser").performClick()
        assertEquals(listOf(false), answers)
    }

    @Test fun aCommandIsAlwaysShownOnTheCardItself() {
        card(ToolRequest(sessionId = "s", toolName = "Bash", explanation = "", commandPreview = "npm install", risk = RiskLevel.REVIEW))
        // No tap needed: the sentence carries the command (« Lancer npm install ? »).
        compose.onNodeWithText("npm install", substring = true).assertExists()
    }
}
