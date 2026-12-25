package com.jarves.mh.ui.engines

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX6 (DR-UXA MUST 8): on 3f049946 the Moteurs list split « Claude / Code » at 150 % beside its trailing status.
 * Reads the shipped EngineRow.kt and Lists.kt. RED on 3f049946.
 */
class UxAEngineNameWholeRedTest {
    private fun src(path: String): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun theEngineRowKeepsItsNameAndStacksItsStatus() {
        val row = src("com/jarves/mh/ui/engines/EngineRow.kt")
        assertTrue("title = com.jarves.mh.ui.design.keepTogether(row.id.brand)" in row)
        assertTrue("stackTrailingAtLargeText = true" in row)
        assertTrue("stackTrailingAtLargeText: Boolean = false" in src("com/jarves/mh/ui/design/ios/Lists.kt"))
    }
}
