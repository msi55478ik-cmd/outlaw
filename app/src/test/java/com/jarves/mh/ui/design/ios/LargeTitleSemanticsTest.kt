package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** C81c: one title node in the semantics tree whether the large title is expanded or collapsed (no alpha-0 double read). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class LargeTitleSemanticsTest {
    @Suppress("DEPRECATION") // same rule as the other Robolectric tests
    @get:Rule val rule = createComposeRule()

    @Test fun oneTitleNodeExpandedAndCollapsed() {
        val state = LazyListState()
        rule.setContent {
            PocketTheme {
                LargeTitleScaffold(title = "Titre unique", listState = state, bottomBar = null) {
                    items(60) { i -> Text("ligne $i", Modifier.height(64.dp)) }
                }
            }
        }
        rule.onAllNodesWithText("Titre unique").assertCountEquals(1)
        rule.onAllNodes(hasText("Titre unique") and isHeading()).assertCountEquals(1)
        rule.runOnIdle { runBlocking { state.scrollToItem(10) } }
        rule.waitForIdle()
        rule.onAllNodesWithText("Titre unique").assertCountEquals(1)
        rule.onAllNodes(hasText("Titre unique") and isHeading()).assertCountEquals(1)
    }
}
