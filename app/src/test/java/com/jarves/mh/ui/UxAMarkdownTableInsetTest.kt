package com.jarves.mh.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX2 (DR-UXA MUST 5): the real MarkdownText table, laid out in a 360 dp screen with the 16 dp content inset. */
@RunWith(AndroidJUnit4::class)
class UxAMarkdownTableInsetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val wide = "| Moteur | Prix / mois | Hors ligne | Remarque |\n|:---|---:|:---:|:---|\n" +
        "| Claude Code | 20 \u20ac | non | le plus solide pour un gros projet Android |\n" +
        "| DeepSeek Harness | 0 \u20ac | oui | exp\u00e9rimental |"

    @Test fun aWideTableStaysInsideTheInset() {
        compose.setContent {
            Box(Modifier.width(360.dp)) { MarkdownText(markdown = wide, modifier = Modifier.fillMaxWidth().padding(16.dp)) }
        }
        val b = compose.onNodeWithTag(TABLE_CONTAINER_TAG).getUnclippedBoundsInRoot()
        assertTrue("left edge at the inset, was ${b.left}", b.left >= 15.dp && b.left <= 17.dp)
        assertTrue("right edge inside the inset, was ${b.right}", b.right <= 345.dp)
    }

    @Test fun aNarrowTableHugsItsContent() {
        compose.setContent {
            Box(Modifier.width(360.dp)) {
                MarkdownText(markdown = "| A | B |\n|---|---|\n| 1 | 2 |", modifier = Modifier.fillMaxWidth().padding(16.dp))
            }
        }
        val b = compose.onNodeWithTag(TABLE_CONTAINER_TAG).getUnclippedBoundsInRoot()
        assertTrue("narrow table is not stretched to the full width, was ${b.right - b.left}", b.right - b.left < 200.dp)
    }

    @Test fun columnsMayGrowToAPhoneWidth() = assertTrue(TABLE_MAX_COLUMN >= 240.dp)
}
