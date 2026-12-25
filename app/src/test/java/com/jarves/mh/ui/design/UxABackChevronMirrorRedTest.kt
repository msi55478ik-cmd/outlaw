package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX8 (RV-DRFIX6 M1): the « ‹ » back chevron and the row « › » chevron were built without autoMirror, so in Arabic
 * the back link at the right edge pointed into the content. Reads the shipped sources. RED on 3f049946 and 4376118f.
 */
class UxABackChevronMirrorRedTest {
    private fun src(path: String): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun backChevronMirrors() = assertTrue("\"m15 18-6-6 6-6\", mirror = true" in src("com/jarves/mh/ui/design/ios/IosIcons.kt"))

    @Test fun rowChevronMirrors() = assertTrue("\"m9 18 6-6-6-6\", mirror = true" in src("com/jarves/mh/ui/design/OutlawIcons.kt"))
}
