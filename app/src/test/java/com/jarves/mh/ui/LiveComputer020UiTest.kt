package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.devtools.LiveComputer
import com.jarves.mh.outlaw.devtools.TakeOver
import com.jarves.mh.ui.chat.LIVE_CARD_OPEN_TAG
import com.jarves.mh.ui.chat.LIVE_CARD_STEP_TAG
import com.jarves.mh.ui.chat.LIVE_CARD_STOP_TAG
import com.jarves.mh.ui.chat.LIVE_CARD_TAG
import com.jarves.mh.ui.chat.LIVE_SCREEN_TAKE_TAG
import com.jarves.mh.ui.chat.LiveBrowserScreen
import com.jarves.mh.ui.myagents.LocalChatAgent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 lot H1–H3 on screen: the live computer card in an agent's chat, its ✕, the step line, the take-over. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class LiveComputer020UiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = AgentMascot.JULES.name)

    @After fun tidy() { LiveComputer.clear(); TakeOver.reset() }

    private fun chat(items: List<ActivityItem>, agent: PersonalAgent?, onStop: () -> Unit = {}) {
        val messages = listOf(ChatMessage(fromUser = true, text = "Trouve-moi un billet pour Lyon"))
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalChatAgent provides agent) {
                    Box(Modifier.fillMaxSize()) {
                        ChatTab(
                            state = ChatTabState(
                                messages = messages, isRunning = true, liveProcess = items, taskStartedAtMillis = System.currentTimeMillis() - 4_000,
                                agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "p", chatId = "c", harness = HarnessState(chatId = "c"),
                            ),
                            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, stop = onStop),
                            listState = rememberChatEndListState(messages.size),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun command(out: String) = ActivityItem(title = "Bash", detail = "curl -s https://api.example/prix", isComplete = false, isCommand = true, kind = ActivityKind.TOOL, tool = "Bash", output = out)

    @Test fun aRunningCommandShowsTheTerminalCardAndItsStopEndsTheTurnOnce() {
        var stops = 0
        chat(listOf(command("Paris → Lyon 29 €\nOPENAI_API_KEY=sk-proj-abcdefghijklmnopqrstuvwxyz123456")), jules) { stops++ }
        compose.onNodeWithTag(LIVE_CARD_TAG, useUnmergedTree = true).assertExists()
        assertEquals("the key never shows", 0, compose.onAllNodesWithText("abcdefghijklmnop", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("no « Ouvrir » without a full view to open", 0, compose.onAllNodesWithTag(LIVE_CARD_OPEN_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag(LIVE_CARD_STOP_TAG, useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, stops)
    }

    @Test fun theBrowserCardShowsTheHostAndThePresentTenseStep() {
        LiveComputer.browser(LiveComputer.Action.OPEN, "https://www.sncf-connect.com/billets?token=SECRET123", null)
        chat(listOf(ActivityItem(title = "browser", detail = "open", isComplete = false, kind = ActivityKind.TOOL, tool = "browser")), jules)
        compose.onNodeWithTag(LIVE_CARD_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("www.sncf-connect.com", useUnmergedTree = true).assertExists()
        assertEquals(0, compose.onAllNodesWithText("SECRET123", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag(LIVE_CARD_STEP_TAG, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Ouvre la page", useUnmergedTree = true).assertExists()
    }

    @Test fun theMainChatHasNoLiveCard() {
        chat(listOf(command("ok")), agent = null)
        assertEquals(0, compose.onAllNodesWithTag(LIVE_CARD_TAG, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun takeOverAndHandBack() {
        LiveComputer.browser(LiveComputer.Action.OPEN, "https://www.sncf-connect.com/", null)
        compose.setContent { ScreenshotFrame(false) { LiveBrowserScreen("Jules", onBack = {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("Jules a la main", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(LIVE_SCREEN_TAKE_TAG, useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertTrue(TakeOver.personHasControl.value)
        // 0.2.2 B3 (Hark vidéo 2): the person's control reads « C’est toi qui décides », with a ✓ « Rendre la main ».
        compose.onNodeWithText("C\u2019est toi qui décides", useUnmergedTree = true).assertExists()
        // The ✓ in the header and the hand in the floating bar both hand control back.
        assertEquals(2, compose.onAllNodesWithContentDescription("Rendre la main", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNodeWithTag(LIVE_SCREEN_TAKE_TAG, useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertFalse(TakeOver.personHasControl.value)
    }
}
