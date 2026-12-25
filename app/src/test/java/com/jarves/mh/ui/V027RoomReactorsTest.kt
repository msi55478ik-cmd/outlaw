package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentGroup
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.BuzzRoom
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.ChatGroupUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.7 item 2 (Buzz reactions, WhatsApp's « who reacted »): in a room, a tap on a reaction pill lists each member who
 * reacted — its face, its name and its emoji. And agents can send real GIFs: the animated decoder ships in the app.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027RoomReactorsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val fizz = PersonalAgent("a", "Fizz", "Dev", mascot = AgentMascot.JULES.name)
    private val honey = PersonalAgent("b", "Honey", "Design")
    private val group = ChatGroupUi(AgentGroup("g", "Salon", listOf("a", "b")), listOf(fizz, honey))
    private val view = BuzzRoom.GroupView(emptySet(), mapOf("m" to listOf("a" to "👍", "b" to "😂")))

    @Test fun reactorsAreTheMembersWithTheirEmoji() {
        assertEquals(listOf(fizz to "👍", honey to "😂"), groupReactors(view, "m", group))
    }

    @Test fun aTapOnAPillShowsEachFace() {
        compose.setContent { ScreenshotFrame(false) { GroupReactionPills(groupReactionPills(view, "m"), "Fizz, Honey", reactors = groupReactors(view, "m", group)) } }
        compose.onAllNodes(hasTestTag(GROUP_REACTION_PILL_TAG))[0].performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodes(hasTestTag(GROUP_REACTOR_ROW_TAG + "a"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodes(hasTestTag(GROUP_REACTOR_ROW_TAG + "b"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun animatedGifDecoderShips() {
        assertTrue(runCatching { Class.forName("coil3.gif.AnimatedImageDecoder") }.isSuccess)
        val brief = java.io.File(listOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory }, "java/com/jarves/mh/outlaw/agents/AgentCards.kt").readText()
        assertTrue("the agent's brief tells it it may send a GIF", brief.contains("GIF"))
    }
}
