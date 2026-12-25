package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.runtime.AndroidBuildStage
import com.jarves.mh.ui.sheets.OutlawToolSheetSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * B-M1 / B-M2 (whole-app audit, design MUSTs) on the REAL Android build dashboard at 150 % font:
 * the install button grows with its wrapped label (no clipped second line) and the build summary is two lines with an
 * ellipsis, the whole failure reason in its own card.
 */
// Real text measurement (without NATIVE graphics every glyph measures ~0 px and nothing ever wraps).
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h2400dp-notnight-xhdpi", fontScale = 1.5f)
class RobBM12AndroidDashboardTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val reason = "Échec de la compilation : app/src/main/java/com/boutique/abidjan/ui/PanierScreen.kt:142 " +
        "Unresolved reference: totalAvecLivraison — vérifie le nom de la variable et relance le build."

    private fun show(st: AppUiState) {
        compose.setContent {
            // The same frame as the S3 golden (the dashboard inside the tool sheet surface at the bottom of the screen).
            ScreenshotFrame(dark = false) {
                Box(Modifier.fillMaxSize()) {
                    OutlawToolSheetSurface(Modifier.align(Alignment.BottomCenter)) { dashboard(st) }
                }
            }
        }
        compose.waitForIdle()
    }

    @androidx.compose.runtime.Composable
    private fun dashboard(st: AppUiState) {
        AndroidDashboardScreen(
            state = st, onClose = {}, onAction = {}, onCancelBuild = {}, onRefresh = {}, onInstallTools = {}, onShareApk = {},
            onSaveApk = {}, onOpenAppDetails = {}, onUninstallApp = {}, onOpenIssue = {}, onHealthFix = {}, onRefreshHealth = {},
            onStartLogcat = {}, onStopLogcat = {}, onToggleLogcatPause = {}, onClearLogcat = {}, onLogcatQuery = {}, onLogcatLevel = {},
            onOpenLogLine = {},
        )
    }

    /** Every drawn text node whose text contains [part], with its layout. */
    private fun layouts(part: String): List<Pair<String, TextLayoutResult>> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { node ->
                val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } ?: return@mapNotNull null
                if (part !in text) return@mapNotNull null
                val out = mutableListOf<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
                out.firstOrNull()?.let { text to it }
            }

    @Test fun theInstallButtonLabelIsNeverClippedAt150PercentFont() {
        show(workspaceState())
        // The fixed 54 dp pill clipped the wrapped label (its layout did not overflow: the pill cut it), so compare sizes:
        // the label must fit inside its button.
        val label = compose.onAllNodes(hasText("Installer les outils Android"), useUnmergedTree = true).fetchSemanticsNodes()
            .first { it.config.contains(SemanticsActions.GetTextLayoutResult) }
        val button = compose.onNode(hasClickAction() and hasText("Installer les outils Android")).fetchSemanticsNode()
        assertTrue("label ${label.size.height}px tall in a ${button.size.height}px button", label.size.height <= button.size.height)
        val layout = layouts("Installer les outils Android").single().second
        assertFalse("label clipped (lines ${layout.lineCount}, height ${layout.size.height})", layout.didOverflowHeight)
        val lines = layout.lineCount
        assertTrue("at 150 % the label wraps here ($lines lines): the check is meaningful", lines >= 2)
    }

    @Test fun theNoBuildSummaryIsNotHardCut() {
        show(workspaceState())
        val (_, l) = layouts("Aucun build").single()
        val state = "lines ${l.lineCount}, overflow w=${l.didOverflowWidth} h=${l.didOverflowHeight}, " +
            "ellipsized=${(0 until l.lineCount).map { l.isLineEllipsized(it) }}, size=${l.size}"
        assertTrue(state, l.lineCount <= 2)
        assertTrue("hard-cut with no ellipsis: $state", !l.hasVisualOverflow || l.isLineEllipsized(l.lineCount - 1))
    }

    @Test fun aFailedBuildShowsTwoLinesWithAnEllipsisAndTheWholeReasonInACard() {
        show(workspaceState().copy(androidBuildStage = AndroidBuildStage.FAILED, androidBuildMessage = reason))
        val nodes = layouts("totalAvecLivraison")
        assertEquals("summary row + failure card: ${nodes.map { it.first.take(30) }}", 2, nodes.size)
        val summary = nodes.minByOrNull { it.second.lineCount }!!.second
        val card = nodes.maxByOrNull { it.second.lineCount }!!.second
        assertTrue(summary.lineCount <= 2)
        assertTrue("summary hard-cut with no ellipsis", !summary.hasVisualOverflow || summary.isLineEllipsized(summary.lineCount - 1))
        assertFalse("the card shows the whole reason", card.hasVisualOverflow)
    }
}
