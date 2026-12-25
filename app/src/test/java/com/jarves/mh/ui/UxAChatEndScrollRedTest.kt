package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX2 (DR-UXA MUST 3): on 3f049946 opening or following a chat scrolled to the TOP of the last item, so a tall last
 * card (review findings) had its « Corriger » row cut by the composer. Reads the shipped WorkspaceScreen.kt. RED on
 * 3f049946.
 */
class UxAChatEndScrollRedTest {
    private fun src(path: String): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun openingAChatLandsOnTheVeryEnd() {
        val ws = src("com/jarves/mh/ui/WorkspaceScreen.kt")
        assertTrue("scrollToChatEnd(chatItemCount - 1)" in ws)
        assertFalse("chatListState.scrollToItem(chatItemCount - 1)" in ws)
    }
}
