package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ActionKind
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.PolicyVerdict
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * AUDIT A P1 #41: under Auto / Libre nothing said which actions ran without a card (AutoRanLine existed, « NOT SHOWN »).
 * Red on beta 3: no tool card composed the line.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5AutoRanLineTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    // S1 (df5a13fe): the line matches a decision taken within a minute of the card's own start.
    private val item = ActivityItem(title = "Bash", detail = "npm test", isCommand = true, kind = ActivityKind.TOOL, tool = "Bash", startedAtMillis = 1L)

    private fun show(ran: List<ApprovalBroker.AutoRan>?) = compose.setContent {
        ScreenshotFrame(false) {
            CompositionLocalProvider(LocalAutoRan provides ran?.let { "shop" to it }) { ToolCard(item, running = false) }
        }
    }

    @Test fun anAutoAllowedCallSaysSo() {
        show(listOf(ApprovalBroker.AutoRan("shop", "Bash", "npm test", ActionKind.entries.first(), PolicyVerdict.ALLOW, 1L)))
        compose.onNodeWithTag("tool_auto_ran", useUnmergedTree = true).assertExists()
    }

    @Test fun aHardDenySaysBlocked() {
        show(listOf(ApprovalBroker.AutoRan("shop", "Bash", "npm test", ActionKind.entries.first(), PolicyVerdict.DENY, 1L)))
        compose.onNodeWithTag("tool_auto_denied", useUnmergedTree = true).assertExists()
    }

    @Test fun aCallThatWentThroughACardOrAnotherProjectShowsNothing() {
        show(listOf(ApprovalBroker.AutoRan("other", "Bash", "npm test", ActionKind.entries.first(), PolicyVerdict.ALLOW, 1L)))
        compose.onNodeWithTag("tool_auto_ran", useUnmergedTree = true).assertDoesNotExist()
    }
}
