package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ActionKind
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.LocalChatAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

/**
 * OUTLAW 0.2.0 E1 + E3, rewritten in 0.2.3 for the 0.2.2 B card (one precise sentence, « Détails › », « Autoriser une
 * fois » / « Refuser »): the card says what will happen in plain words — never the tool's id —, the exact command stays
 * reachable, the two answers are equal 48 dp buttons, and « Je le fais moi-même » is a refusal. Same safety intent as 0.2.0.
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ApprovalCard020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = AgentMascot.JULES.name)
    private val bash = ToolRequest(sessionId = "s", toolName = "Bash", explanation = "Installer les dépendances", commandPreview = "npm install", risk = RiskLevel.REVIEW)

    private fun card(request: ToolRequest = bash, answers: MutableList<Boolean> = mutableListOf(), myself: (() -> Unit)? = {}) {
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalChatAgent provides jules) {
                    ApprovalCard(request, onApproval = { answers += it }, onMyself = myself)
                }
            }
        }
    }

    @Test fun aPlainSentenceNeverTheToolId_andTheCommandStaysReachable() {
        card()
        // Design loop r1: the agent's own words, as a question (« Installer les dépendances ? »), never the command first.
        compose.onNodeWithText("Installer les dépendances", substring = true).assertExists()
        assertEquals("the command waits under « Détails »", 0, compose.onAllNodes(hasText("npm install", substring = true)).fetchSemanticsNodes().size)
        assertEquals("the raw tool id is never shown", 0, compose.onAllNodes(hasText("Bash", substring = true)).fetchSemanticsNodes().size)
        // The exact command is one tap away at most (« Détails › » opens the whole call).
        compose.onNodeWithTag(INLINE_APPROVAL_CHANGES_TAG, useUnmergedTree = true).performClick()
        assertTrue(compose.onAllNodes(hasText("npm install", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun twoEqualButtonsAndAllowIsOneTrue() {
        val answers = mutableListOf<Boolean>()
        card(answers = answers)
        val allow = compose.onNodeWithTag(INLINE_APPROVAL_ALLOW_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val deny = compose.onNodeWithTag(INLINE_APPROVAL_DENY_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val dp = compose.density.density
        assertTrue("equal widths ±1 dp", abs(allow.width - deny.width) <= dp)
        assertTrue("48 dp tall", allow.height >= 48 * dp - 0.5f && deny.height >= 48 * dp - 0.5f)
        compose.onNodeWithTag(INLINE_APPROVAL_ALLOW_TAG, useUnmergedTree = true).performClick()
        assertEquals(listOf(true), answers)
    }

    @Test fun iDoItMyselfIsARefusalAndNeverOnANetworkCard() {
        var myself = 0
        card(myself = { myself++ })
        compose.onNodeWithText("Je le fais moi-même").performClick()
        assertEquals(1, myself)
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        val handler = src.substringAfter("onMyself = if (readOnly) null else ({").substringBefore("}),")
        assertTrue("a refusal", handler.contains("onApproval(false)"))
        assertFalse("never an allow", handler.contains("onApproval(true)") || handler.contains("answerApproval(request, true)"))
        assertEquals(ActionKind.NETWORK, InlineApproval.kindOf("WebFetch"))
        val card = src.substringAfter("internal fun ApprovalCard(").substringBefore("\n}\n")
        assertTrue(card.contains("val action = InlineApproval.kindOf(request.toolName)"))
        assertTrue("never on a network card", card.contains("action != com.jarves.mh.hooks.ActionKind.NETWORK"))
    }

    @Test fun networkCardNeverOffersAlwaysInAnyLocale() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val v020 = File(res, "$dir/strings_v020.xml").readText()
            assertFalse(dir, Regex("Toujours|7\u00A0jours|7 jours|Always|7 days").containsMatchIn(v020))
            assertFalse("$dir: no « Hooks » in the always-confirm text", File(res, "$dir/strings_05a.xml").readText().substringAfter("a_always_confirm_body").substringBefore("</string>").contains("Hooks"))
        }
    }
}
