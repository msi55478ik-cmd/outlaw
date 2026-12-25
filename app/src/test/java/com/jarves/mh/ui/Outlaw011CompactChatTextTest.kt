package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.LocalChatAgent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Outlaw 0.1.1 (Guest's phone test, 31 Oct, « Regarde les écritures de l'agent, ça prend trop de place, regarde par
 * exemple WhatsApp »): an agent's chat is as dense as WhatsApp — body text 15 sp on a 20 sp line, headings at most 2 sp
 * above it, a bubble that uses almost the whole width (≥ 85 % of the screen) with ~10–12 dp inside, the person's bubble
 * in the same 15 sp. RED on e421e443 (17 sp text, 16 dp padding, an 80 % bubble inside 16 dp gutters).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Outlaw011CompactChatTextTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val para = "Le paiement Wave est déjà branché et la page panier affiche le total avec la livraison. Il reste à brancher Orange Money."
    private val head = "Ce qui reste"
    private val user = "Ajoute aussi Orange Money sur la page panier"
    private val stitch = PersonalAgent(id = "s1", name = "Stitch", role = "Design")

    private fun show() {
        val answer = "## $head\n\n$para\n\n- Le bouton payer\n- Le reçu"
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalChatAgent provides stitch) {
                    WorkspaceScreen(state = workspaceState().withChat { copy(messages = listOf(ChatMessage(fromUser = true, text = user), ChatMessage(fromUser = false, text = answer))) })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val node = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().first()
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.first()
    }

    private fun size(text: String): TextUnit = layoutOf(text).layoutInput.style.fontSize
    private fun line(text: String): TextUnit = layoutOf(text).layoutInput.style.lineHeight

    @Test fun bodyTextIsWhatsAppSized() {
        show()
        assertEquals("agent body text", 15f, size(para).value, 0.01f)
        assertTrue("agent body line height ≤ 20 sp (was ${line(para)})", line(para).value <= 20.01f)
        assertEquals("the person's bubble text", 15f, size(user).value, 0.01f)
        assertTrue("a heading is at most 2 sp above the body (was ${size(head)})", size(head).value <= 17.01f)
        assertEquals("a list item reads like the body", 15f, size("Le bouton payer").value, 0.01f)
    }

    @Test fun theAgentBubbleUsesAlmostTheWholeWidthWithATightInset() {
        show()
        val density = compose.activity.resources.displayMetrics.density
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
        val bubble = compose.onAllNodes(hasTestTag(AGENT_ANSWER_TAG), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        assertTrue("the bubble takes ≥ 85 % of the screen (was ${bubble.width / screen})", bubble.width / screen >= 0.85f)
        val text = compose.onAllNodes(hasText(para, substring = true), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        val inset = (text.left - bubble.left) / density
        // 0.2.0 F1 (PLAN_BUILD lot F, Fil020BubbleTest): the agent bubble is 10 × 14 dp now — the text sits 14 dp inside.
        assertTrue("the text sits 14 dp inside the bubble (was $inset dp)", inset in 13.5f..14.5f)
        val outer = bubble.left / density
        assertTrue("the bubble keeps an 8–12 dp side margin (was $outer dp)", outer in 7.5f..12.5f)
    }
}
