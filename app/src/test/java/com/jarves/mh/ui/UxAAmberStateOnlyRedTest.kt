package com.jarves.mh.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.design.ios.OutlawTab
import com.jarves.mh.ui.design.ios.OutlawTabBar
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UxA P4 (DA E2, #12), red-first on 3f049946 with the old API only: amber is a state (needs you, running, pending,
 * warning), never decoration. (1) Real code: the floating tab bar draws the selected tab in textPrimary, the others
 * in textSecondary (on 3f049946 the selected tab was accentText on an amber lens). (2) Source guard over the real main
 * sources: no button filled with the accent and no accent border (cards, choice rows, text-field focus); the primary
 * button is black / white (primary / onPrimary).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UxAAmberStateOnlyRedTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    private fun textColor(label: String): Color {
        val node = compose.onNodeWithText(label).fetchSemanticsNode()
        val out = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(out)
        return out.first().layoutInput.style.color
    }

    private fun assertTabColours(mode: AppThemeMode) {
        var primary = Color.Unspecified
        var secondary = Color.Unspecified
        var accentText = Color.Unspecified
        val tabs = listOf(OutlawTab("projects", "Projets", Icons.Default.Home), OutlawTab("settings", "Réglages", Icons.Default.Settings))
        compose.setContent {
            PocketTheme(themeMode = mode) {
                primary = OutlawTheme.colors.textPrimary
                secondary = OutlawTheme.colors.textSecondary
                accentText = OutlawTheme.colors.accentText
                OutlawTabBar(tabs = tabs, selectedKey = "settings", onSelect = {})
            }
        }
        compose.waitForIdle()
        assertEquals("$mode selected tab colour (accentText = $accentText)", primary, textColor("Réglages"))
        assertEquals("$mode other tab colour", secondary, textColor("Projets"))
    }

    @Test fun selectedTabIsTextPrimaryLight() = assertTabColours(AppThemeMode.LIGHT)

    @Test fun selectedTabIsTextPrimaryDark() = assertTabColours(AppThemeMode.DARK)

    @Test
    fun noAccentButtonFillOrAccentBorderInTheApp() {
        val root = File("src/main/java")
        assertTrue("run from the app module: ${root.absolutePath}", root.isDirectory)
        val rx = Regex("""(BorderStroke\(|\.border\(|containerColor *=|checkedColor *=|focusedBorderColor *=).*\.accent\b""")
        val hits = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (rx.containsMatchIn(line)) "${f.path}:${i + 1}" else null }
        }.toList()
        assertEquals("amber used as decoration (button fill / border): $hits", emptyList<String>(), hits)
    }
}
