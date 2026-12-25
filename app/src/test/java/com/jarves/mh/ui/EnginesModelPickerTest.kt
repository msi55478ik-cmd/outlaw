@file:Suppress("DEPRECATION")

package com.jarves.mh.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** P2 (RV-P M2): Moteurs' « Modèle » rows open the one model picker (testTag model_picker), not a second chooser. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class EnginesModelPickerTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun agyModelRowOpensTheModelPicker() {
        compose.setContent { ScreenshotFrame(false) { EnginesUnderTest(readyState(false)) } }
        compose.onNodeWithTag("engine_model_row_agy").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("model_picker").assertExists()
    }

    @Test
    fun providerModelRowOpensTheModelPicker() {
        val state = readyState(false).copy(
            agentKind = AgentKind.CLAUDE_CODE,
            provider = ProviderProfile(ProviderKind.ANTHROPIC).copy(model = "claude-sonnet-4-5"),
            installedAgentVersions = mapOf(AgentKind.CLAUDE_CODE to "2.1.200"),
        )
        compose.setContent { ScreenshotFrame(false) { EnginesUnderTest(state, providerConfigured = { true }) } }
        compose.onNodeWithText("claude-sonnet-4-5").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("model_picker").assertExists()
    }
}
