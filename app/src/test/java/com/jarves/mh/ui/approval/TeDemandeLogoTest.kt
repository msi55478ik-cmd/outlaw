package com.jarves.mh.ui.approval

import androidx.compose.ui.graphics.toArgb
import android.graphics.BitmapFactory
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 4.6.1 (Guest 2026-10-30 « tu as laissé l’ancien logo »): the « Outlaw te demande » header shows the current A mark
 * (open ring + emerald dot, design.OutlawLogo), not the old « Invite » slash-and-block glyph — and no copy of that old
 * mark is left anywhere in the app's sources or resources.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class TeDemandeLogoTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun headerLogoPixels(dark: Boolean): IntArray {
        compose.setContent { ScreenshotFrame(dark) { TeDemandeCard(TeDemandeSamples.shell, FakeApprovalPort(), reduceMotion = true) } }
        compose.waitForIdle()
        val f = File("build/tmp/te-demande-logo/header_${if (dark) "dark" else "light"}.png")
        compose.onNodeWithTag(TE_DEMANDE_LOGO_TAG, useUnmergedTree = true)
            .captureRoboImage(f.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        val b = requireNotNull(BitmapFactory.decodeFile(f.path)) { "no capture of the header logo" }
        return IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    }

    private fun Int.r() = (this shr 16) and 0xFF
    private fun Int.g() = (this shr 8) and 0xFF
    private fun Int.b() = this and 0xFF
    /** Emerald-ish (#10B981 dark / #059669 light): green clearly above red and blue. */
    // 0.2.5: the dot is the spatial accent, C « Bleu NASA » (Guest's pick): #8BA6CA on dark, #0B3D91 on light.
    private fun emerald(px: IntArray, dark: Boolean): Int {
        val want = com.jarves.mh.ui.obsidian.OutlawLogoGeometry.dot(dark).toArgb()
        return px.count { kotlin.math.abs(it.r() - want.r()) < 40 && kotlin.math.abs(it.g() - want.g()) < 40 && kotlin.math.abs(it.b() - want.b()) < 40 }
    }

    @Test fun headerShowsTheRingLogoWithItsEmeraldDotInDark() {
        assertTrue("dark: the A mark's emerald dot is in the header", emerald(headerLogoPixels(dark = true), true) >= 12)
    }

    @Test fun headerShowsTheEmeraldDotInLightToo() {
        assertTrue("light: the A mark's emerald dot is in the header", emerald(headerLogoPixels(dark = false), false) >= 12)
    }

    @Test fun theHeaderDrawsOutlawLogoAndNoOldMarkIsLeftInTheApp() {
        val card = File(main, "java/com/jarves/mh/ui/approval/TeDemandeCard.kt").readText()
        assertTrue("the header uses the brand mark", card.contains("OutlawLogo("))
        // The old « Invite v2 » mark: its path data, its Compose names, its « / + block » drawing.
        val oldMarks = listOf("M2.50 21L9.77 3", "M2.5 21L9.77 3", "InviteMark", "OutlawSlashMark", "Invite v2")
        val hits = main.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "xml", "json", "svg") }
            .flatMap { f -> oldMarks.filter { f.readText().contains(it) }.map { "${f.relativeTo(main)}: $it" } }
            .toList()
        assertEquals("no old logo mark left in the app", emptyList<String>(), hits)
    }
}
