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
import androidx.compose.ui.test.assert
import com.jarves.mh.ui.v021.V021TurnFences
import com.jarves.mh.ui.v021.turn.LocalTurnFileOpener
import com.jarves.mh.ui.v021.turn.ReportCard
import com.jarves.mh.ui.v021.turn.TASKS_CARD_TAG
import com.jarves.mh.ui.v021.turn.TASKS_TICK_TAG
import com.jarves.mh.ui.v021.turn.TaskBoard
import com.jarves.mh.ui.v021.turn.TasksBlock
import com.jarves.mh.ui.v021.turn.TurnFenceParse
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider

/** OUTLAW 0.2.1 n°13: the « Tâches » card ticks live from the agent's blocks; « Compte rendu » at the end, each file openable. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021TTasksTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @org.junit.Before fun clean() = TaskBoard.reset()

    private val list = """{"id":"t1","items":["Lire le code","Écrire le test","Corriger"],"done":[0]}"""

    @Test fun onlyValidBlocksBecomeCards() {
        assertTrue(V021TurnFences.handles("outlaw-tasks", list))
        assertTrue(V021TurnFences.handles("outlaw-tasks", """{"id":"t1","done":[0,1]}"""))
        assertFalse(V021TurnFences.handles("outlaw-tasks", "pas du json"))
        assertFalse(V021TurnFences.handles("outlaw-tasks", "{}"))
        assertTrue(V021TurnFences.handles("outlaw-report", """{"summary":"Le test passe."}"""))
        assertFalse(V021TurnFences.handles("outlaw-report", """{"summary":""}"""))
        assertFalse(V021TurnFences.handles("kotlin", list))
        val t = TurnFenceParse.tasks(list)!!
        assertEquals(listOf("Lire le code", "Écrire le test", "Corriger"), t.items)
        assertEquals(setOf(0), t.done)
    }

    @Test fun theFirstCardTicksItselfWhenALaterBlockSaysSoAndTheUpdateIsOneGreyLine() {
        val update = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent {
            ScreenshotFrame(false) {
                Column {
                    TasksBlock(TurnFenceParse.tasks(list)!!)
                    if (update.value) TasksBlock(TurnFenceParse.tasks("""{"id":"t1","done":[0,1]}""")!!)
                }
            }
        }
        compose.onNodeWithTag(TASKS_CARD_TAG).assertIsDisplayed()
        compose.onNodeWithText("1 sur 3").assertIsDisplayed()
        update.value = true
        compose.waitForIdle()
        compose.onNodeWithText("2 sur 3").assertIsDisplayed()
        compose.onNodeWithTag(TASKS_TICK_TAG).assertIsDisplayed()
        compose.onNodeWithText("Tâches\u202F: 2 sur 3 faites").assertIsDisplayed()
    }

    @Test fun ticksAreAUnionWhicheverBlockIsDrawnFirst() {
        TaskBoard.publish(TurnFenceParse.tasks("""{"id":"t1","done":[2]}""")!!)
        TaskBoard.publish(TurnFenceParse.tasks(list)!!)
        assertEquals(setOf(0, 2), TaskBoard.lists.value["t1"]!!.done)
        assertEquals(3, TaskBoard.lists.value["t1"]!!.items.size)
    }

    @Test fun theReportListsWhatChangedAndOpensEachFile() {
        val opened = ArrayList<String>()
        val r = TurnFenceParse.report("""{"summary":"Le test passe maintenant.","changes":["La date est lue en UTC"],"files":["app/src/Main.kt"],"media":["/sdcard/capture.png"]}""")!!
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalTurnFileOpener provides { opened += it }) { ReportCard(r) } }
        }
        compose.onNodeWithText("Compte rendu").assertIsDisplayed()
        compose.onNodeWithText("La date est lue en UTC").assertIsDisplayed()
        compose.onNodeWithText("Main.kt").performClick()
        compose.onNodeWithText("capture.png").performClick()
        assertEquals(listOf("app/src/Main.kt", "/sdcard/capture.png"), opened)
    }

    @Test fun withoutAViewerTheFilesAreShownButNothingPretendsToOpen() {
        val r = TurnFenceParse.report("""{"files":["notes.md"]}""")!!
        compose.setContent { ScreenshotFrame(false) { ReportCard(r) } }
        compose.onNodeWithText("notes.md").assertIsDisplayed()
        compose.onNodeWithText("notes.md").assert(androidx.compose.ui.test.SemanticsMatcher.keyNotDefined(androidx.compose.ui.semantics.SemanticsActions.OnClick))
    }
}
