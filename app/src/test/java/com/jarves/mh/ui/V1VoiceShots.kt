package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.voice.FakeMicPermission
import com.jarves.mh.ui.voice.FakeSpeechEngine
import com.jarves.mh.ui.voice.LocalMicPermission
import com.jarves.mh.ui.voice.LocalSpeechEngineFactory
import com.jarves.mh.ui.voice.MIC_TAG
import com.jarves.mh.ui.voice.SpeechEngineFactory
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * V1 golden (fr light + fr dark): the chat composer listening — mic on, the partial words under the field — above a
 * finished answer with its « Lire » action.
 */
abstract class V1VoiceShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun composerListening() {
        val engine = FakeSpeechEngine()
        compose.setContent {
            ScreenshotFrame(dark) {
                CompositionLocalProvider(
                    LocalSpeechEngineFactory provides SpeechEngineFactory { engine },
                    LocalMicPermission provides FakeMicPermission(granted = true),
                ) {
                    ChatTab(
                        state = ChatTabState(
                            messages = listOf(
                                ChatMessage(fromUser = true, text = "Ajoute un panier persistant à la boutique."),
                                ChatMessage(fromUser = false, text = "C'est fait : le panier est gardé dans `localStorage` et les tests passent."),
                            ),
                            agentKind = AgentKind.CLAUDE_CODE,
                            projectName = "boutique",
                            composerModel = ComposerModel(label = "Claude Sonnet", effortLabel = "Élevé", mode = AgyMode.AUTO),
                            chatId = "v1-shot",
                        ),
                        actions = ChatTabActions(retry = {}, openModelSheet = {}),
                        listState = rememberLazyListState(),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(MIC_TAG).performClick()
        compose.runOnIdle { engine.partial("et ajoute un bouton pour vider le") }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_v1_composer_listening.png")
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V1VoiceShotsFrLight : V1VoiceShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V1VoiceShotsFrDark : V1VoiceShots("fr_dark", true)
