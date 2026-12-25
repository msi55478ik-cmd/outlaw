package com.jarves.mh.ui.f5

import androidx.compose.material3.Text
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.tools.FakeHooksRepository
import com.jarves.mh.ui.ChatApprovalSlot
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * CRITIC_F5 M1 (AUDIT A P1 #24 in the chat): the chat composes the approval cards only while one is pending, and a late
 * « Autoriser » takes its card out of the pending list, so the « Trop tard » line drawn inside the cards was never seen:
 * the card vanished like a success. Red on 3bc1252e: after the late tap no node carries the late line's tag.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5LateApprovalInChatTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val req = ApprovalRequest("h1", "Bash", ApprovalKind.COMMAND, "git push", "git push origin main", createdAt = 1L)

    @Test fun aLateAllowLeavesTheTooLateLineAboveTheComposer() {
        val repo = FakeHooksRepository(pending = listOf(req))
        compose.setContent { ScreenshotFrame(false) { ChatApprovalSlot(repo) { Text("composer") } } }
        compose.waitForIdle()
        compose.onNode(hasTestTag(LATE_APPROVAL_TAG), useUnmergedTree = true).assertDoesNotExist()

        repo.allowTooLate("h1")
        compose.waitForIdle()

        compose.onNode(hasTestTag(LATE_APPROVAL_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("git push", substring = true) and hasText("Trop tard", substring = true), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("composer"), useUnmergedTree = true).assertExists()
    }

    @Test fun closingTheLineRemovesIt() {
        val repo = FakeHooksRepository(pending = listOf(req))
        compose.setContent { ScreenshotFrame(false) { ChatApprovalSlot(repo) { Text("composer") } } }
        repo.allowTooLate("h1")
        compose.waitForIdle()
        compose.onNode(hasTestTag(LATE_APPROVAL_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(LATE_APPROVAL_CLOSE_TAG), useUnmergedTree = true).performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag(LATE_APPROVAL_TAG), useUnmergedTree = true).assertDoesNotExist()
    }
}
