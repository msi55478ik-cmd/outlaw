package com.jarves.mh.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Design loop round 9 (judges r8 + r8b, blind r8). Each test pins one flaw the judges saw and fails on 0b83f2642. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h806dp-xhdpi")
class V027DesignLoopR9Test {
    private val main = File("src/main").let { if (it.exists()) it else File("app/src/main") }
    private val test = File("src/test").let { if (it.exists()) it else File("app/src/test") }
    private fun src(p: String) = File(main, "java/com/jarves/mh/ui/$p").readText()

    /** Judge r8b + blind r8 (« dead empty space »): a short chat left 250–540 dp of white above the composer. The thread stands on the composer (Claude, ChatGPT). */
    @Test fun aShortThreadStandsOnTheComposer() {
        assertTrue(src("ChatScreen.kt").contains("verticalArrangement = Arrangement.spacedBy(if (listAgent) com.jarves.mh.ui.obsidian.ObsidianFinesse.agentGroupGap else Space.s4, Alignment.Bottom),"))
    }

    /** Judges r8 + r8b: « Je le fais moi-même » read as a line of text. A tonal 48 dp pill (#EDEDF0 light). */
    @Test fun doingItMyselfIsATonalButton() {
        val s = src("approval/ApprovalCardV022.kt")
        assertTrue(s.contains("modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tags.extra),")) // r12 (Tab root): a text button under the row
    }

    /** Judge r8: the chosen model wore a radio, a check and a grey inset: three signals. The radio and the inset stay. */
    @Test fun theChosenModelHasOneSignal() {
        assertTrue(!src("myagents/AgentModelPicker.kt").contains("OutlawIcons.Check, null"))
    }

    /** Judge r8b: the viewer never showed « 1 sur N »: its fixture held one image. Three images of one message. */
    @Test fun theViewerFixtureHoldsSeveralImages() {
        assertTrue(File(test, "java/com/jarves/mh/ui/ChatGptShots.kt").readText().contains("V027_VIEWER_THREE"))
    }

    /** Judges r8 + r8b: four header shapes. Agents and Réglages take the chats' round ‹. */
    @Test fun oneHeaderShape() {
        assertTrue(src("myagents/MyAgentsScreen.kt").contains("com.jarves.mh.ui.engines.RoundBackButton(stringResource(R.string.v2_agents_back)"))
        assertTrue(src("SettingsScreen.kt").contains("com.jarves.mh.ui.engines.RoundBackButton(stringResource(R.string.d6_back)"))
    }

    /** Judges r7b + r8b: 204 dp of white between the welcome's promises and « Commencer ». The promises become a card on the page and the block sits low. */
    @Test fun theWelcomeHasNoHole() {
        val s = src("firstrun/FirstRunV3Screens.kt")
        assertTrue(s.contains("testTag(ONB3_WELCOME_PROMISES_TAG)"))
        assertTrue(!s.contains("Spacer(Modifier.height(Space.s6 + 48.dp))"))
    }
}
