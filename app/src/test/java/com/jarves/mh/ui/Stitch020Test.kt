package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.ui.agents.MASCOT_TAG
import com.jarves.mh.ui.agents.retroMascotCache
import com.jarves.mh.ui.design.filledFieldColor
import com.jarves.mh.ui.design.ios.BOTTOM_EDGE_FADE
import com.jarves.mh.ui.design.ios.SHORT_BOTTOM_EDGE_FADE
import com.jarves.mh.ui.myagents.AgentLook
import com.jarves.mh.ui.myagents.AgentLookFigure
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 0.2.0 ST5 / ST7 / ST8 — the three Stitch fixes still open after the audit (STITCH_AUDIT.md). RED before them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Stitch020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun src(rel: String) = listOf(File("src/main/java/com/jarves/mh/$rel"), File("app/src/main/java/com/jarves/mh/$rel")).first { it.exists() }.readText()

    // ST5: Réglages fades out over 12 dp above its search (not 56), and the capsule sits on the solid page colour.
    @Test fun settingsHasAShortCleanEdgeAboveTheSearch() {
        assertTrue(SHORT_BOTTOM_EDGE_FADE <= 12.dp)
        assertTrue("the other pages keep their fade", BOTTOM_EDGE_FADE > SHORT_BOTTOM_EDGE_FADE)
        assertTrue(src("ui/SettingsScreen.kt").contains("bottomEdgeFade = com.jarves.mh.ui.design.ios.SHORT_BOTTOM_EDGE_FADE"))
        val search = src("ui/settings/SettingsSearch.kt")
        assertFalse("no veil gradient behind the capsule", search.contains("verticalGradient"))
        assertTrue(search.contains(".background(page)"))
        val nav = src("ui/design/ios/Navigation.kt")
        assertTrue(nav.contains("val total = zone + bottomEdgeFade") && nav.contains("(bottomEdgeFade / total)"))
    }

    // ST7: Rétro-ingénierie is drawn by the live mascot (floats and blinks), as its own diamond, not the still figure.
    @Test fun retroIsTheLiveMascot() {
        compose.setContent { ScreenshotFrame(false, true) { AgentLookFigure(AgentLook.RETRO_LOOK, 64.dp) } }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodes(hasTestTag(MASCOT_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        val look = src("ui/myagents/AgentLook.kt")
        val branch = look.substringAfter("look.retro ->").substringBefore("m != null")
        assertTrue(branch, branch.contains("Mascot(") && branch.contains("retroColor ="))
        assertFalse(branch.contains("ClayFigure("))
    }

    @Test fun retroCacheIsTheDiamondWithItsEyesInside() {
        val base = androidx.compose.ui.graphics.Color(0xFF5B5F66)
        val c = retroMascotCache(AgentMascot.ASTRA, base, 100f, 100f, dark = false)
        val b = c.figure.outline.getBounds()
        // A diamond: taller than wide, its tip high, its centre filled; the eyes sit within its outline.
        assertTrue(b.height > b.width * 0.95f)
        assertTrue(b.top < 20f)
        assertEquals(base, c.figure.color)
        assertTrue(c.figure.face.x in b.left..b.right && c.figure.face.y in b.top..b.bottom)
        assertNotEquals(base, retroMascotCache(AgentMascot.ASTRA, base, 100f, 100f, dark = true).figure.color)
    }

    // ST8: the agent form's « Nom » field is a filled grey block with no outline (a red one only on an error).
    @Test fun theFormFieldIsFilledWithNoBorder() {
        val form = src("ui/smartui/SmartUiView.kt")
        assertTrue(form.substringAfter("com.jarves.mh.ui.design.OutlawTextField(").substringBefore("SmartUi.FieldKind.CHOICE").contains("filled = true"))
        val field = src("ui/design/OutlawComponents.kt").substringAfter("fun OutlawTextField(").substringBefore("// Cards")
        assertTrue(field, field.contains("if (filled && !isError) Modifier else Modifier.border("))
        assertTrue(field.contains(".background(fieldFill, shape)"))
        assertNotEquals(filledFieldColor(false), filledFieldColor(true))
    }
}
