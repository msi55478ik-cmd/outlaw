package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.motion.ChatEdgeToEdge
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawHaptics
import com.jarves.mh.ui.motion.SentSlide
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** beta2 motion + glass (Guest 2026-10-24): edge-to-edge padding, Allégé without a shader, reduced motion, haptics. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Beta2MotionTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun edgeToEdgePaddingClearsThePillsAndTheComposer() {
        assertEquals(76.dp, ChatEdgeToEdge.top(0.dp))
        assertEquals(92.dp, ChatEdgeToEdge.bottom(0.dp))
        assertEquals(96.dp, ChatEdgeToEdge.top(80.dp)) // a taller header pushes it further
        assertEquals(140.dp, ChatEdgeToEdge.bottom(120.dp)) // so does a composer holding attachment chips
        val p = ChatEdgeToEdge.padding(16.dp, 0.dp, 0.dp)
        assertEquals(76.dp, p.calculateTopPadding()); assertEquals(92.dp, p.calculateBottomPadding())
        assertEquals(28.dp, ChatEdgeToEdge.FADE)
    }

    @Test fun allegeAndTheNewMotionCodeCreateNoRuntimeShader() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val files = listOf(
            "com/jarves/mh/ui/motion/ChatEdgeToEdge.kt", "com/jarves/mh/ui/motion/SentSlide.kt", "com/jarves/mh/ui/motion/Beta2Motion.kt",
            "com/jarves/mh/ui/motion/OutlawHaptics.kt", "com/jarves/mh/ui/motion/SilverSweep.kt", "com/jarves/mh/ui/motion/UndoFlash.kt", "com/jarves/mh/ui/mention/MentionSuggestions.kt", "com/jarves/mh/ui/design/Components.kt",
        )
        files.forEach { assertFalse(it, File(src, it).readText().contains("RuntimeShader")) }
        // Allégé = the C look: no blur and no lens shader on any glass role (GlassPolicyTest covers the mapping to C).
        com.jarves.mh.ui.theme.GlassRole.entries.forEach { role ->
            assertFalse(role.name, com.jarves.mh.ui.theme.OutlawGlass.usesBlur(com.jarves.mh.ui.theme.GlassTier.C_LOOK, role))
        }
        // The top specular of the floating glass is plain drawing (no shader), so it is the same on Allégé.
        val kit = File(src, "com/jarves/mh/ui/obsidian/ObsidianKit.kt").readText()
        val specular = kit.substringAfter("fun Modifier.topSpecular(").substringBefore("object GlassSpecular")
        assertFalse(specular.contains("Shader"))
    }

    @Test fun reducedMotionSentBubbleIsInPlaceAtOnce() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                Box(Modifier.testTag("sent").then(SentSlide.modifier("m1", HashSet()))) { Text("Salut") }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        assertEquals(0f, compose.onNodeWithTag("sent").fetchSemanticsNode().boundsInRoot.top, 0.5f)
    }

    @Test fun aNewSentBubbleStartsBelowAndSlidesIn() {
        val seen = hashSetOf("restored")
        assertFalse("restored messages never animate", SentSlide.isNew("restored", seen))
        assertTrue("a message just sent is new once", SentSlide.isNew("m1", seen))
        assertFalse(SentSlide.isNew("m1", seen))
        assertEquals(96f, SentSlide.startOffset(fresh = true, fromPx = 96f), 0f)
        assertEquals(0f, SentSlide.startOffset(fresh = false, fromPx = 96f), 0f)
        // And it lands in its place.
        compose.setContent { Box(Modifier.testTag("sent").then(SentSlide.modifier("m2", HashSet()))) { Text("Salut") } }
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(0f, compose.onNodeWithTag("sent").fetchSemanticsNode().boundsInRoot.top, 0.5f)
    }

    @Test fun undoSlidesUnderAmberAndPutBackUnderEmerald() {
        val u = com.jarves.mh.ui.motion.UndoFlash
        assertEquals(0xFFF59E0B.toInt(), u.colour(reverted = true, dark = true).toArgb())
        assertEquals(0xFFD97706.toInt(), u.colour(reverted = true, dark = false).toArgb())
        // 0.2.5: put back under the spatial accent (emerald retired).
        assertEquals(com.jarves.mh.ui.theme.SpatialAccents.C.darkAccent.toArgb(), u.colour(reverted = false, dark = true).toArgb())
        assertEquals(com.jarves.mh.ui.theme.SpatialAccents.C.lightDisc.toArgb(), u.colour(reverted = false, dark = false).toArgb())
        assertEquals(12f, u.slideFrom(reverted = true, slidePx = 12f), 0f) // undone: from the right
        assertEquals(-12f, u.slideFrom(reverted = false, slidePx = 12f), 0f) // put back: from the left
        assertTrue("soft", u.FLASH_ALPHA <= 0.2f)
        // The build card confirms once, only for a build it watched running that reached 100 %.
        assertTrue(OutlawHaptics.buildReachedFull(sawRunning = true, ready = true, failed = false))
        assertFalse(OutlawHaptics.buildReachedFull(sawRunning = false, ready = true, failed = false))
        assertFalse(OutlawHaptics.buildReachedFull(sawRunning = true, ready = true, failed = true))
        assertFalse(OutlawHaptics.buildReachedFull(sawRunning = true, ready = false, failed = false))
    }

    @Test fun silverSweepCrossesTheWholeLine() {
        assertTrue(com.jarves.mh.ui.motion.SilverSweep.bandCentre(0f) < 0f)
        assertTrue(com.jarves.mh.ui.motion.SilverSweep.bandCentre(1f) > 1f)
        assertEquals(0.5f, com.jarves.mh.ui.motion.SilverSweep.bandCentre(0.5f), 0.001f)
    }

    @Test fun diffOpenTicksAndUndoConfirms() {
        val calls = mutableListOf<HapticFeedbackType>()
        val haptic = object : HapticFeedback { override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) { calls += hapticFeedbackType } }
        val changes = com.jarves.mh.harness.TurnChanges(
            "cp1", "cp1b", com.jarves.mh.harness.AgyMode.AUTO,
            listOf(com.jarves.mh.harness.TurnFileChange("app/panier/page.tsx", com.jarves.mh.harness.FileChangeKind.MODIFIED, 4, 1, "a1", "a2")),
        )
        var reverted = 0
        val actions = TurnChangeActions(keep = { _, _ -> }, revert = { _, _ -> reverted++ }, reapply = { _, _ -> }, loadDiff = { _, _ -> emptyList() })
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalHapticFeedback provides haptic) {
                    TurnChangesCard("m1", changes, actions, preloadedDiffs = mapOf("app/panier/page.tsx" to emptyList()))
                }
            }
        }
        compose.onAllNodes(hasText("page.tsx", substring = true) and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
        assertEquals(listOf(OutlawHaptics.TICK), calls)
        compose.onAllNodes(hasText(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.jarves.mh.R.string.l03_diff_revert)) and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
        assertEquals(listOf(OutlawHaptics.TICK, OutlawHaptics.CONFIRM), calls)
        assertEquals(1, reverted)
    }
}
