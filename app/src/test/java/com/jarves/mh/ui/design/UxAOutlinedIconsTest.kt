package com.jarves.mh.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.theme.PocketTheme
import com.jarves.mh.ui.tools.ToolsTopBar
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * DRFIX6 (DR-UXA MUST 9): one outlined icon family. Every Material glyph in the app is the Outlined (or Lucide) one;
 * the only solid glyphs left are the media/run controls (play, pause, stop), drawn inside a filled button. Plus the real
 * tool-page top bar going back with « ‹ Retour ».
 */
@RunWith(AndroidJUnit4::class)
class UxAOutlinedIconsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val solidAllowed = setOf("Stop", "PlayArrow", "Pause", "StopCircle")

    @Test fun noFilledMaterialGlyphOutsideTheMediaControls() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val use = Regex("""Icons\.(Default|Filled|AutoMirrored\.Filled)\.([A-Za-z]+)""")
        val imp = Regex("""import androidx\.compose\.material\.icons\.(automirrored\.)?filled\.([A-Za-z]+)""")
        val offenders = root.walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            val s = f.readText()
            (use.findAll(s).map { it.groupValues[2] } + imp.findAll(s).map { it.groupValues[2] })
                .filter { it !in solidAllowed }.map { f.name + ":" + it }
        }.toList()
        assertEquals(emptyList<String>(), offenders)
    }

    /** DRFIX8 (DR-DRFIX6 M1): the glyphs that replace Material's solid ones are real strokes at the one Lucide width, no fill. */
    @Test fun theReplacementGlyphsAreStrokesOfOneWidth() {
        val glyphs = listOf(
            OutlawIcons.Leaf, OutlawIcons.Gauge, OutlawIcons.ChartColumn, OutlawIcons.Server, OutlawIcons.Compass, OutlawIcons.Bug,
            OutlawIcons.Pencil, OutlawIcons.Download, OutlawIcons.Upload, OutlawIcons.RefreshCw, OutlawIcons.Globe, OutlawIcons.Mic,
        )
        val width = com.jarves.mh.ui.theme.OutlawSizes.iconStroke(20)
        for (g in glyphs) {
            val paths = g.root.filterIsInstance<androidx.compose.ui.graphics.vector.VectorPath>()
            assertTrue(g.name, paths.isNotEmpty())
            for (p in paths) {
                assertEquals(g.name, null, p.fill)
                assertEquals(g.name, width, p.strokeLineWidth)
            }
        }
    }

    @Test fun aToolPageGoesBackWithTheBackLink() {
        var back = 0
        compose.setContent { PocketTheme { ToolsTopBar("Git", onBack = { back++ }) } }
        compose.waitForIdle()
        compose.onNodeWithText(compose.activity.getString(R.string.d6_back)).performClick()
        compose.runOnIdle { assertTrue(back == 1) }
    }
}
