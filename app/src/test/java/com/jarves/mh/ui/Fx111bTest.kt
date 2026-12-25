package com.jarves.mh.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.R
import com.jarves.mh.ui.tools.McpServerPage
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpServer
import androidx.compose.ui.test.onAllNodesWithText
import com.jarves.mh.outlaw.tool.mcp.McpDestination
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.ui.design.isLargeText
import com.jarves.mh.ui.tools.ToolErrorNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.tools.CodeBlock
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.util.Locale

/**
 * FX111b — DEV11 item 2 (the private-address refusal named the French « Réglages » on an English phone, and its detail line
 * had to be scrolled sideways), FX111 item 5 (GitPanel large-text threshold) and NICE-2 (« lun. 07:00 » kept together).
 * Each test fails on 446a3d63.
 */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Fx111bTest : ScreenshotBase() {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val refusal: String get() = runCatching {
        McpDestination.pin("http://10.0.0.1/mcp", allowPrivate = false) { listOf(InetAddress.getByName("10.0.0.1")) }
    }.exceptionOrNull()!!.message!!

    @Test fun coreRefusalNamesSettingsNotReglages() {
        assertFalse(refusal, refusal.contains("Réglages"))
        assertTrue(refusal, refusal.contains("Settings"))
        assertTrue("the screens must recognise the refusal", McpDestination.findPrivateRefusal("MCP x: $refusal") != null)
    }

    @Test fun everyLocaleNamesItsOwnSettingsScreen() {
        for (tag in listOf("en", "fr", "es", "ar", "hi", "ru", "zh")) {
            val conf = Configuration(ctx.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            val res = ctx.createConfigurationContext(conf).resources
            val settings = res.getString(R.string.settings_title)
            val text = res.getString(R.string.mcp_refused_private, "nas.local", "10.0.0.1", settings)
            assertTrue("$tag: $text", text.contains(settings) && text.contains("nas.local") && text.contains("10.0.0.1"))
            if (tag != "fr") assertFalse("$tag names the French screen: $text", text.contains("Réglages"))
            if (tag != "en") assertFalse("$tag left in English: $text", text.contains("resolves to"))
        }
    }

    /** French phone: the details box shows the French sentence, naming « Réglages », wrapped over several lines. */
    @Test fun refusalDetailIsLocalizedAndWraps() {
        val msg = refusal
        compose.setContent {
            ScreenshotFrame(false) { ToolErrorNote(ToolError(ToolErrorKind.OTHER, msg, detail = msg), title = ctx.getString(R.string.d6_mcp_test_failed), wrapDetail = true) }
        }
        compose.onNodeWithText(ctx.getString(R.string.d6_details)).performClick()
        compose.waitForIdle()
        val node = compose.onNodeWithText("pointe vers une adresse privée", substring = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val text = layouts.first().layoutInput.text.text
        assertTrue(text, text.contains("Réglages") && !text.contains("resolves to"))
        assertTrue("detail must wrap, got ${layouts.first().lineCount} line(s)", layouts.first().lineCount > 1)
    }

    /** RV-FX111b SHOULD-3: Git and hooks details are command output and keep their one-line sideways scroll (no wrap). */
    @Test fun gitDetailKeepsSidewaysScroll() {
        val out = "fatal: unable to access 'https://github.com/outlaw-ci/a-rather-long-repository-name.git/': Could not resolve host: github.com"
        compose.setContent { ScreenshotFrame(false) { ToolErrorNote(ToolError(ToolErrorKind.OTHER, "push", detail = out)) } }
        compose.onNodeWithText(ctx.getString(R.string.d6_details)).performClick()
        compose.waitForIdle()
        val node = compose.onNodeWithText("fatal: unable to access", substring = true).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals("a Git detail must stay on one scrolling line", 1, layouts.first().lineCount)
    }

    /** RV-FX111b SHOULD-1: the « Dernière erreur » cell of a server page shows the refusal in the phone's language too. */
    @Test fun lastErrorCellIsLocalized() {
        val server = McpServer("nas", "nas", McpTransport.HTTP, url = "http://10.0.0.1/mcp", status = McpStatus.ERROR, lastError = "MCP nas: $refusal")
        compose.setContent {
            ScreenshotFrame(false) { McpServerPage(server = server, testing = false, lastTest = null, onBack = {}, onTest = {}, onEdit = {}, onDelete = {}) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("pointe vers une adresse privée", substring = true).assertExists()
        assertTrue("English left in the cell", compose.onAllNodesWithText("Settings", substring = true).fetchSemanticsNodes().isEmpty())
    }

    /** Item 5: large text starts at exactly 1.3 everywhere, GitPanel included (it used `> 1.3f`). */
    @Test fun largeTextStartsAtExactly13() {
        var at13 = false
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) { at13 = isLargeText() }
        }
        compose.waitForIdle()
        assertTrue(at13)
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val strict = Regex("""fontScale\s*>\s*1\.3f?""")
        val offenders = root.walkTopDown().filter { it.extension == "kt" && strict.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals("screens with their own strict large-text threshold", emptyList<String>(), offenders)
    }

    /** NICE-2: « Prochaine : lun. 07:00 » never breaks between the day and the time. */
    @Test fun nextRunKeepsDayAndTimeTogether() {
        val t = "lun. 07:00".keepTogether()
        assertEquals("lun.\u00A007:00", t)
        val line = ctx.getString(R.string.autonomy_schedule_next, t)
        assertTrue(line, line.endsWith("lun.\u00A007:00"))
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui/OutlawAutonomyCard.kt").readText()
        assertTrue("the card must use keepTogether() for the next run", src.contains("autonomy_schedule_next, ui.formatTime(it).keepTogether()"))
    }

    /** DR-FX111d MUST-1: the Arabic refusal detail (CodeBlock wrap = true) reads right to left and sits on the start (right) edge; a Git detail stays LTR. */
    @Test fun arabicWrappedDetailReadsRightToLeft() {
        val ar = "يشير nas إلى عنوان خاص أو محلي (10.0.0.1)"
        val git = "fatal: could not resolve host"
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    androidx.compose.foundation.layout.Column {
                        Box(Modifier.width(320.dp)) { CodeBlock(ar, wrap = true) }
                        Box(Modifier.width(320.dp)) { CodeBlock(git) }
                    }
                }
            }
        }
        compose.waitForIdle()
        fun layout(text: String): TextLayoutResult {
            val n = compose.onNodeWithText(text).fetchSemanticsNode()
            val l = mutableListOf<TextLayoutResult>(); n.config[SemanticsActions.GetTextLayoutResult].action?.invoke(l); return l.first()
        }
        assertEquals("Arabic detail paragraph must resolve RTL", ResolvedTextDirection.Rtl, layout(ar).getParagraphDirection(0))
        val arNode = compose.onNodeWithText(ar).fetchSemanticsNode()
        val gitNode = compose.onNodeWithText(git).fetchSemanticsNode()
        assertEquals("Git detail stays LTR", ResolvedTextDirection.Ltr, layout(git).getParagraphDirection(0))
        assertTrue("Arabic detail must sit on the right (start) edge, right of the LTR Git line: ar=${arNode.boundsInRoot} git=${gitNode.boundsInRoot}",
            arNode.boundsInRoot.right > gitNode.boundsInRoot.right && arNode.boundsInRoot.left > gitNode.boundsInRoot.left)
    }
}
