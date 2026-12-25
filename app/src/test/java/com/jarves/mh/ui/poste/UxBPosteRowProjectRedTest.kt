package com.jarves.mh.ui.poste

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.mission.FailKind
import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.MissionSummary
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.mission.VerifiedState
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DR_UXB1 (design 9.2) folded by UXB8 into S5, on the real PosteScreen in French at 360 dp:
 * SHOULD1 the project name stays secondary grey (« Vérifié » green / « Interrompue » red painted it);
 * SHOULD2 a row never wraps because of its project, every row the same height;
 * NIT1 the project name only shows when Récent mixes projects; NIT3 one placeholder, no « Explique-moi ce projet »
 * without a project. RED on 7b053810.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) // captureToImage (pixel check)
class UxBPosteRowProjectRedTest {
    @Suppress("DEPRECATION") // same as the other compose tests here: v1 rule (immediate dispatcher)
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = java.util.Calendar.getInstance().apply {
        set(2026, 9, 22, 12, 0, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val shop = "boutique-abidjan"

    private fun m(id: String, project: String, state: MissionState) = MissionSummary(
        id = id, projectId = project, title = "Conversation $id", state = state, updatedAt = now - 60_000L * (id[0] - 'a' + 1), preview = "",
    )

    private fun state(missions: List<MissionSummary>) = PosteModel.build(
        PosteModel.Inputs(
            missions = missions,
            projects = listOf(ProjectChip("p1", shop), ProjectChip("p2", "Site"), ProjectChip("q", "Bonjour", free = true)),
            selectedProjectId = "p1", slot = RunSlots.Slot.Free, now = now,
        ),
    )

    private val mixed = listOf(
        m("a", "p1", MissionState.Done(VerifiedState.Verified)),
        m("b", "p2", MissionState.Failed(FailKind.Interrupted)),
        m("c", "q", MissionState.Done(VerifiedState.Verified)),
    )

    private fun show(s: PosteUiState) {
        compose.setContent { ScreenshotFrame(false) { PosteScreen(s, PosteActions()) } }
        compose.waitForIdle()
    }

    private fun lines(text: String): Int {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single().lineCount
    }

    @Test fun theProjectNameIsOnlyShownWhenTheListMixesProjects() {
        val single = state(listOf(m("a", "p1", MissionState.Done(VerifiedState.Verified)), m("b", "p1", MissionState.Done())))
        assertFalse(single.recentShowsProject)
        assertTrue(state(mixed).recentShowsProject)
        show(single)
        val named = compose.onAllNodesWithText(shop, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
        // The header may name the selected project once; no row repeats it.
        assertTrue("rows repeat « $shop » although every chat is in it ($named nodes)", named <= 1)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun theProjectNameStaysGreyAndApartFromTheStatus() {
        show(state(mixed))
        val verified = compose.activity.getString(R.string.n_done_verified)
        val sep = compose.activity.getString(R.string.ui_join_sep)
        // The row's project is its own text (the header may name the selected project too), never « projet · Vérifié ».
        compose.onAllNodesWithText(shop + sep, substring = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText(verified, useUnmergedTree = true).assertCountEquals(2)
        val nodes = compose.onAllNodesWithText(shop, useUnmergedTree = true)
        val n = nodes.fetchSemanticsNodes().size
        assertTrue("no « $shop » text", n >= 1)
        // No green pixel in the project's name: only the status takes the tone colour.
        // captureToImage() hangs under Robolectric (PixelCopy): read Roborazzi's capture back, as ScreenshotTests does.
        val file = java.io.File("build/tmp/uxb8/project_grey.png")
        compose.onRoot().captureRoboImage(file.path, com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        val img = requireNotNull(android.graphics.BitmapFactory.decodeFile(file.path)) { "no capture" }
        var green = 0
        nodes.fetchSemanticsNodes().forEach { node ->
            val b = node.boundsInRoot
            for (x in b.left.toInt().coerceAtLeast(0) until b.right.toInt().coerceAtMost(img.width))
                for (y in b.top.toInt().coerceAtLeast(0) until b.bottom.toInt().coerceAtMost(img.height)) {
                    val p = img.getPixel(x, y)
                    val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val bl = p and 0xFF
                    if (g - maxOf(r, bl) > 38) green++
                }
        }
        assertEquals("green pixels in « $shop »", 0, green)
    }

    @Test fun rowsKeepOneStatusLineAndTheSameHeight() {
        show(state(mixed))
        val interrupted = compose.activity.getString(R.string.n_failed_interrupted)
        assertEquals("« $interrupted » wraps", 1, lines(interrupted))
        val h = listOf("a", "b", "c").map { compose.onNodeWithText("Conversation $it").fetchSemanticsNode().boundsInRoot.height }
        assertEquals("row heights $h", 1, h.distinct().size)
    }

    @Test fun onePlaceholderAndNoProjectSuggestionWithoutAProject() {
        assertEquals(posteHintRes(null), posteHintRes(shop))
        val first = PosteModel.build(PosteModel.Inputs(missions = emptyList(), projects = emptyList(), selectedProjectId = null, slot = RunSlots.Slot.Free, now = now))
        show(first)
        compose.onAllNodesWithText("Explique-moi ce projet", substring = true).assertCountEquals(0)
        // 2.2 (Guest 11:38): no suggestions on an empty home at all.
        compose.onAllNodesWithText("Trouve ce qui casse le build").assertCountEquals(0)
    }
}
