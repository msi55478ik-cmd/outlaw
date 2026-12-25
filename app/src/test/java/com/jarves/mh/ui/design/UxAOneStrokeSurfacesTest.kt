package com.jarves.mh.ui.design

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import com.jarves.mh.ui.theme.OutlawSizes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX10 (DR-DRFIX8 SHOULD 1): the glyphs now used on the chat actions, composer, mic button and file viewer are real
 * strokes of the same width as the Lucide pencil/refresh they sit beside (no fill, round caps, OutlawSizes.iconStroke(20)).
 * Builds the shipped ImageVectors.
 */
class UxAOneStrokeSurfacesTest {
    @Test fun theNewSurfaceGlyphsAreStrokesOfOneWidth() {
        val reference = OutlawIcons.Pencil.root.filterIsInstance<VectorPath>().first().strokeLineWidth
        assertEquals(OutlawSizes.iconStroke(20), reference, 0.001f)
        val glyphs = mapOf(
            "Copy" to OutlawIcons.Copy, "History" to OutlawIcons.History, "Save" to OutlawIcons.Save, "Camera" to OutlawIcons.Camera,
            "Paperclip" to OutlawIcons.Paperclip, "MicOff" to OutlawIcons.MicOff, "ArrowUp" to OutlawIcons.ArrowUp, "Plus" to OutlawIcons.Plus,
            "Check" to OutlawIcons.Check, "ChevronRight" to OutlawIcons.ChevronRight,
        )
        for ((name, v) in glyphs) {
            val paths = v.root.filterIsInstance<VectorPath>()
            assertTrue(name, paths.isNotEmpty())
            for (p in paths) {
                assertNull("$name has a fill", p.fill)
                assertEquals("$name stroke", reference, p.strokeLineWidth, 0.001f)
            }
        }
        assertTrue("the Files row chevron still mirrors in RTL", OutlawIcons.ChevronRight.autoMirror)
    }

    /** DRFIX12 (DR-DRFIX10 SHOULD 1): the stop is the ONE filled glyph of the set; every other OutlawIcons glyph is a stroke. */
    @Test fun theStopIsTheOnlyFilledGlyph() {
        val stop = OutlawIcons.Stop.root.filterIsInstance<VectorPath>()
        assertTrue(stop.isNotEmpty())
        for (p in stop) {
            assertTrue("Stop is filled", p.fill != null)
            assertNull("Stop has no stroke", p.stroke)
        }
        assertEquals(setOf("stop-filled"), OutlawIcons.FILLED_MEDIA)
        assertEquals("stop-filled", OutlawIcons.Stop.name)
        val all = OutlawIcons::class.java.methods
            .filter { it.parameterCount == 0 && it.returnType == ImageVector::class.java }
            .map { it.invoke(OutlawIcons) as ImageVector }
        assertTrue("reads the whole set (${all.size})", all.size >= 30)
        val filled = all.filter { v -> v.root.filterIsInstance<VectorPath>().any { it.fill != null } }.map { it.name }.toSet()
        assertEquals(OutlawIcons.FILLED_MEDIA, filled)
    }
}
