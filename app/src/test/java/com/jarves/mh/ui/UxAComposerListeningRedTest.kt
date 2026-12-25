package com.jarves.mh.ui

import android.content.Context
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.voice.FakeMicPermission
import com.jarves.mh.ui.voice.FakeSpeechEngine
import com.jarves.mh.ui.voice.LocalMicPermission
import com.jarves.mh.ui.voice.LocalSpeechEngineFactory
import com.jarves.mh.ui.voice.MIC_TAG
import com.jarves.mh.ui.voice.SpeechEngineFactory
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UxA DS-E #46, red-first on 3f049946 with the old API only: while the mic listens, the real chat composer shows ONE
 * text — the words being heard, in textPrimary — and hides its « Demande à Outlaw » hint (on 3f049946 the hint stayed
 * in the field and the partial words were grey underneath: two texts on top of each other).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAComposerListeningRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    private val partial = "et ajoute un bouton pour vider le"

    private fun startListening(dark: Boolean): Color {
        val engine = FakeSpeechEngine()
        var primary = Color.Unspecified
        compose.setContent {
            ScreenshotFrame(dark) {
                primary = OutlawTheme.colors.textPrimary
                CompositionLocalProvider(
                    LocalSpeechEngineFactory provides SpeechEngineFactory { engine },
                    LocalMicPermission provides FakeMicPermission(granted = true),
                ) {
                    ChatTab(
                        state = ChatTabState(
                            messages = listOf(ChatMessage(fromUser = true, text = "Ajoute un panier persistant à la boutique.")),
                            agentKind = AgentKind.CLAUDE_CODE,
                            projectName = "boutique",
                            composerModel = ComposerModel(label = "Claude Sonnet", effortLabel = "Élevé", mode = AgyMode.AUTO),
                            chatId = "uxa-46",
                        ),
                        actions = ChatTabActions(retry = {}, openModelSheet = {}),
                        listState = rememberLazyListState(),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(MIC_TAG).performClick()
        compose.runOnIdle { engine.partial(partial) }
        compose.waitForIdle()
        return primary
    }

    private fun textColor(label: String): Color {
        val node = compose.onNodeWithText(label).fetchSemanticsNode()
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.first().layoutInput.style.color
    }

    @Test fun listeningHidesTheFieldHint() {
        startListening(dark = false)
        val hint = ApplicationProvider.getApplicationContext<Context>().getString(R.string.d7_composer_hint)
        compose.onAllNodesWithText(hint).assertCountEquals(0)
        compose.onAllNodesWithText(partial).assertCountEquals(1)
    }

    @Test fun heardWordsAreMainText() {
        val primary = startListening(dark = true)
        assertEquals("partial words colour while listening", primary, textColor(partial))
    }
}
