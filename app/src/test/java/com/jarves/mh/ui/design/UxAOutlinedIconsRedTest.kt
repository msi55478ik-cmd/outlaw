package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX6 (DR-UXA MUST 9): on 3f049946 Git and the tool pages went back with Material's ← arrow, « Données utilisées »
 * wore a loading-spinner glyph and package.json a settings gear. Reads the shipped sources. RED on 3f049946.
 */
class UxAOutlinedIconsRedTest {
    private fun src(path: String): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun toolPagesUseTheBackLink() =
        assertTrue("com.jarves.mh.ui.engines.IosBackLink(" in src("com/jarves/mh/ui/tools/ToolsKit.kt"))

    @Test fun jsonFilesGetBraces() =
        assertTrue("\"json\", \"yaml\", \"yml\", \"toml\" -> Icons.Outlined.DataObject" in src("com/jarves/mh/ui/FilesScreen.kt"))
}
