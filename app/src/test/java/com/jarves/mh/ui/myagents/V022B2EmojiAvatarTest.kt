package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentEmoji
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import androidx.compose.ui.unit.dp
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.2 B2 item 5 (Guest's screenshot): a full-colour emoji avatar, picked at creation and in « Modifier »; a
 * random tasteful one for a new agent; existing agents keep their look; the agent's colour stays an accent.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022B2EmojiAvatarTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun onlyRealEmojiAreAccepted() {
        AgentEmoji.CURATED.forEach { assertTrue(it, AgentEmoji.isEmoji(it)) }
        assertTrue(AgentEmoji.isEmoji("👩‍💻"))
        for (bad in listOf("A", "ab", "12", "Jules", "", " ", null)) assertFalse("$bad", AgentEmoji.isEmoji(bad))
        assertTrue(AgentEmoji.random(Random(7)) in AgentEmoji.CURATED)
    }

    @Test fun anEmojiLookWinsAndSurvivesTheEditorAndTheSettings() {
        val start = AgentLook.of(PersonalAgent(id = "a", name = "Jules", role = "r", mascot = AgentMascot.JULES.name))
        assertNull("an existing agent keeps its look", start.emoji)
        val picked = AvatarEdits.emoji(start, "🦊")
        assertEquals("🦊", decodeLook(encodeLook(picked)).emoji)
        val saved = PersonalAgent(id = "a", name = "Jules", role = "r", mascot = AgentMascot.JULES.name).withSettings("Jules", "", "r", picked, hidden = false)
        assertEquals("🦊", saved.emoji)
        assertEquals("🦊", AgentLook.of(saved).emoji)
        // Picking a mascot again leaves the emoji.
        assertNull(AvatarEdits.mascot(picked, AgentMascot.JULES).emoji)
    }

    @Test fun theAvatarDrawsTheEmoji() {
        compose.setContent { ScreenshotFrame(false) { AgentAvatar(PersonalAgent(id = "a", name = "Léa", role = "r", emoji = "🦉"), 52.dp) } }
        compose.onNodeWithTag(EMOJI_AVATAR_TAG).assertIsDisplayed()
    }
}
