package com.jarves.mh.ui.glass

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 0.2.2 A3-4 (Guest's audit 3, n°4): the pills, the composer and the floating button never sit on the diff. */
@RunWith(AndroidJUnit4::class)
class V022eOverlapTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theDiffStopsAboveThePillsAndUnderTheFloatingButton() {
        compose.setContent {
            PocketTheme { Box(Modifier.size(360.dp, 720.dp)) { BancScenePane(BancScene.PARTOUT, GlassTier.B_BLUR, running = false) } }
        }
        compose.waitForIdle()
        val content = compose.onNodeWithTag(BANC_CONTENT_TAG).getUnclippedBoundsInRoot()
        val bottom = compose.onNodeWithTag(BANC_BOTTOM_TAG).getUnclippedBoundsInRoot()
        assertTrue("diff ends at ${content.bottom}, pills start at ${bottom.top}", content.bottom <= bottom.top + 0.5.dp)
        assertTrue("diff starts under the floating button, was ${content.top}", content.top >= 68.dp - 0.5.dp)
    }
}
