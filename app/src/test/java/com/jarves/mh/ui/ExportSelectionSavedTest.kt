package com.jarves.mh.ui

import androidx.compose.runtime.saveable.SaverScope
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F4 (audit C #29): what the person unticked for an export survives the activity being recreated while the system picker
 * is open. Red on 7e937c75: the selection was a plain remember (no saver existed), so it came back as « all included ».
 */
class ExportSelectionSavedTest {
    private val scope = SaverScope { true }

    @Test fun theSelectionRoundTripsThroughTheSavedState() {
        val chosen = ExportSelection(defaultIncluded = true, overrides = mapOf(".env" to false, "build" to false, "build/keep.txt" to true))
        val saved = with(ExportSelectionSaver) { scope.save(chosen) }!!
        val back = ExportSelectionSaver.restore(saved)!!
        assertEquals(chosen, back)
        assertFalse(back.includes(".env"))
        assertTrue(back.includes("build/keep.txt"))
    }

    @Test fun theMissionScreenKeepsTheSelectionWithTheSaver() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
            .resolve("com/jarves/mh/ui/WorkspaceScreen.kt").readText()
        val line = src.lines().first { "var exportSelection by" in it }
        assertTrue(line, "rememberSaveable" in line && "ExportSelectionSaver" in line)
    }
}
