package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentStatusReactions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.7 polish (root review 20:10Z): the reaction badges 👀 ✅ ❌ ✋ 💬 rendered as « ·· » / « … » in light mode. They are
 * real colour emoji now — bundled images (Noto Emoji, Apache-2.0), 18–20 dp in a surface chip with a hairline — identical in
 * light, dark and Arabic, whatever font the phone (or the test machine) carries. The pixels are read, not assumed.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
abstract class V027EmojiBadgeTest(private val variant: String, private val dark: Boolean) {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val order = listOf(AgentStatusReactions.SEEN, AgentStatusReactions.WORKING, AgentStatusReactions.WAITING, AgentStatusReactions.DONE, AgentStatusReactions.FAILED)

    @Test fun statusBadges_areRealColourEmoji() {
        compose.setContent {
            ScreenshotFrame(dark) {
                Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) { order.forEach { ReactionBadge(it, "Jules") } }
            }
        }
        compose.waitForIdle()
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/outputs/roborazzi/${variant}_v027_badges.png",
            com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
        val glyphs = compose.onAllNodes(hasTestTag(com.jarves.mh.ui.v027.V027_EMOJI_IMAGE_TAG), useUnmergedTree = true)
        assertEquals("each status reaction is drawn as a colour emoji image, not as a font glyph", order.size, glyphs.fetchSemanticsNodes().size)
        val density = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode().layoutInfo.density.density
        order.forEachIndexed { i, e ->
            val node = glyphs[i]
            val w = node.fetchSemanticsNode().size.width / density
            assertTrue("$e is 18–20 dp (was $w)", w in 17.5f..20.5f)
            // Robolectric's captureToImage times out here; Roborazzi writes the node's real pixels, read back with ImageIO.
            val file = java.io.File("build/outputs/roborazzi/${variant}_v027_emoji_$i.png")
            node.captureRoboImage(file.path, com.github.takahirom.roborazzi.RoborazziOptions(taskType = com.github.takahirom.roborazzi.RoborazziTaskType.Record))
            val img = android.graphics.BitmapFactory.decodeFile(file.path)
            val px = object { val width = img.width; val height = img.height }
            var inked = 0; var colour = 0
            for (x in 0 until px.width) for (y in 0 until px.height) {
                val argb = img.getPixel(x, y)
                val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
                val hsv = FloatArray(3); android.graphics.Color.RGBToHSV(r, g, b, hsv)
                val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                if (hsv[1] > 0.35f && hsv[2] > 0.25f) colour++
                if ((hsv[1] > 0.35f && hsv[2] > 0.25f) || (!dark && lum < 0.45f) || (dark && lum > 0.75f)) inked++
            }
            val n = (px.width * px.height).toFloat()
            assertTrue("$e is drawn, not two dots (${inked / n})", inked / n > 0.06f)
            if (e in setOf(AgentStatusReactions.DONE, AgentStatusReactions.FAILED, AgentStatusReactions.WAITING)) assertTrue("$e is in colour (${colour / n})", colour / n > 0.2f)
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027EmojiBadgeLightTest : V027EmojiBadgeTest("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V027EmojiBadgeDarkTest : V027EmojiBadgeTest("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class V027EmojiBadgeArTest : V027EmojiBadgeTest("ar_light", false)
