package com.jarves.mh.ui.poste

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ACTIVITY_INDICATOR_TAG
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX2 (DR-UXA MUST 10): the real Poste row mark of a running mission is the app's one activity indicator. */
@RunWith(AndroidJUnit4::class)
class UxAPosteRunningDotsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun runningShowsTheThreeDots() {
        compose.setContent { ScreenshotFrame(dark = false) { ToneMark(RowTone.Running) } }
        compose.onNodeWithTag(ACTIVITY_INDICATOR_TAG).assertExists()
    }

    @Test fun otherTonesDoNot() {
        compose.setContent { ScreenshotFrame(dark = false) { ToneMark(RowTone.Success) } }
        compose.onNodeWithTag(ACTIVITY_INDICATOR_TAG).assertDoesNotExist()
    }
}
