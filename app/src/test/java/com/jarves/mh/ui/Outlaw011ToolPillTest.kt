package com.jarves.mh.ui

import com.jarves.mh.ui.obsidian.SmartTool
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Outlaw 0.1.1 R2 (Guest's design review 2026-10-31): a step reads « A lu <fichier> · 1,3 s ✓ » — the file's name only,
 * never its line range or size, never a path cut in the middle.
 */
class Outlaw011ToolPillTest {
    @Test fun aFileStepShowsTheFileNameOnly() {
        assertEquals("ChatScreen.kt", toolRowTarget("app/src/ui/ChatScreen.kt (lines 1-200)", SmartTool.Kind.READ))
        assertEquals("rapport.md", toolRowTarget("rapport.md · 120 lignes · 4,2 ko", SmartTool.Kind.READ))
        assertEquals("rapport.md", toolRowTarget("/workspace/demo/docs/rapport.md:12-40", SmartTool.Kind.READ))
        assertEquals("index.html", toolRowTarget("index.html (2.1 KB)", SmartTool.Kind.WRITE))
        assertEquals("mon fichier.txt", toolRowTarget("/workspace/demo/mon fichier.txt", SmartTool.Kind.EDIT))
        assertEquals("npm test -- --watch=false", toolRowTarget("npm test -- --watch=false", SmartTool.Kind.COMMAND))
    }
}
