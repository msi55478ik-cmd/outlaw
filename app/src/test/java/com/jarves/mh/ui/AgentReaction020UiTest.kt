package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.obsidian.AnimatedMedia
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 audit A3, screen half: the emoji sits on the person's bubble, the block never shows; GIFs may play. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class AgentReaction020UiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = AgentMascot.JULES.name)

    @Test fun theReactionIsOnTheBubbleAndTheBlockIsHidden() {
        val messages = listOf(
            ChatMessage(fromUser = true, text = "Tu peux trier mes mails ?"),
            ChatMessage(fromUser = false, text = "Avec plaisir, c’est trié.\n```outlaw-react\n\uD83D\uDC4D\n```"),
        )
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalChatAgent provides jules) {
                    Box(Modifier.fillMaxSize()) {
                        ChatTab(
                            state = ChatTabState(messages = messages, isRunning = false, agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "p", chatId = "c", harness = HarnessState(chatId = "c")),
                            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                            listState = rememberChatEndListState(messages.size),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(REACTION_BADGE_TAG, useUnmergedTree = true).assertContentDescriptionEquals("Jules a réagi \uD83D\uDC4D")
        assertEquals("no raw block", 0, compose.onAllNodesWithText("outlaw-react", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun gifAndWebpMayPlayAStillImageDoesNot() {
        assertTrue(AnimatedMedia.isAnimatable(File("chat.gif")))
        assertTrue(AnimatedMedia.isAnimatable(File("sticker.WEBP")))
        assertFalse(AnimatedMedia.isAnimatable(File("photo.png")))
        val notAnImage = File.createTempFile("broken", ".gif").apply { writeText("not a gif") }
        try { assertNull("a broken file falls back to the still path", AnimatedMedia.decode(notAnImage)) } finally { notAnImage.delete() }
    }
}
