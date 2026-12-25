package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BancVerreTest {
    private class FakeFrames : FrameTimeSource {
        var emit: ((Long, Float) -> Unit)? = null
        var closed = 0
        override fun start(onFrame: (Long, Float) -> Unit): AutoCloseable { emit = onFrame; return AutoCloseable { closed++; emit = null } }
    }

    @Test fun measuresAScenePerTierAndCopiesTheReport() {
        val frames = FakeFrames()
        val c = BancVerreController(frames, device = "itel P55+", sdk = 33)
        c.selectScene(BancScene.STREAMING); c.selectTier(GlassTier.B_BLUR)
        c.start()
        assertTrue(c.state.running)
        c.selectScene(BancScene.MICRO) // ignored while running
        repeat(90) { frames.emit!!(it * 16L, 10f) }
        repeat(10) { frames.emit!!(2000L + it * 16, 30f) }
        c.tick()
        assertEquals(100, c.state.liveFrames)
        c.stop()
        assertEquals(1, frames.closed)
        assertFalse(c.state.running)
        val r = c.state.results.single()
        assertEquals(BancScene.STREAMING, r.scene); assertEquals(100, r.frames)
        assertEquals(10f, r.p50Ms, 0f); assertEquals(10f, r.p90Ms, 0f)
        val text = c.report()
        assertTrue(text, text.startsWith("Outlaw · Banc verre\nAppareil : itel P55+ · API 33 · 60 Hz · budget 16,6 ms"))
        assertTrue(text, text.contains("Streaming · B : 100 images, p50 10,0 ms, p90 10,0 ms (dans le budget)"))
    }

    @Test fun aRerunReplacesTheSameSceneAndTier() {
        val frames = FakeFrames()
        val c = BancVerreController(frames, "x", 33)
        repeat(2) { run -> c.start(); repeat(10) { frames.emit!!(it * 16L, if (run == 0) 10f else 20f) }; c.stop() }
        assertEquals(1, c.state.results.size)
        assertEquals(20f, c.state.results.single().p90Ms, 0f)
        assertTrue(c.report().contains("au-dessus du budget"))
    }

    @Test fun emptyReport() {
        assertTrue(BancVerreReport.format(BancVerreState(device = "x", sdk = 33)).endsWith("Aucune mesure."))
    }
}
