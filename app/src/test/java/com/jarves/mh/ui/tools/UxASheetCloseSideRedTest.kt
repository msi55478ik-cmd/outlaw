package com.jarves.mh.ui.tools

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.sheets.LocalInOutlawSheet
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * UXA DS-E #44 (DESIGN_AUDIT #44): the sheet close × is on the same side everywhere — the right. Git, Android and the
 * MCP project page put it on the LEFT through ToolsTopBar (Fichiers, Aperçu, Terminal on the right). Renders the real
 * ToolsTopBar inside a sheet and measures where the × lands. RED on 3f049946.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxASheetCloseSideRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test
    fun toolsTopBarInASheetClosesOnTheRight() {
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalInOutlawSheet provides true) { ToolsTopBar("Git", onBack = {}) }
            }
        }
        val close = ApplicationProvider.getApplicationContext<android.content.Context>().getString(R.string.s3_sheet_close)
        val width = compose.onRoot().fetchSemanticsNode().size.width
        val box = compose.onNodeWithContentDescription(close, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("× at x=${box.left} of $width: must be on the right half", box.left > width / 2f)
    }
}
