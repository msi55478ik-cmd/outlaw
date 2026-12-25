package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.voice.FakeMicPermission
import com.jarves.mh.ui.voice.FakeSpeechEngine
import com.jarves.mh.ui.voice.LocalMicPermission
import com.jarves.mh.ui.voice.LocalSpeechEngineFactory
import com.jarves.mh.ui.voice.MIC_TAG
import com.jarves.mh.ui.voice.SpeechEngineFactory
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UxA FA-1 (FEATURE_AUDIT #11), red-first on 3f049946 with the old API only: on a phone with no speech recogniser the
 * real chat composer's mic explains it AND offers « Installer » (the store page of Google's speech service). On
 * 3f049946 the hint was a dead end with no action.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAMicNoRecognizerRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test fun noRecognizerOffersTheInstall() {
        val engine = FakeSpeechEngine(available = false)
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(
                    LocalSpeechEngineFactory provides SpeechEngineFactory { engine },
                    LocalMicPermission provides FakeMicPermission(granted = true),
                ) {
                    ChatTab(
                        state = ChatTabState(
                            messages = listOf(ChatMessage(fromUser = true, text = "Bonjour")),
                            agentKind = AgentKind.CLAUDE_CODE,
                            projectName = "boutique",
                            chatId = "uxa-mic",
                        ),
                        actions = ChatTabActions(retry = {}, openModelSheet = {}),
                        listState = rememberLazyListState(),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(MIC_TAG).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Installer").assertCountEquals(1)
    }
}
