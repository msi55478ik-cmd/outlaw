package com.jarves.mh.ui

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.myagents.AGENT_HEADER_NAME_TAG
import com.jarves.mh.ui.myagents.AGENT_MEMORY_EDITOR_TAG
import com.jarves.mh.ui.myagents.AGENT_MEMORY_MORE_TAG
import com.jarves.mh.ui.myagents.AGENT_MEMORY_PREVIEW_TAG
import com.jarves.mh.ui.myagents.AGENT_TOOLS_TAG
import com.jarves.mh.ui.myagents.AgentBrainRows
import com.jarves.mh.ui.myagents.AgentDetailActions
import com.jarves.mh.ui.myagents.AgentDetailScreen
import com.jarves.mh.ui.myagents.AgentDetailUi
import com.jarves.mh.ui.myagents.ToolboxContent
import com.jarves.mh.ui.myagents.ToolboxRow
import com.jarves.mh.ui.myagents.memoryPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onFirst
import org.robolectric.annotation.Config

/**
 * v25 agent page (Guest's design review): the name centred under the avatar with one « state · trade » line (0.2.0: its Mémoire tab is what these shots open); the
 * Mémoire drawn as text, 4 lines and « Lire tout »; one « Outils » row opening its sheet (words, no codes, no versions).
 */
abstract class V25AgentPageShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v25_$tag$s"
    private fun golden(name: String, content: @androidx.compose.runtime.Composable () -> Unit) { shot(name, dark, content = content); v25Golden(name) }

    private val agent = PersonalAgent("a1", "Stitch", "Designer", brain = "designer-ui")
    private val memory = "## Designer UI/UX\n- Modes : clair et sombre\n- **Contraste** AA partout\n\nPréférer les icônes Lucide.\n- Une ligne de plus\n- Et encore une"
    private val tools = listOf(
        ToolboxRow("LUC-T01", "imagemagick", installed = true, version = "7.1.1", label = "Couteau suisse d’images"),
        ToolboxRow("LUC-T02", "pngquant", installed = false, failed = 127, label = "Compression PNG avec perte maîtrisée"),
        ToolboxRow("LUC-T03", "optipng", installed = false, label = "Optimisation PNG sans perte"),
    )
    private val repos = listOf(ToolboxRow("LUC-G01", "facelessuser/coloraide", installed = true, version = "0123456", label = "Les couleurs et leurs contrastes"))
    private fun rows() = AgentBrainRows(listOf("designer-ui", "debogueur"), "designer-ui", emptyList(), tools = tools, repos = repos)

    @androidx.compose.runtime.Composable
    private fun Page() = AgentDetailScreen(AgentDetailUi(agent, memory, emptyList(), false), AgentDetailActions(), brain = rows(), initialTab = com.jarves.mh.ui.myagents.AgentPageTab.MEMORY)

    @Test fun agentPage() = golden(n("agent_page")) { Page() }

    @Test fun toolboxSheet() = golden(n("toolbox_sheet")) { ToolboxContent(rows()) }

    /** 0.2.5 (Bluey agent page): the name, then ONE state line (« en ligne » / « au travail ») — the old pill is gone. */
    @Test fun theNameIsCentredUnderTheAvatarWithOneStateLine() {
        compose.setContent { ScreenshotFrame(dark) { Page() } }
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val name = compose.onNodeWithTag(AGENT_HEADER_NAME_TAG, useUnmergedTree = true).assertIsDisplayed()
        name.assert(hasText("Stitch"))
        val pill = compose.onNodeWithTag(com.jarves.mh.ui.myagents.P25_STATE_TAG, useUnmergedTree = true).assertIsDisplayed()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        pill.assert(hasText(ctx.getString(com.jarves.mh.R.string.v025_page_online)))
        val p = pill.getUnclippedBoundsInRoot()
        val mid = (root.left + root.right) / 2
        assertTrue("pill centred", kotlin.math.abs(((p.left + p.right) / 2 - mid).value) < 2f)
    }

    @Test fun theMemoryShowsNoMarkdownMarksAndReadAllOpensTheWholeText() {
        val shown = memoryPreview(memory).text
        assertFalse(shown, shown.contains("##") || shown.contains("**") || shown.contains("\n- "))
        assertTrue(shown, shown.startsWith("Designer UI/UX\n•  Modes"))
        compose.setContent { ScreenshotFrame(dark) { Page() } }
        compose.onNodeWithTag(AGENT_MEMORY_PREVIEW_TAG).assertExists()
        compose.onNodeWithTag(AGENT_MEMORY_MORE_TAG).assertExists().performClick()
        compose.onNodeWithTag(AGENT_MEMORY_EDITOR_TAG).assertExists()
    }

    @Test fun oneToolsRowCountsWhatIsInstalled() {
        compose.setContent { ScreenshotFrame(dark) { Page() } }
        // 0.2.2: the round icon tabs (Hark) are taller than the old strip, so the row sits a little lower: scroll to it.
        compose.onAllNodes(androidx.compose.ui.test.hasScrollAction()).onFirst().performScrollToNode(androidx.compose.ui.test.hasTestTag(AGENT_TOOLS_TAG))
        compose.onNode(androidx.compose.ui.test.hasTestTag(AGENT_TOOLS_TAG).and(hasText("2", substring = true))).assertExists()
        // No package names, exit codes or versions on the page.
        listOf("imagemagick", "127", "7.1.1", "0123456").forEach { compose.onNode(hasText(it, substring = true)).assertDoesNotExist() }
    }

    @Test fun theSheetShowsWordsNotCodes() {
        compose.setContent { ScreenshotFrame(dark) { ToolboxContent(rows()) } }
        compose.onNode(hasText("Couteau suisse d’images")).assertExists()
        listOf("imagemagick", "127", "7.1.1", "0123456").forEach { compose.onNode(hasText(it, substring = true)).assertDoesNotExist() }
        assertEquals("Couteau suisse d’images", ToolboxRow.labelOf("Couteau suisse d’images : redimensionner, convertir"))
        assertEquals(null, ToolboxRow.labelOf("`x`"))
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V25AgentPageShotsFrLight : V25AgentPageShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V25AgentPageShotsFrDark : V25AgentPageShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V25AgentPageShotsArDark : V25AgentPageShots("fr_dark", true, "ar_")
