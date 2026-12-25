package com.jarves.mh.ui.smartui

import androidx.compose.ui.graphics.Color
import com.jarves.mh.ui.design.ios.OutlawSwitchColors
import com.jarves.mh.ui.theme.ChaudDark
import com.jarves.mh.ui.theme.ChaudLight
import com.jarves.mh.ui.theme.GraphiteDark
import com.jarves.mh.ui.theme.GraphiteLight
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.0 audit A7 (Guest's Stitch review, 31 oct. 10:48: « le Switch ambre (Terrasse)… passerait en vert Outlaw »):
 * the agent's form card switch is the app's emerald in every palette — never amber.
 */
class SwitchEmerald020Test {
    @Test fun theFormCardUsesTheAppSwitch() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/smartui/SmartUiView.kt").readText()
        assertTrue(src.contains("OutlawSwitch("))
        assertTrue("no hand-made switch colours", !src.contains("checkedTrackColor"))
    }

    @Test fun onIsEmeraldEverywhere() {
        for (p in listOf(GraphiteLight, GraphiteDark, ChaudLight, ChaudDark)) {
            val on = OutlawSwitchColors.on(p)
            // 0.2.5 (Guest Nov 6): the app's one action colour is now the spatial accent, in every palette.
            assertTrue("$on is blue-dominant", on.blue > on.red && on.blue > on.green)
            assertEquals(com.jarves.mh.ui.theme.Spatial.accent(p.isDark), on)
        }
    }
}
