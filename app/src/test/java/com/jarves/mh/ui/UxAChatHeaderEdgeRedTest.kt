package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX2 (DR-UXA MUST 2, chat part): on 3f049946 the chat header had no scroll edge, so a scrolled-under bubble looked
 * cut by nothing. Reads the shipped WorkspaceScreen.kt. RED on 3f049946.
 */
class UxAChatHeaderEdgeRedTest {
    private fun src(): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/jarves/mh/ui/WorkspaceScreen.kt").readText()

    @Test fun headerFollowsTheScroll() = assertTrue("chatHeaderEdgeAlpha(chatScrolledUnder" in src())
}
