package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.v021.turn.TurnWork
import com.jarves.mh.ui.v021.turn.WORKED_STEPS_TAG
import com.jarves.mh.ui.v021.turn.WorkedLine
import androidx.compose.material3.Text

/** OUTLAW 0.2.1 n°12: one « A travaillé 26 s › » per turn, grouping every work stretch; closed unless a step waits. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021TTurnWorkTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun tool(name: String, command: Boolean = false, failed: Boolean = false) =
        ActivityItem(title = "", detail = name, kind = ActivityKind.TOOL, tool = name, isCommand = command, failed = failed)

    private val turn = listOf(
        ChatMessage(fromUser = true, text = "Corrige le test"),
        ChatMessage(fromUser = false, text = "", workItems = listOf(tool("view_file"), tool("grep_search")), workedMillis = 4_000),
        ChatMessage(fromUser = false, text = "Je lance les tests."),
        ChatMessage(fromUser = false, text = "", workItems = listOf(tool("run_command", command = true), tool("replace_file_content")), workedMillis = 9_000),
        ChatMessage(fromUser = false, text = "C’est corrigé.", workedMillis = 26_000),
    )

    @Test fun everyStretchOfOneTurnFoldsIntoOneLineUnderTheReply() {
        val groups = TurnWork.group(turn)
        assertEquals(1, groups.size)
        val g = groups.single()
        assertEquals(4, g.anchor)
        assertEquals(listOf(1, 3), g.members)
        assertEquals(26_000L, g.workedMillis)
        assertEquals(2, g.reads); assertEquals(1, g.commands); assertEquals(1, g.edits)
        assertEquals(setOf(1, 3), TurnWork.absorbed(groups))
        assertEquals(g, TurnWork.at(groups, 4)); assertNull(TurnWork.at(groups, 3))
    }

    @Test fun eachTurnHasItsOwnLineAndTheRunningTurnIsLeftToTheLiveRow() {
        val two = turn + listOf(
            ChatMessage(fromUser = true, text = "Et le README"),
            ChatMessage(fromUser = false, text = "", workItems = listOf(tool("write_to_file")), workedMillis = 2_000),
        )
        assertEquals(2, TurnWork.group(two).size)
        assertEquals(1, TurnWork.group(two, lastTurnRunning = true).size)
        // A turn that only worked (no words yet) draws its line on its last stretch.
        assertEquals(6, TurnWork.group(two)[1].anchor)
    }

    @Test fun aTurnWithoutStepsHasNoLine() {
        assertTrue(TurnWork.group(listOf(ChatMessage(fromUser = true, text = "Salut"), ChatMessage(fromUser = false, text = "Salut !"))).isEmpty())
    }

    @Test fun theLineIsClosedUntilTappedAndOpensByItselfWhileAStepWaits() {
        val g = TurnWork.group(turn).single()
        val waitingState = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            ScreenshotFrame(false) { WorkedLine(g, awaitingApproval = waitingState.value) { Text("étapes du tour") } }
        }
        compose.onNodeWithText("A travaillé 26 s · 4 étapes").assertIsDisplayed()
        compose.onNodeWithTag(WORKED_STEPS_TAG).assertDoesNotExist()
        waitingState.value = true
        compose.waitForIdle()
        compose.onNodeWithTag(WORKED_STEPS_TAG).assertIsDisplayed()
        compose.onNodeWithText("2 lectures · 1 commande · 1 modification").assertDoesNotExist() // R1: one count only, in the headline
        waitingState.value = false
        compose.waitForIdle()
        compose.onNodeWithTag(WORKED_STEPS_TAG).assertDoesNotExist()
        compose.onNodeWithText("A travaillé 26 s", substring = true).performClick()
        compose.onNodeWithText("étapes du tour").assertIsDisplayed()
    }

    @Test fun aFailedStepOpensTheLine() {
        val failed = listOf(ChatMessage(fromUser = true, text = "Va"), ChatMessage(fromUser = false, text = "Raté.", workItems = listOf(tool("run_command", command = true, failed = true)), workedMillis = 3_000))
        val g = TurnWork.group(failed).single()
        assertTrue(g.failed)
        compose.setContent { ScreenshotFrame(false) { WorkedLine(g) { Text("étape ratée") } } }
        compose.onNodeWithText("étape ratée").assertIsDisplayed()
        assertFalse(g.stopped)
    }
}
