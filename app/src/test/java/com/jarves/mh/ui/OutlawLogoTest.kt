package com.jarves.mh.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.obsidian.LOGO_TAG
import com.jarves.mh.ui.obsidian.ObsidianIdleHero
import com.jarves.mh.ui.obsidian.OutlawLogoGeometry
import com.jarves.mh.ui.obsidian.OutlawLogoMark
import com.jarves.mh.ui.obsidian.SPECULAR_FROM_DEG
import com.jarves.mh.ui.obsidian.SPECULAR_SWEEP_DEG
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * beta2 logo (Guest 2026-10-24, option A): the home's « Que construit-on ? » shows the ring + satellite dot drawn live
 * (no « /▮ » glyph left), idle and busy differ (emerald → amber sweep only when busy), reduced motion is the still A
 * mark, and the launcher icon is the adaptive A icon with its monochrome layer and a monochrome notification icon.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class OutlawLogoTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun pixels(name: String): IntArray {
        val f = File("build/tmp/logo-test/$name.png")
        compose.onNodeWithTag(LOGO_TAG).captureRoboImage(f.path, RoborazziOptions(taskType = RoborazziTaskType.Record))
        val b = requireNotNull(BitmapFactory.decodeFile(f.path)) { "no capture for $name" }
        val out = IntArray(b.width * b.height)
        b.getPixels(out, 0, b.width, 0, 0, b.width, b.height)
        return out
    }

    private fun Int.r() = (this shr 16) and 0xFF
    private fun Int.g() = (this shr 8) and 0xFF
    private fun Int.b() = this and 0xFF
    /** Amber-ish (#F59E0B / #D97706 and the warm half of the sweep): red high, green mid, blue low. */
    private fun amberCount(px: IntArray) = px.count { it.r() > 190 && it.g() in 95..200 && it.b() < 90 }
    /** 0.2.5: the spatial dot, C « Bleu NASA » (#8BA6CA on dark): blue clearly above red. */
    private fun emeraldCount(px: IntArray) = px.count { it.b() > 180 && it.r() in 100..180 && it.g() in 130..200 && it.b() > it.r() + 40 }

    @Test fun homeShowsTheRingLogoAndNoSlashGlyph() {
        compose.setContent { ScreenshotFrame(true) { ObsidianIdleHero() } }
        compose.waitForIdle()
        compose.onNodeWithTag(LOGO_TAG).assertExists()
        val texts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text.trim() } }
        assertFalse("the old « / » glyph is gone from the home: $texts", texts.any { it == "/" || it.contains("▮") })
        assertTrue(texts.any { it.contains("Que construit-on") })
        // And in the sources: the home and the first-run welcome draw the new mark, never the old slash mark.
        listOf("java/com/jarves/mh/ui/obsidian/ObsidianHome.kt", "java/com/jarves/mh/ui/firstrun/FirstRunScreens.kt").forEach { rel ->
            val code = File(main, rel).readText()
            assertTrue(rel, code.contains("OutlawLogoMark("))
            assertFalse(rel, code.contains("OutlawSlashMark("))
        }
    }

    @Test fun idleIsTheAMarkAndBusyCarriesTheEmeraldToAmberSweep() {
        var busy by mutableStateOf(false)
        compose.setContent { ScreenshotFrame(true) { Box { OutlawLogoMark(96.dp, busy = busy) } } }
        compose.waitForIdle()
        assertEquals("IDLE", compose.onNodeWithTag(LOGO_TAG).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        val idle = pixels("idle_dark")
        assertTrue("idle shows the emerald dot", emeraldCount(idle) > 50)
        assertEquals("idle has no amber", 0, amberCount(idle))
        assertTrue("idle ring is white", idle.count { it.r() > 240 && it.g() > 240 && it.b() > 240 } > 500)
        busy = true
        compose.mainClock.advanceTimeBy(1_000) // past the 250 ms crossfade
        compose.waitForIdle()
        assertEquals("BUSY", compose.onNodeWithTag(LOGO_TAG).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        val running = pixels("busy_dark")
        assertTrue("busy ring carries amber", amberCount(running) > 200)
        assertTrue("busy ring keeps emerald", emeraldCount(running) > 200)
        assertTrue("busy ring is no longer white", running.count { it.r() > 240 && it.g() > 240 && it.b() > 240 } < 50)
    }

    @Test fun lightLockupIsDarkRingWithTheLightEmeraldDot() {
        compose.setContent { ScreenshotFrame(false) { Box { OutlawLogoMark(96.dp, busy = false) } } }
        compose.waitForIdle()
        val px = pixels("idle_light")
        assertTrue("#111113 ring", px.count { it.r() < 30 && it.g() < 30 && it.b() < 30 } > 500)
        assertTrue("#0B3D91 dot", px.count { it.b() in 125..165 && it.r() < 40 && it.g() in 45..80 } > 50)
        assertEquals(0xFF111113.toInt(), OutlawLogoGeometry.ring(dark = false).toArgb())
    }

    @Test fun reducedMotionIsTheStillAMarkEvenWhenBusy() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(LocalReducedMotion provides true) { Column { OutlawLogoMark(96.dp, busy = true) } }
            }
        }
        compose.mainClock.advanceTimeBy(300)
        val first = pixels("reduced_a")
        compose.mainClock.advanceTimeBy(700)
        val later = pixels("reduced_b")
        assertTrue("reduced motion: nothing moves", first.contentEquals(later))
        assertEquals("reduced motion: no sweep, style A", 0, amberCount(first))
        assertTrue(first.count { it.r() > 240 && it.g() > 240 && it.b() > 240 } > 500)
        compose.onRoot().assertExists()
    }

    @Test fun geometryFollowsTheSvgAndTheSpecularStaysOnTheRing() {
        // The arc's end point is the SVG path's end (452.96, 199.53); its start is (818.73, 428.09).
        fun at(deg: Float): Pair<Double, Double> {
            val a = Math.toRadians(deg.toDouble())
            return OutlawLogoGeometry.CX + OutlawLogoGeometry.RADIUS * cos(a) to OutlawLogoGeometry.CY + OutlawLogoGeometry.RADIUS * sin(a)
        }
        val (sx, sy) = at(OutlawLogoGeometry.START_DEG)
        assertEquals(818.73, sx, 0.5); assertEquals(428.09, sy, 0.5)
        val (ex, ey) = at(OutlawLogoGeometry.END_DEG)
        assertEquals(452.96, ex, 0.5); assertEquals(199.53, ey, 0.5)
        assertTrue("specular starts on the ring", SPECULAR_FROM_DEG > OutlawLogoGeometry.START_DEG)
        assertTrue("specular stops before the opening", SPECULAR_FROM_DEG + SPECULAR_SWEEP_DEG < OutlawLogoGeometry.END_DEG)
        // Busy colours: emerald → amber, light shades on Warm Paper.
        assertEquals(com.jarves.mh.ui.theme.SpatialAccents.C.darkAccent.toArgb(), OutlawLogoGeometry.busyFrom(true).toArgb())
        assertEquals(0xFFF59E0B.toInt(), OutlawLogoGeometry.busyTo(true).toArgb())
        assertEquals(com.jarves.mh.ui.theme.SpatialAccents.C.lightDisc.toArgb(), OutlawLogoGeometry.busyFrom(false).toArgb())
        assertEquals(0xFFD97706.toInt(), OutlawLogoGeometry.busyTo(false).toArgb())
        assertEquals(2_400, com.jarves.mh.ui.motion.Beta2Motion.LOGO_BREATH_MILLIS)
        assertEquals(1_600, com.jarves.mh.ui.motion.Beta2Motion.LOGO_TURN_MILLIS)
        assertEquals(250, com.jarves.mh.ui.motion.Beta2Motion.LOGO_CROSSFADE_MILLIS)
        // The logo is plain drawing: no RuntimeShader (it must cost nothing on Allégé).
        assertFalse(File(main, "java/com/jarves/mh/ui/obsidian/OutlawLogo.kt").readText().contains("RuntimeShader("))
    }

    @Test fun launcherIconIsTheAdaptiveAMarkWithMonochromeAndANotificationIcon() {
        val manifest = File(main, "AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:icon=\"@mipmap/ic_launcher\""))
        assertTrue(manifest.contains("android:roundIcon=\"@mipmap/ic_launcher_round\""))
        for (name in listOf("ic_launcher", "ic_launcher_round")) {
            val xml = File(main, "res/mipmap-anydpi-v26/$name.xml").readText()
            assertTrue(name, xml.contains("<adaptive-icon"))
            assertTrue(name, xml.contains("@drawable/ic_launcher_background"))
            assertTrue(name, xml.contains("@drawable/ic_launcher_foreground"))
            assertTrue("$name has the Android 13 themed layer", xml.contains("<monochrome android:drawable=\"@drawable/ic_launcher_monochrome\""))
        }
        assertTrue(File(main, "res/drawable/ic_launcher_background.xml").readText().contains("#FF0A0A0C"))
        val fg = File(main, "res/drawable/ic_launcher_foreground.xml").readText()
        assertTrue("white ring", fg.contains("android:strokeColor=\"#FFFFFFFF\""))
        // 0.2.5 (Guest Nov 6 « enlève l'émeraude comme le point »): the dot is the spatial indigo.
        assertTrue("spatial dot", fg.contains("#FF8BA6CA"))
        assertTrue("same arc as the SVG", fg.contains("M818.73,428.09 A318,318 0 1 1 452.96,199.53"))
        // The art sits inside the 66 dp safe zone (21 … 87 on the 108 canvas): the ring's outer box is 109 … 915 of 1024.
        fun extent(xml: String): Pair<Double, Double> {
            val t = Regex("translateX=\"([\\d.]+)\"").find(xml)!!.groupValues[1].toDouble()
            val s = Regex("scaleX=\"([\\d.]+)\"").find(xml)!!.groupValues[1].toDouble()
            return t + 109 * s to t + 915 * s
        }
        val mono = File(main, "res/drawable/ic_launcher_monochrome.xml").readText()
        for ((label, xml) in listOf("foreground" to fg, "monochrome" to mono)) {
            val (lo, hi) = extent(xml)
            assertTrue("$label inside the safe zone: $lo … $hi", lo >= 21.0 && hi <= 87.0)
        }
        val monoColours = Regex("#[0-9A-Fa-f]{8}").findAll(mono).map { it.value.uppercase() }.toSet() - "#00000000"
        assertEquals("monochrome = one colour", 1, monoColours.size)
        val notif = File(main, "res/drawable/ic_notification.xml").readText()
        assertTrue(notif.contains("M818.73,428.09 A318,318 0 1 1 452.96,199.53"))
        val notifColours = Regex("#[0-9A-Fa-f]{8}").findAll(notif).map { it.value.uppercase() }.toSet() - "#00000000"
        assertEquals("notification icon = white only", setOf("#FFFFFFFF"), notifColours)
        // Every notification uses the monochrome small icon, never the full-colour launcher icon.
        val wiring = File(main, "java/com/jarves/mh/ui/OutlawEngineWiring.kt").readText()
        assertFalse(wiring.contains("smallIcon = app.applicationInfo.icon"))
    }
}
