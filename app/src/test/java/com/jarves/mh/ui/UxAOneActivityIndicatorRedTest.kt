package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UxA DS-E E5 / #63, red-first on 3f049946 with the old API only: the app has ONE activity indicator.
 * Source guard over the real main sources: no second dots animation (AgentTypingDots) and no caller paints the
 * indicator amber or in another colour (it is always textTertiary).
 */
class UxAOneActivityIndicatorRedTest {
    @Test fun oneIndicatorOneColour() {
        val root = File("src/main/java")
        assertTrue("run from the app module: ${root.absolutePath}", root.isDirectory)
        val rx = Regex("""AgentTypingDots|AnimatedThinkingDots\(\s*dotColor""")
        val hits = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (rx.containsMatchIn(line)) "${f.path}:${i + 1}" else null }
        }.toList()
        assertEquals("second indicator or coloured indicator: $hits", emptyList<String>(), hits)
    }
}
