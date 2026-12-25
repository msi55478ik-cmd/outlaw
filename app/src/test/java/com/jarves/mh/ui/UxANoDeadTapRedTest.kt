package com.jarves.mh.ui

import android.content.Context
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UxA FA-1 (FEATURE_AUDIT #7 and #9), red-first on 3f049946: no element is announced as tappable when a tap does
 * nothing. (1) Real chat: the message bubble carries no click action (on 3f049946 TalkBack said « appuyer deux fois
 * pour activer » and nothing happened) and its long-press menu still opens. (2) Source guard: no empty onClick left in
 * ChatScreen.kt / WorkspaceScreen.kt other than a disabled menu item.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxANoDeadTapRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test fun bubbleHasNoEmptyClickAndKeepsItsMenu() {
        compose.setContent {
            ScreenshotFrame(false) {
                ChatTab(
                    state = ChatTabState(
                        messages = listOf(ChatMessage(fromUser = true, text = "Bonjour Outlaw")),
                        agentKind = AgentKind.CLAUDE_CODE,
                        projectName = "boutique",
                        chatId = "uxa-tap",
                    ),
                    actions = ChatTabActions(retry = {}, openModelSheet = {}),
                    listState = rememberLazyListState(),
                )
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(hasText("Bonjour Outlaw", substring = true) and hasClickAction()).assertCountEquals(0)
        assertTrue(
            "the bubble still offers its menu as an accessibility action",
            compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).fetchSemanticsNodes().isNotEmpty(),
        )
        compose.onNode(hasText("Bonjour Outlaw"), useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitForIdle()
        val copy = ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_copy)
        compose.onAllNodes(hasText(copy)).assertCountEquals(1)
    }

    @Test fun noEmptyOnClickLeft() {
        val hits = listOf("src/main/java/com/jarves/mh/ui/ChatScreen.kt", "src/main/java/com/jarves/mh/ui/WorkspaceScreen.kt").flatMap { path ->
            val lines = File(path).also { assertTrue("run from the app module: ${it.absolutePath}", it.isFile) }.readLines()
            lines.indices.filter { "onClick = {}" in lines[it] && lines.drop(it + 1).take(2).none { l -> "enabled = false" in l } }
                .map { "$path:${it + 1}" }
        }
        assertEquals("empty taps: $hits", emptyList<String>(), hits)
    }
}
