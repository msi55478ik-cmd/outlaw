package com.jarves.mh.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX2 (DR-UXA MUST 11, E6): the real OutlawProgressBar and its caption. */
@RunWith(AndroidJUnit4::class)
class UxAProgressBarTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun fillIsClamped() {
        assertEquals(0f, progressFill(Float.NaN))
        assertEquals(0f, progressFill(-1f))
        assertEquals(1f, progressFill(3f))
        assertEquals(0.41f, progressFill(0.41f))
    }

    @Test fun frenchCaptionPercentThenBytes() {
        val s = progressCaption(88f / 212f, "88 Mo sur 212 Mo", " \u00b7 ", Locale.FRANCE)
        assertTrue(s, s.startsWith("42") && s.contains("%") && s.endsWith(" \u00b7 88 Mo sur 212 Mo"))
        assertTrue("a non-breaking space before %: $s", s.contains("\u202f%") || s.contains("\u00a0%"))
    }

    @Test fun readAsAProgressBar() {
        compose.setContent { OutlawProgressBar(0.5f, fill = Color.Red) }
        val info = compose.onNodeWithTag(PROGRESS_BAR_TAG).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0.5f, info.current)
        assertEquals(4f, PROGRESS_BAR_HEIGHT.value)
    }
}
