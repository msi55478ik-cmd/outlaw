package com.jarves.mh.ui.f5

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentGroup
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.myagents.AgentGroupActions
import com.jarves.mh.ui.myagents.AgentGroupScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** AUDIT A P2 #48: the agent task ↑ button was a 40 dp target. Red on beta 3: 40 dp. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class F5TouchTargetsTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun theTaskSendButtonIs48dp() {
        val send = ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.v2_agent_send)
        compose.setContent { ScreenshotFrame(false) { AgentGroupScreen(AgentGroup("g", "G", emptyList()), emptyList(), AgentGroupActions()) } }
        compose.onNodeWithContentDescription(send).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }
}
