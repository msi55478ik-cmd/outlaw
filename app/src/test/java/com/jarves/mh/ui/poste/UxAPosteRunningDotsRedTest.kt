package com.jarves.mh.ui.poste

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX2 (DR-UXA MUST 10): on 3f049946 a running mission on Poste led with BusyCursor (a tall amber block that read as
 * a rendering glitch). Reads the shipped PosteScreen.kt.
 * RED on 3f049946.
 */
class UxAPosteRunningDotsRedTest {
    private fun root(): File = listOf(File("src"), File("app/src")).first { it.isDirectory }

    @Test fun runningUsesTheActivityDots() {
        val s = root().resolve("main/java/com/jarves/mh/ui/poste/PosteScreen.kt").readText()
        assertTrue("AnimatedThinkingDots(" in s)
        assertFalse("RowTone.Running -> BusyCursor()" in s)
    }
}
