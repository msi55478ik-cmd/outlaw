package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.AgentShape
import com.jarves.mh.outlaw.agents.FaceShape
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * OUTLAW 0.2.0 audit A2 (Guest's Stitch review 31 oct., Todd's rule « une forme unique par agent ») : Rétro-ingénierie has
 * its own flat shape — a soft diamond — that no mascot, no clay shape and no face-editor shape uses; nothing offers it.
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class RetroShape020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val retro = PersonalAgent(id = "r", name = "Rétro-ingénierie", role = "Analyse", glyph = "BINARY", hue = "GRAPHITE", brain = AgentLook.RETRO_BRAIN)

    @Test fun sevenBuiltInLooksSevenShapes() {
        val look = AgentLook.of(retro)
        assertTrue(look.retro)
        assertEquals("no picker offers it: the clay shapes stay three", 3, AgentShape.entries.size)
        assertTrue("no editor shape is a diamond", FaceShape.entries.none { it.name.contains("DIAMOND") })
        assertEquals(6, AgentMascot.entries.size)
    }

    @Test fun itIsADiamondNotAPillNotADisc() {
        fun region(path: androidx.compose.ui.graphics.Path) = android.graphics.Region().apply {
            setPath(path.asAndroidPath(), android.graphics.Region(0, 0, 100, 100))
        }
        val retro = region(com.jarves.mh.ui.agents.retroDiamondPath(100f, 50f, 48f))
        val astra = region(com.jarves.mh.ui.agents.mascotBodyPath(AgentMascot.ASTRA, 100f, 50f, 48f))
        val disc = region(com.jarves.mh.ui.agents.clayShapePath(AgentShape.CIRCLE, 100f, 50f, 48f))
        assertTrue("the body fills the middle", retro.contains(50, 60))
        assertTrue("its tip reaches high", retro.contains(50, 10))
        // The corner region a pill and a disc both cover is empty on a diamond.
        assertTrue(astra.contains(22, 26) && disc.contains(22, 26))
        assertFalse(retro.contains(22, 26))
        compose.setContent { ScreenshotFrame(false) { Box(Modifier.background(Color.White)) { AgentAvatar(retro_agent, 100.dp) } } }
        compose.waitForIdle()
    }

    private val retro_agent get() = retro
}
