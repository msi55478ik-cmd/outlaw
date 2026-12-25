package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.BuzzRoom
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.4 (GAPS C2, Buzz channel-thread.png): in a group chat the members' reactions are Buzz's pills UNDER the message,
 * one pill per emoji with its count (« 👍 2 », « 😂 1 »), not emoji stacked on the bubble's corner.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V024ReactionPillsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val view = BuzzRoom.GroupView(emptySet(), mapOf("m" to listOf("a" to "👍", "b" to "😂", "c" to "👍")))

    @Test fun reactionsGroupByEmojiWithCountsInFirstSeenOrder() {
        assertEquals(listOf("👍" to 2, "😂" to 1), groupReactionPills(view, "m"))
        assertEquals(emptyList<Pair<String, Int>>(), groupReactionPills(view, "other"))
    }

    @Test fun onePillPerEmojiEachNamingItsCount() {
        compose.setContent { ScreenshotFrame(false) { GroupReactionPills(groupReactionPills(view, "m"), "Fizz, Honey, Opal") } }
        assertEquals(2, compose.onAllNodes(hasTestTag(GROUP_REACTION_PILL_TAG)).fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithContentDescription("👍 2", substring = true).fetchSemanticsNodes().size)
    }
}
