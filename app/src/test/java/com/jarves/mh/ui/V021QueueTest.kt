package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.1 (Antigravity's queued message): « Partira à la fin de l’étape » and an emerald « Envoyer maintenant ». */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021QueueTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun aMessageTypedWhileTheAgentWorksSaysWhenItLeavesAndCanGoNow() {
        var now = 0
        compose.setContent {
            ScreenshotFrame(false) {
                QueuedFollowUpCard(QueuedFollowUp(projectId = "p", prompt = "Ajoute aussi les tests", attachments = emptyList()), onSteer = { now++ }, onRemove = {})
            }
        }
        compose.onNodeWithText("Partira à la fin de l’étape").assertIsDisplayed()
        compose.onNodeWithText("Ajoute aussi les tests").assertIsDisplayed()
        compose.onNodeWithTag(QUEUED_SEND_NOW_TAG).assertIsDisplayed().performClick()
        compose.onNodeWithText("Envoyer maintenant").assertIsDisplayed()
        assertEquals(1, now)
    }

    @Test fun withoutAWayToSendNowOnlyTheWaitShows() {
        compose.setContent {
            ScreenshotFrame(false) {
                QueuedFollowUpCard(QueuedFollowUp(projectId = "p", prompt = "Et le README", attachments = emptyList()), onSteer = null, onRemove = {})
            }
        }
        compose.onNodeWithText("Partira à la fin de l’étape").assertIsDisplayed()
        compose.onNodeWithTag(QUEUED_SEND_NOW_TAG).assertDoesNotExist()
    }
}
