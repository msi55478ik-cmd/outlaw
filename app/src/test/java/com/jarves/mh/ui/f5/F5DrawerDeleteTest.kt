package com.jarves.mh.ui.f5

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.obsidian.DrawerActions
import com.jarves.mh.ui.obsidian.DrawerUi
import com.jarves.mh.ui.obsidian.ObsidianDrawerContent
import com.jarves.mh.ui.ChatAge
import com.jarves.mh.ui.poste.PosteRow
import com.jarves.mh.ui.poste.RecentGroup
import com.jarves.mh.ui.poste.RowStatus
import com.jarves.mh.ui.poste.RowTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * AUDIT A P0 #1 and P1 #4: a swipe-delete in the side menu was silent. The drawer threw deleteMission's result away, so a
 * deleted chat had no « Annuler » (home has one) and a running chat sprang back with no word. Red on beta 3: the drawer
 * had no snackbar at all, and DrawerActions had no undo.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F5DrawerDeleteTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val now = 1_792_920_600_000L

    private fun row(id: String, title: String, tone: RowTone = RowTone.Neutral) = PosteRow(
        missionId = id, projectId = "p1", title = title, status = RowStatus.Stopped, tone = tone, age = ChatAge.TODAY,
        projectName = "ttf", engine = "Claude Code", updatedAt = now - 60_000L,
    )

    private val ui = DrawerUi(groups = listOf(RecentGroup(ChatAge.TODAY, listOf(row("m1", "Salut", RowTone.Running), row("m2", "Écran de démarrage")))), now = now)

    private fun deleteViaTalkBack(title: String) {
        val label = ctx.getString(R.string.n_row_delete)
        val node = compose.onNode(hasText(title), useUnmergedTree = false)
        val action = node.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        compose.runOnIdle { action.action() }
    }

    @Test fun deletedChatOffersAnnulerAndUndoRestoresIt() {
        val deleted = mutableListOf<String>()
        val undone = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(true) {
                ObsidianDrawerContent(ui, DrawerActions(
                    onDeleteSession = { _, m -> deleted += m; true },
                    onUndoDeleteSession = { p, m -> undone += "$p/$m" },
                    onPinSession = { _, _, _ -> },
                ))
            }
        }
        deleteViaTalkBack("Écran de démarrage")
        compose.waitForIdle()
        assertEquals(listOf("m2"), deleted)
        compose.onNodeWithText(ctx.getString(R.string.n_deleted_toast)).assertExists()
        compose.onNodeWithText(ctx.getString(R.string.n_undo)).performClick()
        compose.waitForIdle()
        assertEquals(listOf("p1/m2"), undone)
    }

    @Test fun runningChatSaysWhyItStays() {
        val undone = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(true) {
                ObsidianDrawerContent(ui, DrawerActions(onDeleteSession = { _, _ -> false }, onUndoDeleteSession = { _, m -> undone += m }))
            }
        }
        deleteViaTalkBack("Salut")
        compose.waitForIdle()
        compose.onNodeWithText(ctx.getString(R.string.f5_drawer_delete_running)).assertExists()
        assertEquals(0, compose.onAllNodes(hasText(ctx.getString(R.string.n_undo))).fetchSemanticsNodes().size)
        assertTrue(undone.isEmpty())
    }

    @Test fun theSwipeItselfGoesThroughTheSameRequest() {
        val deleted = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(true) { ObsidianDrawerContent(ui, DrawerActions(onDeleteSession = { _, m -> deleted += m; true })) }
        }
        compose.onNodeWithText("Écran de démarrage").performTouchInput { swipeLeft(startX = right - 4f, endX = left, durationMillis = 300) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals(listOf("m2"), deleted)
        compose.onNodeWithText(ctx.getString(R.string.n_undo)).assertExists()
    }
}
