package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UxA P3 (DA E1): the ✦ « étincelles » icon (Material AutoAwesome) is gone from the app — « Réflexions » is the grey
 * dotted bubble, an activity with no icon is a dot, Hermes is a monochrome bot. Reads the real main sources, so it is
 * red on 3f049946 (7 uses + 5 stale imports) and stays a guard against the cliché coming back.
 */
class UxANoSparkleIconTest {
    @Test
    fun noSparklesIconInTheApp() {
        val root = File("src/main/java")
        assertTrue("run from the app module: ${root.absolutePath}", root.isDirectory)
        val hits = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (line.contains("AutoAwesome") || line.contains("\u2726") || line.contains("✦")) "${f.path}:${i + 1}" else null
            }
        }.toList()
        assertEquals("sparkles icon still used: $hits", emptyList<String>(), hits)
    }
}
