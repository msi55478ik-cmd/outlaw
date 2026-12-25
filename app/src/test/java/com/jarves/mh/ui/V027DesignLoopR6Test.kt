package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Design loop round 6 (judge r5, 5.8). Each test pins one flaw the judge saw and fails on 67c0133de. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopR6Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private fun src(p: String) = File(main, p).readText()

    /** Judge r5 (global): the model pill's centre at 184 / 178 / 154 dp as the header's sides changed. It sits on the axis. */
    @Test fun theHeaderPillSitsOnTheScreensAxis() {
        compose.setContent { ScreenshotFrame(false) {
            com.jarves.mh.ui.obsidian.ObsidianHeader(projectName = "outlaw-web", branch = "main", onMenu = {}, onPill = {}, onNew = {}, modelLabel = "Gemini 3.8 Flash", onModel = {})
        } }
        compose.waitForIdle()
        val pill = nodes(com.jarves.mh.ui.obsidian.PROJECT_PILL_TAG).first().boundsInRoot
        val root = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.obsidian.HEADER_TAG), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
        val off = kotlin.math.abs((pill.left + pill.right) / 2 - (root.left + root.right) / 2)
        assertTrue("pill centre off the axis by $off px", off <= 4f)
    }

    /** Judges r3 + r5: two day separators (a grey pill in the main chat, the soft line in an agent's). One. */
    @Test fun oneDaySeparatorEverywhere() {
        assertTrue(src("ui/ChatTimeline.kt").contains("val soft = true"))
    }

    /** Judge r5 (room): its card stacked and lacked « Je le fais moi-même »; « Sensible » pushed the title to two lines. */
    @Test fun theRoomCardIsTheChatsCardWithItsThreeAnswers() {
        val gate = com.jarves.mh.outlaw.agents.BuzzGates.Gate("Envoyer le lien de la bêta aux 40 testeurs par mail", com.jarves.mh.outlaw.agents.BuzzGates.Kind.SEND)
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.buzz.GateCard(gate, null, onDecide = {}) } }
        compose.waitForIdle()
        assertEquals(1, nodes("approval_extra").size)
        val head = nodes(com.jarves.mh.ui.approval.APPROVAL_WAITING_TAG).first().boundsInRoot
        val sensitive = nodes("approval_sensitive").first().boundsInRoot
        assertTrue("« Sensible » in the head row", sensitive.top >= head.top - 1f && sensitive.bottom <= head.bottom + 1f)
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.indexOf("below?.invoke()") > s.indexOf("com.jarves.mh.ui.buzz.ThreadPill(threads, onOpen = onThread"))
    }

    /** Judge r5 (RTL) asked for marks around « +28 −1 »; marks blank the 150 % diff viewer (r3 LRI/PDI, r6 LRM). None. */
    @Test fun theCountsCarryNoBidiMarks() {
        val counts = src("ui/TurnChangesCard.kt").substringAfter("fun LineCounts(").substringBefore("\n}\n")
        assertTrue(!counts.contains("\\u200E") && !counts.contains("\\u2066"))
    }

    /** Judges r4 + r5 (agent chat): the status reaction hung off the START of the person's end-side bubble. */
    @Test fun theStatusReactionHangsUnderTheBubblesEnd() {
        assertTrue(src("ui/ChatScreen.kt").contains("Modifier.align(Alignment.BottomEnd), edgeX = (-8).dp)"))
    }

    /** Judge r5 (chat_error): « Ce que j'ai fait » over a cut turn. It says « Ce que j’ai commencé ». */
    @Test fun aCutTurnSaysWhatWasStarted() {
        assertEquals("Ce que j’ai commencé", ctx.getString(com.jarves.mh.R.string.v027d_what_i_started))
        assertTrue(src("ui/ChatScreen.kt").contains("if (stopped) R.string.v027d_what_i_started else R.string.v027_what_i_did"))
        // The turn's own folded line (the main chat's path) too.
        assertTrue(src("ui/v021/turn/TurnWork.kt").contains("if (stopped) R.string.v027d_what_i_started else R.string.v027_what_i_did"))
    }

    /** Judges r5 + r6b (global): margins of 10 / 11 / 14 / 16 dp on one screen. The thread takes the composer's 16. */
    @Test fun theThreadKeepsTheComposersMargin() {
        assertEquals(16f, com.jarves.mh.ui.design.ChatDensity.listGutter.value)
    }

    /** Judges r5 + r6b (RTL, verified on the full render): « 1− ». Each count is its own paragraph, sign first. */
    @Test fun eachCountIsItsOwnParagraph() {
        val counts = src("ui/TurnChangesCard.kt").substringAfter("fun LineCounts(").substringBefore("\n}\n")
        // r10 (judges r9 + r9b: still « 1- 28+ »): the sign and the digits are two Texts (SignedCount), R10Test.
        assertTrue(counts.contains("SignedCount(\"+\", additions") && counts.contains("SignedCount(\"\\u2212\", deletions") && !counts.contains("buildAnnotatedString"))
    }
}
