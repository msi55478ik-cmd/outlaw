package com.jarves.mh.ui

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.2 audit 3 A3-8 (Guest 2:47 PM): the keys bar scrolled sideways, so « → » sat past the edge and there was no
 * Ctrl+C key. Every key is now on screen at 360 dp (two Termux rows, no sideways scroll), « ^C » interrupts in one tap,
 * and « uname -a » left the shortcuts.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022dTerminalKeysTest {
    @get:Rule val compose = createComposeRule()

    private fun terminal(running: Boolean, onInterrupt: () -> Unit = {}) = compose.setContent {
        ScreenshotFrame(false) {
            TerminalScreen(lines = emptyList(), isRunning = running, onRun = {}, onInterrupt = onInterrupt, onClear = {}, onToggleTheme = {}, themeMode = AppThemeMode.LIGHT)
        }
    }

    @Test fun ctrlCInterruptsInOneTap() {
        var stops = 0
        terminal(running = true) { stops++ }
        compose.onNodeWithContentDescription("Interrompre (Ctrl+C)").performClick()
        assertEquals(1, stops)
    }

    @Test fun everyKeyIsInsideTheScreen() {
        terminal(running = false)
        val width = compose.onRoot().fetchSemanticsNode().boundsInRoot.right
        val keys = compose.onAllNodes(SemanticsMatcher("terminal key") { n ->
            n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(TERMINAL_KEY_TAG) == true
        }, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue("keys: ${keys.size}", keys.size >= 12)
        keys.forEach { k ->
            assertTrue("${k.config.getOrNull(SemanticsProperties.TestTag)} cut at the edge: ${k.boundsInRoot}", k.boundsInRoot.left >= 0f && k.boundsInRoot.right <= width + 0.5f)
            assertTrue("${k.config.getOrNull(SemanticsProperties.TestTag)} under 48 dp", k.size.width >= 48 * 2 - 1 && k.size.height >= 48 * 2 - 1)
        }
        listOf("→", "←", "^C").forEach { label -> assertTrue(label, keys.any { it.config.getOrNull(SemanticsProperties.TestTag) == TERMINAL_KEY_TAG + label }) }
    }

    @Test fun unameLeftTheShortcuts() {
        val src = listOf(java.io.File("src/main/java/com/jarves/mh/ui/TerminalScreen.kt"), java.io.File("app/src/main/java/com/jarves/mh/ui/TerminalScreen.kt")).first { it.isFile }.readText()
        assertFalse(src.contains("\"uname -a\""))
    }
}
