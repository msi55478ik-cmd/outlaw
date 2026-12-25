package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.LocalChatAgent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.2.3 Hermes Bot Mode (#25): in an agent's chat the sheet shows Hermes' effort track and three mode tiles; the normal chat keeps its segments. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V023BotModeSheetTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val models = listOf("gemini-4-argon-low", "gemini-4-argon-medium", "gemini-4-argon-high")
    private val state = ModelSheetState(models, "gemini-4-argon-medium", "medium", AgyMode.REVIEW, loading = false, error = null)

    @Test fun anAgentChatGetsTheTrackAndTheTiles() {
        val modes = mutableListOf<AgyMode>()
        val efforts = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalChatAgent provides PersonalAgent(id = "a", name = "Scout", role = "")) {
                    ModelSheetContent(state, onSelectModel = {}, onSelectEffort = { efforts += it }, onSetMode = { modes += it }, onRefresh = {})
                }
            }
        }
        compose.onNodeWithTag(BOT_EFFORT_SLIDER_TAG).assertExists()
        compose.onNodeWithTag("agy_effort_high").performClick()
        assertEquals(listOf("high"), efforts)
        compose.onNodeWithTag(BOT_MODE_TILE_TAG + "AUTO").performClick()
        assertEquals(listOf(AgyMode.AUTO), modes)
        compose.onNodeWithTag("agy_mode_AUTO").assertDoesNotExist()
    }

    @Test fun theNormalChatKeepsItsSegments() {
        compose.setContent { ScreenshotFrame(false) { ModelSheetContent(state, onSelectModel = {}, onSelectEffort = {}, onSetMode = {}, onRefresh = {}) } }
        compose.onNodeWithTag(BOT_EFFORT_SLIDER_TAG).assertDoesNotExist()
        compose.onNodeWithTag("agy_mode_AUTO").assertExists()
    }
}
