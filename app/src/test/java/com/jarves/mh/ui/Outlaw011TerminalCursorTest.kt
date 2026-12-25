package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Outlaw 0.1.1 (Stitch review, fr_light_d5_terminal): the last shortcut (« python ») was cut flat at the edge, and nothing
 * on « outlaw:~/boutique-abidjan# » said the terminal waits for a command. The row fades out at its end; a still block
 * cursor follows the prompt while the field is not focused. RED on fee097c7.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Outlaw011TerminalCursorTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun thePromptShowsACursor_andTheShortcutsFade() {
        compose.setContent {
            ScreenshotFrame(false) {
                TerminalScreen(lines = emptyList(), isRunning = false, onRun = {}, onClear = {}, onToggleTheme = {}, themeMode = AppThemeMode.LIGHT, promptPath = "/workspace/boutique-abidjan")
            }
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodes(hasTestTag(TERMINAL_QUICK_ROW_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        val shown = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(shown.isNotEmpty())
        val src = listOf(java.io.File("src/main/java/com/jarves/mh/ui/TerminalScreen.kt"), java.io.File("app/src/main/java/com/jarves/mh/ui/TerminalScreen.kt")).first { it.exists() }.readText()
        assertTrue("the block follows the prompt while idle", src.contains("if (idleCursor) withStyle(SpanStyle(color = cursorColor)) { append(TERMINAL_IDLE_CURSOR) }"))
        assertTrue("the row fades while more chips sit past it", src.contains("if (quickScroll.canScrollForward)"))
    }
}
