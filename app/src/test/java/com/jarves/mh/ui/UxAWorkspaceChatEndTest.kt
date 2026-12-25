package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DRFIX9 (RV-DRFIX6 S1 + S2): the app's REAL chat-open path — WorkspaceScreen's own list state, its LaunchedEffect on
 * the active chat and `scrollToChatEnd(chatItemCount - 1)` — with a last answer taller than the view. Not the
 * screenshot helper. The chat must open with the END of that answer on screen (« Corriger » and the action row), also
 * when WorkspaceScreen's item count runs one past ChatScreen's list (a thinking flag left on after the turn stopped:
 * the work row is not drawn, the count still added it). RED on 3f049946 (it scrolled to the top of the last item) and,
 * for the second case, on ed8c9c52 (the index past the end made the list drop the offset).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxAWorkspaceChatEndTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val tallAnswer = ChatMessage(
        fromUser = false,
        text = (1..40).joinToString("\n\n") { "Point $it de la revue : vérifié, rien à corriger ici." },
    )

    private fun openAndAssertEnd(state: AppUiState) {
        compose.setContent { ScreenshotFrame(false) { WorkspaceScreen(state = state) } }
        compose.waitForIdle()
        val lists = compose.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
        ).fetchSemanticsNodes()
        assertTrue("the chat list is on screen", lists.isNotEmpty())
        val range = lists.map { it.config[SemanticsProperties.VerticalScrollAxisRange] }.maxBy { it.maxValue() }
        assertTrue("the last answer is taller than the view (max ${range.maxValue()})", range.maxValue() > 0f)
        assertTrue(
            "the chat opens on the very end: offset ${range.value()} of ${range.maxValue()}",
            range.value() >= range.maxValue() - 1f,
        )
    }

    @Test fun aChatOpensOnTheEndOfATallLastAnswer() =
        openAndAssertEnd(workspaceState().withChat { copy(messages = sampleMessages + tallAnswer) })

    @Test fun aCountOnePastTheListStillOpensOnTheEnd() =
        openAndAssertEnd(workspaceState().withChat { copy(messages = sampleMessages + tallAnswer, liveThinking = true, isRunning = false) })
}
