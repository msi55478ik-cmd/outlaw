package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.WorkspaceEntry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * INT1 (0.5 W1 integration): design critic R11's three 1.5x majors, checked on the app's own composables.
 *  M1 - a failing test's name in live command output wraps (hanging indent) instead of running off the edge.
 *  M2 - the blocked card under the composer: not reproducible in the app (the composer is a Column sibling
 *       below the feed, never drawn over it), so there is nothing to test here; see INT1 NOTES.md.
 *  M3 - file names in the file tree and attachment chips wrap to 2 lines instead of « waveSignatur… ».
 */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-notnight-xhdpi")
class Int1R11AcceptanceTest : ScreenshotBase() {

    private fun at150(content: @Composable () -> Unit) {
        compose.setContent {
            ScreenshotFrame(dark = false) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, 1.5f)) { content() }
            }
        }
        compose.waitForIdle()
    }

    private fun layoutOf(contains: String): TextLayoutResult {
        val node = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first { n -> n.config[SemanticsProperties.Text].any { it.text.contains(contains) } }
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    @Test fun failingTestNameWrapsInLiveOutputAt150() {
        val failing = "✕ refuse un horodatage trop ancien (webhooks.test.ts:42)"
        val output = "> vitest run\n✓ accepte une signature valide\n$failing\nTests  11 passed | 1 failed"
        at150 {
            Box(Modifier.padding(16.dp)) {
                ToolCard(ActivityItem(title = "Bash", detail = "npm test", isComplete = false, isCommand = true, output = output), running = true)
            }
        }
        val layout = layoutOf("refuse un horodatage")
        val lines = output.lines().size
        assertTrue("output must wrap at 1.5x (${layout.lineCount} lines for $lines)", layout.lineCount > lines)
        assertTrue("output is clipped at 1.5x", !layout.hasVisualOverflow)
        // The wrapped part of the failing line hangs under the text after the glyph, not under the glyph.
        val start = layout.layoutInput.text.text.indexOf(failing)
        val first = layout.getLineForOffset(start)
        assertTrue("the failing line did not wrap", layout.getLineEnd(first) < start + failing.length)
        val glyphX = layout.getHorizontalPosition(start, true)
        val hangX = layout.getHorizontalPosition(layout.getLineStart(first + 1), true)
        assertTrue("wrapped part must hang 2 ch in (x $hangX vs glyph $glyphX)", hangX > glyphX + 1f)
    }

    @Test fun fileTreeNameWrapsTo2LinesAt150() {
        val name = "waveSignatureVerification.ts"
        at150 {
            Box(Modifier.width(300.dp)) {
                FileRow(
                    entry = WorkspaceEntry(path = "src/$name", name = name, isDirectory = false, depth = 1, sizeBytes = 1840),
                    selectionMode = false, selection = ToggleableState.Off,
                    onClick = {}, onLongClick = {}, onToggle = {}, onOpenFolder = {}, actions = {},
                )
            }
        }
        val layout = layoutOf(name)
        assertTrue("file name cut at 1.5x: ${layout.lineCount} line(s)", !layout.isLineEllipsized(layout.lineCount - 1))
        assertTrue(layout.lineCount in 1..2)
    }

    @Test fun attachmentNameWrapsTo2LinesAt150() {
        val name = "webhooksSignature.test.ts"
        at150 {
            Box(Modifier.padding(16.dp)) {
                AttachmentChip(ChatAttachment(displayName = name, relativePath = "src/$name", mimeType = "text/plain", sizeBytes = 2048), onOpen = {}, onRemove = {})
            }
        }
        val layout = layoutOf(name)
        assertTrue("attachment name cut at 1.5x", !layout.isLineEllipsized(layout.lineCount - 1))
    }
}
