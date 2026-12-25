package com.jarves.mh.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.ui.v021.AUTO_MODE_CHIP_TAG
import com.jarves.mh.ui.v021.AutoModeChip
import com.jarves.mh.ui.v021.AutoModeState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.1: « Auto » is always visible above the composer and one tap turns it off. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021AutoChipTest {
    @get:Rule val compose = createComposeRule()

    @Test fun autoShowsAnEmeraldChipThatTurnsItOffInOneTap() {
        var off = 0
        compose.setContent { ScreenshotFrame(false) { AutoModeChip(AutoModeState(ApprovalChoice.AUTO) { if (it == ApprovalChoice.PRUDENT) off++ }) } }
        compose.onNodeWithTag(AUTO_MODE_CHIP_TAG).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, off)
    }

    @Test fun prudentAndPlanShowNothing() {
        listOf(ApprovalChoice.PRUDENT, ApprovalChoice.PLAN).forEach { choice ->
            val rule = choice
            assertEquals(false, com.jarves.mh.ui.v021.autoChipShown(rule))
        }
        assertEquals(true, com.jarves.mh.ui.v021.autoChipShown(ApprovalChoice.LIBRE))
        var picked: ApprovalChoice? = null
        compose.setContent { ScreenshotFrame(false) { AutoModeChip(AutoModeState(ApprovalChoice.PRUDENT) { picked = it }) } }
        compose.onAllNodesWithTag(AUTO_MODE_CHIP_TAG).assertCountEquals(0)
        // The quiet shield: Auto is opt-in from its menu.
        compose.onNodeWithTag(com.jarves.mh.ui.v021.SHIELD_CHIP_TAG).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("Auto").performClick()
        assertEquals(ApprovalChoice.AUTO, picked)
    }
}
