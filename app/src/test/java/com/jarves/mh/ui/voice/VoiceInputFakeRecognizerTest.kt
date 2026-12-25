package com.jarves.mh.ui.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.ui.ChatTab
import com.jarves.mh.ui.ChatTabActions
import com.jarves.mh.ui.ChatTabState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * V1 dictation in the real chat composer, with a fake recogniser: partial words show live under the field, the final
 * text lands AT THE CURSOR, nothing is ever sent by voice; permission and no-recogniser flows; « stop » presses Stop.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "fr-rFR")
class VoiceInputFakeRecognizerTest {
    // Same rule as ScreenshotBase (B0: the v2 rule's StandardTestDispatcher changes timing).
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeSpeechEngine()
    private val permission = FakeMicPermission(granted = true)
    private val sent = mutableListOf<String>()
    private val stops = mutableListOf<Unit>()
    private val approvals = mutableListOf<Boolean>()
    private var shown by mutableStateOf(true)

    private fun chat(isRunning: Boolean = false, approval: ToolRequest? = null, messages: List<ChatMessage> = emptyList()) {
        compose.setContent {
            CompositionLocalProvider(
                LocalSpeechEngineFactory provides SpeechEngineFactory { engine },
                LocalMicPermission provides permission,
            ) {
                if (shown) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages,
                            isRunning = isRunning,
                            approval = approval,
                            agentKind = AgentKind.CLAUDE_CODE,
                            chatId = "voice-${System.nanoTime()}",
                        ),
                        actions = ChatTabActions(send = { sent += it }, stop = { stops += Unit }, approval = { approvals += it }),
                        listState = rememberLazyListState(),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun field() = compose.onNode(hasSetTextAction())
    private fun mic() = compose.onNodeWithTag(MIC_TAG)

    @Test fun partialThenFinalLandsInTheComposerAndIsNeverSent() {
        chat()
        mic().performClick()
        compose.waitForIdle()
        assertEquals(Locale.FRANCE, engine.starts.single().first)
        compose.runOnIdle { engine.partial("ajoute un") }
        compose.onNodeWithText("ajoute un").assertExists() // live, under the field
        compose.runOnIdle { engine.final("ajoute un panier persistant", "ajoute un panier persistent") }
        compose.waitForIdle()
        field().assert(hasText("ajoute un panier persistant"))
        assertTrue("voice never sends", sent.isEmpty())
    }

    @Test fun finalTextIsInsertedAtTheCursor() {
        chat()
        field().performTextInput("Bonjour monde")
        field().performTextInputSelection(TextRange(7))
        mic().performClick()
        compose.runOnIdle { engine.final("le") }
        compose.waitForIdle()
        field().assert(hasText("Bonjour le monde"))
        assertTrue(sent.isEmpty())
    }

    @Test fun insertAtCursorSpacing() {
        assertEquals("a b", insertAtCursor(TextFieldValue("a", TextRange(1)), "b").text)
        assertEquals("b a", insertAtCursor(TextFieldValue("a", TextRange(0)), "b").text)
        assertEquals("x Y z", insertAtCursor(TextFieldValue("x y z", TextRange(2, 3)), "Y").text)
        assertEquals(TextRange(3), insertAtCursor(TextFieldValue("", TextRange(0)), " mot ").selection)
        assertEquals("ab", insertAtCursor(TextFieldValue("ab", TextRange(1)), "   ").text)
    }

    @Test fun secondTapStopsListening() {
        chat()
        mic().performClick()
        compose.waitForIdle()
        mic().performClick()
        compose.waitForIdle()
        assertEquals(1, engine.stops)
        assertEquals(1, engine.starts.size)
    }

    @Test fun slowNetworkErrorKeepsThePartialAndSaysWhy() {
        chat()
        mic().performClick()
        compose.runOnIdle { engine.partial("corrige le bug du") }
        compose.runOnIdle { engine.error(VoiceError.NETWORK) }
        compose.waitForIdle()
        field().assert(hasText("corrige le bug du"))
        compose.onNodeWithText("Réseau trop lent", substring = true).assertExists()
        assertTrue(sent.isEmpty())
    }

    @Test fun offlineModelIsPreferredWhenInstalled() {
        engine.offline = true
        chat()
        mic().performClick()
        compose.waitForIdle()
        assertTrue(engine.starts.single().second)
    }

    @Test fun permissionDeniedShowsHintAndSettings() {
        permission.granted = false
        permission.grantOnRequest = false
        permission.forever = false
        chat()
        mic().performClick()
        compose.onNodeWithText("Micro pour la dictée").assertExists()
        compose.onNodeWithText("Continuer").performClick()
        compose.waitForIdle()
        assertEquals(1, permission.requests)
        compose.onNodeWithText("La dictée a besoin du micro.").assertExists()
        compose.onNodeWithText("Réglages").assertExists()
        assertTrue(engine.starts.isEmpty())
    }

    @Test fun permanentlyDeniedOpensSettings() {
        permission.granted = false
        permission.grantOnRequest = false
        permission.forever = true
        chat()
        mic().performClick()
        compose.onNodeWithText("Continuer").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Micro bloqué", substring = true).assertExists()
        compose.onNodeWithText("Réglages").performClick()
        assertEquals(1, permission.settingsOpened)
        assertTrue(engine.starts.isEmpty())
    }

    @Test fun notNowAsksNothing() {
        permission.granted = false
        chat()
        mic().performClick()
        compose.onNodeWithText("Pas maintenant").performClick()
        compose.waitForIdle()
        assertEquals(0, permission.requests)
        assertTrue(engine.starts.isEmpty())
    }

    @Test fun grantedAfterRationaleStartsListening() {
        permission.granted = false
        permission.grantOnRequest = true
        chat()
        mic().performClick()
        compose.onNodeWithText("Continuer").performClick()
        compose.waitForIdle()
        assertEquals(1, engine.starts.size)
    }

    @Test fun noRecognizerMicIsDisabledWithAReason() {
        engine.available = false
        chat()
        mic().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("pas de service de reconnaissance vocale", substring = true).assertExists() // FA-1 mic wording (7b3bb8fa)
        compose.onNodeWithTag(MIC_TAG, useUnmergedTree = true).assertExists()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Dictée indisponible")).assertExists()
        assertTrue(engine.starts.isEmpty())
    }

    @Test fun spokenStopPressesStopOnlyWhileRunning() {
        chat(isRunning = true)
        mic().performClick()
        compose.runOnIdle { engine.final("Stop !") }
        compose.waitForIdle()
        assertEquals(1, stops.size)
        compose.onNodeWithText("«\u00A0Stop !\u00A0»\u00A0: arrêt en cours").assertExists()
    }

    @Test fun stopWithNothingRunningIsJustDictation() {
        chat(isRunning = false)
        mic().performClick()
        compose.runOnIdle { engine.final("stop") }
        compose.waitForIdle()
        assertTrue(stops.isEmpty())
        field().assert(hasText("stop"))
        assertTrue(sent.isEmpty())
    }

    @Test fun chatApprovalCardSpokenAutoriseIsItsAllowButtonOnce() {
        val request = ToolRequest(sessionId = "s", toolName = "run_command", explanation = "Lancer npm test", commandPreview = "npm test", risk = RiskLevel.REVIEW)
        chat(approval = request, messages = listOf(ChatMessage(fromUser = true, text = "Lance les tests")))
        mic().performClick()
        compose.runOnIdle { engine.final("autorise") }
        compose.waitForIdle()
        assertEquals(listOf(true), approvals)
        mic().performClick()
        compose.runOnIdle { engine.final("refuse") }
        compose.waitForIdle()
        // The card is still on screen in this fake (no runtime removes it), so a second spoken answer is a new tap.
        assertEquals(listOf(true, false), approvals)
    }

    @Test fun leavingTheScreenReleasesTheRecogniser() {
        chat()
        mic().performClick()
        compose.waitForIdle()
        compose.runOnIdle { shown = false }
        compose.waitForIdle()
        assertTrue(engine.released)
        assertTrue(engine.listener == null)
    }

    @Test fun micHasALabel() {
        chat()
        mic().assertContentDescriptionEquals("Dicter")
    }
}
