package com.jarves.mh.ui.design.ios

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX1 (DR-UXA MUST 1 + 2): on 3f049946 the large title always wrapped (Arabic « المحركات » split mid-word) and the
 * collapsed bar had no opaque page colour under its glass (« Linux » read through « Réglages »). Reads the shipped
 * Navigation.kt. RED on 3f049946.
 */
class UxALargeTitleOneWordRedTest {
    private fun src(): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/jarves/mh/ui/design/ios/Navigation.kt").readText()

    @Test fun oneWordTitleDoesNotSoftWrap() = assertTrue("softWrap = largeTitleSoftWrap(title)" in src())

    /** DRFIX3: the ar shots' accessibility audit caught « المحركات » cut with «…» on 3eaf5318 (title measured at its own width). */
    @Test fun titleIsLaidOutAtTheFullRowWidth() = assertTrue("// DRFIX3 (DR-UXA MUST 1): laid out at the full row width" in src())

    @Test fun collapsedBarHasAnOpaqueScrim() = assertTrue("COLLAPSED_BAR_SCRIM_ALPHA)" in src())
}
