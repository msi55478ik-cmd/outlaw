package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX6 (DR-DRFIX N2): on 3f049946 the engine install sheets drew Material 3's determinate bar (black fill, end stop
 * dot) with « Installation… 42 % » glued to it, next to the clean first-run bar. Reads the shipped sheets and strings.
 * RED on 3f049946.
 */
class UxAOneProgressBarRedTest {
    private fun main(path: String): String = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun engineSheetsUseTheSharedProgressBlock() {
        for (f in listOf("MausBotEngine.kt", "CodyncEngine.kt")) {
            val s = main("java/com/jarves/mh/ui/engines/$f")
            assertTrue(f, "com.jarves.mh.ui.design.OutlawProgress(ui.progress" in s)
            assertFalse(f, "LinearProgressIndicator(progress =" in s)
        }
    }

    @Test fun theCaptionIsSeparatedFromThePercent() {
        assertTrue("Installation · %1\$d" in main("res/values-fr/strings_engm.xml"))
    }
}
