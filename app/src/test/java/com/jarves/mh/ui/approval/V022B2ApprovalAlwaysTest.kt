package com.jarves.mh.ui.approval

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ActionKind
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.2 B2 item 1 (Guest: the reference card has three choices): « Autoriser une fois » (emerald), « Toujours
 * autoriser » (per agent + category, never payments or sends) and « Refuser ». « Toujours » is visible wherever the policy
 * allows it, also beside the chat's quiet extra answer (it used to vanish behind it).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022B2ApprovalAlwaysTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val edit = ApprovalSentence.of("write_to_file", ApprovalKind.FILE_EDIT, "/workspace/app/src/App.kt", ActionKind.EDIT_IN_PROJECT, canAlways = true)

    @Test fun threeChoicesWhereAllowedAndAlwaysStaysBesideTheExtraAnswer() {
        assertTrue(edit.alwaysOffered)
        var always = 0
        compose.setContent {
            ScreenshotFrame(false) {
                ApprovalCardV022(edit, onAllow = {}, onRefuse = {}, onAlways = { always++ }, extra = "Je le fais moi-même" to {})
            }
        }
        compose.onNodeWithText("Autoriser une fois").assertIsDisplayed()
        compose.onNodeWithText("Refuser").assertIsDisplayed()
        compose.onNodeWithTag("approval_always").assertIsDisplayed()
        compose.onNodeWithText("Toujours autoriser").assertIsDisplayed()
        compose.onNodeWithText("Je le fais moi-même").assertIsDisplayed()
        compose.onNodeWithTag("approval_always").performClick()
        assertEquals(1, always)
    }

    @Test fun neverForPaymentsSendsOrTheInternet() {
        for (l in listOf(
            ApprovalSentence.of("stripe_create_payment", ApprovalKind.OTHER, "https://api.stripe.com/v1/charges", ActionKind.PAYMENT, canAlways = true),
            ApprovalSentence.of("mcp__gmail__send_email", ApprovalKind.OTHER, "to: lea@example.com", ActionKind.SEND, canAlways = true),
            ApprovalSentence.of("run_command", ApprovalKind.COMMAND, "curl -X POST https://a.dev", ActionKind.NETWORK, canAlways = true),
        )) assertFalse(l.what.name, l.alwaysOffered)
    }

    @Test fun aSendCardShowsOnlyTwoChoices() {
        val send = ApprovalSentence.of("mcp__gmail__send_email", ApprovalKind.OTHER, "to: lea@example.com", ActionKind.SEND, canAlways = true)
        compose.setContent { ScreenshotFrame(false) { ApprovalCardV022(send, onAllow = {}, onRefuse = {}, onAlways = {}) } }
        compose.onNodeWithTag("approval_always").assertDoesNotExist()
        compose.onNodeWithText("Autoriser une fois").assertIsDisplayed()
    }
}
