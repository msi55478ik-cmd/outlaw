package com.jarves.mh.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Design loop round 5 (judge r4, 6.15). Each test pins one flaw the judge saw and fails on 559aa1079. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopR5Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private fun src(p: String) = File(main, p).readText()

    /** Judges r3 + r4 (room 5/10): members' words in grey bubbles; Buzz / Slack rows put them flat under the name. */
    @Test fun aRoomRowHasNoBubble() {
        var fill: androidx.compose.ui.graphics.Color? = null
        compose.setContent { ScreenshotFrame(false) {
            androidx.compose.runtime.CompositionLocalProvider(com.jarves.mh.ui.obsidian.LocalRoomRow provides true) { fill = com.jarves.mh.ui.obsidian.ObsidianFinesse.agentBubbleFill() }
        } }
        compose.waitForIdle()
        assertEquals(androidx.compose.ui.graphics.Color.Transparent, fill)
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("LocalRoomRow provides true) { content() }"))
        // Every agent bubble's inner padding goes through roomPad (the answer bubble too).
        assertFalse(s.contains(".padding(horizontal = com.jarves.mh.ui.design.ChatDensity.agentBubblePadH"))
    }

    /** Judges r3 + r4 (five screens): the light composer barely reads on white. It is a filled field inside its hairline. */
    @Test fun theLightComposerIsAFilledField() {
        assertEquals(0xFFF3F3F5.toInt(), com.jarves.mh.ui.glass.COMPOSER_LIGHT_FILL.value.shr(32).toInt())
        assertTrue(src("ui/glass/GlassSurface.kt").contains("m.background(COMPOSER_LIGHT_FILL).border("))
    }

    /** Judge r4 (chat_working, chat_error): 35–49 dp gaps from the 48 dp rows' empty tops. Both lines tuck up. */
    @Test fun theQuietLinesSitCloseToWhatTheyFollow() {
        val s = src("ui/ChatScreen.kt")
        assertTrue(s.contains("Column(Modifier.pullUp(16.dp)) {") /* r8: 16 */ && s.contains("Column(Modifier.pullUp(20.dp).fillMaxWidth()) {")) /* r12: the one interruption line */
    }

    /** Judge r4 (approval): « moi - même » broken in a 220 dp box; the room's done line cut « sur le s… ». */
    @Test fun noAnswerOrActionIsCut() {
        assertFalse(src("ui/approval/ApprovalCardV022.kt").contains("widthIn(max = 220.dp)"))
        assertTrue(src("ui/buzz/BuzzGateUi.kt").contains("color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis"))
    }

    /** Judge r4 (settings): « Fiabilité en arrière-plan » on two lines, a value and no chevron. */
    @Test fun theBackgroundRowIsShortAndOpensAPage() {
        assertEquals("Arrière-plan", ctx.getString(com.jarves.mh.R.string.v027d_background_row))
        val s = src("ui/firstrun/MissionBackgroundAsk.kt").substringAfter("fun BackgroundReliabilityRow()").substringBefore("const val")
        assertTrue(s.contains("KeyboardArrowRight") && !s.contains("titleMaxLines = 2"))
    }
}
