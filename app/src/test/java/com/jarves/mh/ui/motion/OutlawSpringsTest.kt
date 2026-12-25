package com.jarves.mh.ui.motion

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** WORK_BREAKDOWN §3 M: OutlawSprings equals tokens.json; LocalReducedMotion → 120 ms crossfades. */
class OutlawSpringsTest {
    private val motion = JSONObject(File("../design/tokens/tokens.json").readText()).getJSONObject("motion")

    @Test fun everySpringEqualsTokensJson() {
        val springs = motion.getJSONObject("spring")
        // org.json does not keep key order: read the order from the file text.
        val text = File("../design/tokens/tokens.json").readText()
        val springBlock = text.substring(text.indexOf("\"spring\""))
        val names = springs.keys().asSequence().toList().sortedBy { springBlock.indexOf("\"$it\"") }
        assertEquals("same token names, same order", names, OutlawSprings.all.map { it.name })
        for (name in names) {
            val json = springs.getJSONObject(name)
            val token = assertNotNullReturn(OutlawSprings.byName(name), name)
            assertEquals("$name damping", json.getDouble("dampingRatio").toFloat(), token.dampingRatio, 0f)
            assertEquals("$name stiffness", json.getDouble("stiffness").toFloat(), token.stiffness, 0f)
            val v0 = json.optDouble("initialVelocity", 0.0).toFloat()
            assertEquals("$name v0", v0, token.initialVelocity, 0f)
            val spec = OutlawSprings.spec<Float>(token)
            assertEquals(token.dampingRatio, spec.dampingRatio, 0f)
            assertEquals(token.stiffness, spec.stiffness, 0f)
        }
    }

    @Test fun crossfadeReducedEqualsTokensJson() {
        assertEquals(motion.getJSONObject("crossfadeReduced").getInt("durationMs"), OutlawSprings.CROSSFADE_REDUCED_MS)
        assertEquals(120, OutlawSprings.CROSSFADE_REDUCED_MS)
    }

    @Test fun namedAccessorsMatchTheirName() {
        assertEquals("press", OutlawSprings.press.name)
        assertEquals("materialize", OutlawSprings.materialize.name)
        assertEquals(900f, OutlawSprings.wiggle.initialVelocity, 0f)
    }

    @Test fun reducedMotionTurnsEverySpringIntoA120msCrossfade() {
        for (token in OutlawSprings.all) {
            val reduced = motionSpec<Float>(token, reduced = true)
            assertTrue("${token.name} reduced is a tween", reduced is TweenSpec<*>)
            reduced as TweenSpec<Float>
            assertEquals(120, reduced.durationMillis)
            assertEquals(0, reduced.delay)
            assertEquals(LinearEasing, reduced.easing)
            val full = motionSpec<Float>(token, reduced = false)
            assertTrue("${token.name} full is a spring", full is SpringSpec<*>)
            assertEquals(token.stiffness, (full as SpringSpec<Float>).stiffness, 0f)
        }
    }

    @Test fun reducedMotionPolicy() {
        assertFalse(ReducedMotionPolicy.resolve(inAppToggle = false, systemAnimatorScale = 1f))
        assertFalse(ReducedMotionPolicy.resolve(inAppToggle = false, systemAnimatorScale = 0.5f))
        assertTrue(ReducedMotionPolicy.resolve(inAppToggle = false, systemAnimatorScale = 0.49f))
        assertTrue(ReducedMotionPolicy.resolve(inAppToggle = false, systemAnimatorScale = 0f))
        assertTrue(ReducedMotionPolicy.resolve(inAppToggle = true, systemAnimatorScale = 1f))
        assertTrue(ReducedMotionPolicy.systemAnimationsOff(0f))
        assertFalse(ReducedMotionPolicy.systemAnimationsOff(0.5f))
    }

    private fun <T> assertNotNullReturn(v: T?, what: String): T { assertNotNull(what, v); return v!! }
}
