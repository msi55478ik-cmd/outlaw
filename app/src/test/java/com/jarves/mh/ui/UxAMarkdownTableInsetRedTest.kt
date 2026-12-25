package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX2 (DR-UXA MUST 5): on 3f049946 a column wrapped at 220 dp (the off-screen « Remarque » doubled the visible rows)
 * and the scrolling table had no fixed container inside the content inset. Reads the shipped MarkdownText.kt. RED on
 * 3f049946.
 */
class UxAMarkdownTableInsetRedTest {
    private fun src(): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/jarves/mh/ui/MarkdownText.kt").readText()

    @Test fun columnsStayOnOneLineUpToAPhoneWidth() = assertTrue("TABLE_MAX_COLUMN = 360.dp" in src())

    @Test fun theTableHasAFixedContainer() = assertTrue(".testTag(TABLE_CONTAINER_TAG)" in src())
}
