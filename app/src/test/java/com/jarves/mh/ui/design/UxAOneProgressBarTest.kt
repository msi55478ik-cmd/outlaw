package com.jarves.mh.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX6 (DR-DRFIX N2): the real shared progress block, and no determinate Material bar left anywhere in the app. */
@RunWith(AndroidJUnit4::class)
class UxAOneProgressBarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theCaptionSitsOnItsOwnLineUnderTheBar() {
        compose.setContent { PocketTheme { OutlawProgress(0.42f, "Installation · 42 %") } }
        compose.waitForIdle()
        val bar = compose.onNodeWithTag(PROGRESS_BAR_TAG)
        val info = bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0.42f, info.current, 0.001f)
        val barBounds = bar.getUnclippedBoundsInRoot()
        val captionBounds = compose.onNodeWithText("Installation · 42 %").getUnclippedBoundsInRoot()
        assertTrue("caption under the bar", captionBounds.top >= barBounds.bottom)
    }

    @Test fun noDeterminateMaterialBarIsLeft() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val offenders = root.walkTopDown().filter { it.extension == "kt" }.filter { f ->
            val s = f.readText()
            "LinearProgressIndicator(progress =" in s || Regex("LinearProgressIndicator\\(\\s*progress\\s*=").containsMatchIn(s)
        }.map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
    }
}
