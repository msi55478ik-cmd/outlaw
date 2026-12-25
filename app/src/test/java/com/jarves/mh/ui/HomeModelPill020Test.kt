package com.jarves.mh.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.obsidian.PROJECT_PILL_TAG
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 audit A1: on the empty home the engine pill is there before the first message, and a tap opens the model sheet. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class HomeModelPill020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun theEnginePillOpensTheModelSheet() {
        var opened = 0
        compose.setContent { ScreenshotFrame(false) { Beta4EmptyHome(onModel = { opened++ }) } }
        compose.onNodeWithTag(PROJECT_PILL_TAG, useUnmergedTree = true).performClick()
        assertEquals(1, opened)
    }
}
