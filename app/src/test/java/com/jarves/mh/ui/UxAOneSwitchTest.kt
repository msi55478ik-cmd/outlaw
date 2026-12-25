package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.design.ios.OutlawSwitchColors
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * UxA P2 (DA #37, #13, #8): the one [OutlawSwitch], on its real code. It is its own Switch-role target 48 dp tall and
 * flips on a tap; drawn without a callback it adds no second target (the row owns the click); its off ring is ≥ 3:1
 * against every cell it sits on (white, #1C1C1E, #2C2C2E, black).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr")
class UxAOneSwitchTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    @Test
    fun tapFlipsItAndTheTargetIsASwitch48dpTall() {
        compose.setContent {
            PocketTheme {
                var on by remember { mutableStateOf(false) }
                OutlawSwitch(checked = on, onCheckedChange = { on = it }, modifier = Modifier.testTag("sw"), contentDescription = "Mode Sobre")
            }
        }
        val node = compose.onNodeWithTag("sw")
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        node.assertHeightIsAtLeast(48.dp)
        node.performClick()
        compose.waitForIdle()
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
    }

    @Test
    fun withoutACallbackItIsDrawnOnly() {
        compose.setContent { PocketTheme { OutlawSwitch(checked = true, onCheckedChange = null) } }
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
    }

    @Test
    fun offRingReadsAtThreeToOneOnEveryCell() {
        fun ratio(a: Color, b: Color): Float {
            val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (hi + 0.05f) / (lo + 0.05f)
        }
        val cells = listOf(Color.White, Color(0xFF1C1C1E), Color(0xFF2C2C2E), Color.Black, Color(0xFF1C1C21), Color(0xFF25252B))
        val rings = mutableMapOf<Boolean, Color>()
        compose.setContent {
            PocketTheme(themeMode = AppThemeMode.LIGHT) { rings[false] = OutlawSwitchColors.offRing(com.jarves.mh.ui.theme.OutlawTheme.colors) }
            PocketTheme(themeMode = AppThemeMode.DARK) { rings[true] = OutlawSwitchColors.offRing(com.jarves.mh.ui.theme.OutlawTheme.colors) }
        }
        compose.waitForIdle()
        assertEquals(2, rings.size)
        for (ring in rings.values) for (cell in cells) assertTrue("ring $ring on $cell: ${ratio(ring, cell)}", ratio(ring, cell) >= 3f)
    }
}
