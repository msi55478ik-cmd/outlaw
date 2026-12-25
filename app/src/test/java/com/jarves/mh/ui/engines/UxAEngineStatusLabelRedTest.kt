package com.jarves.mh.ui.engines

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX2 (DR-UXA MUST 7): on 3f049946 the Moteurs list mixed a grey pill with a dot, a 17 sp « En cours » and a black
 * filled « Mise à jour » pill, plus a status dot on each logo. Reads the shipped EngineRow.kt. RED on 3f049946.
 */
class UxAEngineStatusLabelRedTest {
    private fun src(): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve("com/jarves/mh/ui/engines/EngineRow.kt").readText()

    @Test fun oneStatusStyle() {
        val s = src()
        assertTrue("when (engineTrailing(row))" in s)
        assertFalse("background(MaterialTheme.colorScheme.primary, CircleShape)" in s)
    }
}
