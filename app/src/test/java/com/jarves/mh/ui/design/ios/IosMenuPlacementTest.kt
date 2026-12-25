package com.jarves.mh.ui.design.ios

import org.junit.Assert.assertEquals
import org.junit.Test

/** 2.0 context menu: under the anchor when it fits, above it near the bottom, never outside the window. */
class IosMenuPlacementTest {
    @Test fun underTheAnchorWhenItFits() =
        assertEquals(10 to 300, IosMenuPlacement.place(10, 200, 200, 300, 720, 1600, 500, 400))

    @Test fun aboveTheAnchorNearTheBottom() =
        assertEquals(10 to 1000, IosMenuPlacement.place(10, 1400, 200, 1500, 720, 1600, 500, 400))

    @Test fun trailingBubbleAlignsTheMenuToItsTrailingEdge() =
        assertEquals(200 to 300, IosMenuPlacement.place(400, 200, 700, 300, 720, 1600, 500, 400))

    @Test fun clampedInsideTheWindow() =
        assertEquals(0 to 0, IosMenuPlacement.place(-50, 10, 100, 20, 300, 200, 400, 300))
}
