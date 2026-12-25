package com.jarves.mh.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.ux.BudgetGuard
import com.jarves.mh.outlaw.ux.BudgetMeter
import com.jarves.mh.outlaw.ux.Suggestions
import com.jarves.mh.outlaw.ux.TodoBoard
import com.jarves.mh.outlaw.ux.TodoItem
import com.jarves.mh.outlaw.ux.UxLoop
import com.jarves.mh.session.ChatSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** H8b: the « Fil » hooks — todo, recap, suggested replies, budget meter + « Continuer », typed from the engine's notes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class H8bUxStripTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val todo = listOf(
        TodoItem("1", "Lire le code", TodoItem.State.DONE),
        TodoItem("2", "Corriger le test", TodoItem.State.IN_PROGRESS),
    )

    @Test fun stripShowsTodoRecapChipsAndParkedMeter() {
        val sent = mutableListOf<String>()
        var continued = 0
        compose.setContent {
            ScreenshotFrame(false) {
                OutlawUxStrip(todo, listOf("Lance les tests"), "2 fichiers modifiés", BudgetMeter(parked = true), false, { sent += it }, { continued++ })
            }
        }
        compose.onNodeWithText("Tâches · 1/2").assertExists()
        compose.onNodeWithTag("outlaw_ux_recap").assertExists()
        compose.onNodeWithText("Budget atteint · continuer\u00A0?").assertExists()
        compose.onNodeWithTag("outlaw_ux_continue").performClick()
        compose.onNodeWithTag("outlaw_ux_chip").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Lance les tests"), sent)
        assertEquals(1, continued)
    }

    @Test fun whileRunningNoChipsNoRecap() {
        compose.setContent {
            ScreenshotFrame(false) { OutlawUxStrip(todo, listOf("Lance les tests"), "fini", null, true, {}, {}) }
        }
        compose.onNodeWithTag("outlaw_ux_todo").assertExists()
        compose.onNodeWithTag("outlaw_ux_suggestions").assertDoesNotExist()
        compose.onNodeWithTag("outlaw_ux_recap").assertDoesNotExist()
    }

    @Test fun parkedRunGoesOnOnlyAfterContinueOnce() {
        val guard = BudgetGuard(caps = { com.jarves.mh.outlaw.ux.BudgetCaps() })
        val before = guard.meter("p1").allowance
        guard.continueOnce("p1")
        assertEquals(before + 1, guard.meter("p1").allowance)
    }

    @Test fun reducerTurnsUxNotesIntoTypedState() {
        val s0 = ChatSessionState()
        val s1 = uxNote(s0, TodoBoard.NOTE_TITLE, TodoBoard.toJson(todo))!!
        assertEquals(todo.map { it.text }, s1.uxTodo.map { it.text })
        val s2 = uxNote(s1, Suggestions.NOTE_TITLE, Suggestions.toJson(listOf("Ouvre une PR")))!!
        assertEquals(listOf("Ouvre une PR"), s2.uxSuggestions)
        val s3 = uxNote(s2, UxLoop.RECAP_TITLE, "3 fichiers")!!
        assertEquals("3 fichiers", s3.uxRecap)
        assertNull(uxNote(s3, "Contexte résumé", "x"))
    }
}
