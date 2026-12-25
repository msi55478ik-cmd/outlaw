package com.jarves.mh.ui.f5

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.MyAgentsActions
import com.jarves.mh.ui.myagents.MyAgentsScreen
import com.jarves.mh.ui.myagents.MyAgentsUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** AUDIT A P1 #19: a « profile » silhouette (read « Retour à Outlaw ») that only went back. Red on beta 3: no « ‹ Outlaw ». */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5AgentsBackTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun theAgentsListHasTheStandardBackLink() {
        var back = 0
        compose.setContent { ScreenshotFrame(false) { MyAgentsScreen(MyAgentsUi(), MyAgentsActions(onBack = { back++ })) } }
        compose.onNodeWithContentDescription("Retour à Outlaw").assertDoesNotExist()
        compose.onNodeWithContentDescription("Outlaw").performClick() // r9: the round ‹ (R9Test)
        assertEquals(1, back)
    }
}
