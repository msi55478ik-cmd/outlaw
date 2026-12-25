package com.jarves.mh.ui.glass

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.theme.GlassTier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** beta2.1: « Complet indisponible sur cet appareil » — the shape rule, the persisted flag, the policy and the note. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class GlassCompletUnavailableTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    @Before fun reset() = GlassLens.resetForTest()
    @After fun after() = GlassLens.resetForTest()

    @Test fun everyShapeTheLensGetsIsOneBackdropAccepts() {
        val r = RoundedCornerShape(26.dp)
        assertSame(r, GlassLens.lensShape(r))
        assertSame(CircleShape, GlassLens.lensShape(CircleShape))
        assertTrue(GlassLens.lensShape(RectangleShape) is CornerBasedShape)
        assertEquals(RoundedCornerShape(31.dp), GlassLens.lensShape(ContinuousCornerShape(31.dp)))
        val unknown = object : Shape {
            override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density) =
                Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
        }
        assertNull("an unknown shape gets no lens (Haze or the look)", GlassLens.lensShape(unknown))
        assertNull("a cut corner is not refracted as a rounded one", GlassLens.lensShape(androidx.compose.foundation.shape.CutCornerShape(8.dp)))
    }

    @Test fun aFailureIsReportedOnceAndNeverThrown() {
        var calls = 0
        GlassLens.onFailure = { calls++ }
        val v = GlassLens.guarded("fallback") { throw UnsupportedOperationException("lens") }
        assertEquals("fallback", v)
        GlassLens.guarded(Unit) { throw NoClassDefFoundError("com/kyant/backdrop/X") }
        assertTrue(GlassLens.failed)
        assertEquals(1, calls)
    }

    @Test fun theFlagIsPerBuild() {
        val dir = tmp.newFolder()
        assertFalse(GlassCompletFlag.isMarked(dir, 27))
        GlassCompletFlag.mark(dir, 27, UnsupportedOperationException("x"))
        assertTrue(GlassCompletFlag.isMarked(dir, 27))
        assertFalse("a new build tries Complet again", GlassCompletFlag.isMarked(dir, 28))
    }

    @Test fun aGlassCrashIsRecognisedByItsFramesOnly() {
        fun frames(vararg cls: String) = cls.map { StackTraceElement(it, "draw", "F.kt", 1) }.toTypedArray()
        fun at(vararg cls: String) = RuntimeException("m").apply { stackTrace = frames(*cls) }
        assertTrue(GlassCompletFlag.isGlassCrash(at("kotlin.PreconditionsKt", "com.kyant.backdrop.effects.LensKt", "androidx.compose.ui.node.NodeCoordinator")))
        assertTrue(GlassCompletFlag.isGlassCrash(at("dev.chrisbanes.haze.HazeEffectNode")))
        assertTrue("R8-inlined or a missing Backdrop class", GlassCompletFlag.isGlassCrash(at("com.jarves.mh.ui.glass.TierALensKt")))
        val wrapper = IllegalStateException("wrap", at("android.graphics.RuntimeShader")).apply { stackTrace = frames("com.jarves.mh.MainActivity") }
        assertTrue(GlassCompletFlag.isGlassCrash(wrapper))
        assertFalse(GlassCompletFlag.isGlassCrash(at("com.jarves.mh.session.ChatSession")))
        // An ordinary content crash drawn inside a Haze or Backdrop source has their frames BELOW it: not a glass crash.
        assertFalse(GlassCompletFlag.isGlassCrash(at("java.util.ArrayList", "com.jarves.mh.ui.ChatScreenKt", "dev.chrisbanes.haze.HazeSourceNode", "com.kyant.backdrop.LayerBackdropNode")))
    }

    @Test fun policyKeepsAllegeOnceCompletFailed() {
        val phone = GlassEnvironment(sdk = 33, totalRamMb = 4096, completUnavailable = true)
        for (q in listOf(GlassQuality.COMPLET, GlassQuality.AUTO)) {
            val d = GlassPolicy.decide(phone, GlassPrefs(quality = q))
            assertEquals(GlassTier.C_LOOK, d.tier)
            assertEquals(GlassReason.COMPLET_UNAVAILABLE, d.reason)
        }
        assertEquals(GlassReason.FORCED_ALLEGE, GlassPolicy.decide(phone, GlassPrefs(quality = GlassQuality.ALLEGE)).reason)
        assertEquals(GlassTier.A_LENS, GlassPolicy.decide(phone.copy(completUnavailable = false), GlassPrefs(quality = GlassQuality.COMPLET)).tier)
        assertEquals(GlassReasonGroup.UNAVAILABLE, GlassStatus.reasonGroup(GlassReason.COMPLET_UNAVAILABLE))
    }

    @Test fun theDeviceSourceReadsTheFlagForThisBuild() {
        val app = RuntimeEnvironment.getApplication()
        java.io.File(app.filesDir, GlassCompletFlag.FILE_NAME).delete()
        assertFalse(AndroidGlassEnvironmentSource(app).read().completUnavailable)
        GlassCompletFlag.mark(app.filesDir, com.jarves.mh.BuildConfig.VERSION_CODE, IllegalStateException())
        assertTrue(AndroidGlassEnvironmentSource(app).read().completUnavailable)
        val c = GlassController(AndroidGlassEnvironmentSource(app), InMemoryGlassPrefsStore())
        c.setQuality(GlassQuality.COMPLET)
        assertEquals(GlassTier.C_LOOK, c.state.value.tier)
        java.io.File(app.filesDir, GlassCompletFlag.FILE_NAME).delete()
    }
}
