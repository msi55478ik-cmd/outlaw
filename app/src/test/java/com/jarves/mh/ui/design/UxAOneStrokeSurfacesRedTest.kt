package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * DRFIX10 (DR-DRFIX8 SHOULD 1, RV-DRFIX8 SHOULD 6): the most-seen controls drew two stroke weights side by side —
 * Material copy/history/check (2 dp, square ends) next to the Lucide pencil and refresh (1.5 dp, round caps) on every
 * chat message, the composer « + » / camera / paperclip next to the Lucide mic and send arrow, the mic button swapping
 * Material MicOff/Stop with the Lucide Mic, the file viewer's copy/save next to its pencil, and Material row chevrons in
 * Files although OutlawIcons.ChevronRight exists. Reads the shipped sources: no Material glyph left on those surfaces.
 * RED on 3f049946 and 8fdd995e.
 */
class UxAOneStrokeSurfacesRedTest {
    private val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")
    private val material = Regex("""Icons\.(?:AutoMirrored\.)?(?:Outlined|Default|Filled|Rounded|Sharp|TwoTone)\.(\w+)""")

    private fun materialIn(file: String, text: String) = material.findAll(text).map { "$file:" + it.groupValues[1] }.toList()

    @Test fun chatMessageActionsAreOneStroke() {
        val chat = ui.resolve("ChatScreen.kt").readText()
        val actions = Regex("""MessageAction\(([^,]+),""").findAll(chat).map { it.groupValues[1].trim() }.toList()
        assertEquals(emptyList<String>(), actions.filter { it.startsWith("Icons.") })
        val copyToggles = Regex("""if \(copied\) [^\n]+""").findAll(chat).flatMap { materialIn("ChatScreen.copied", it.value) }.toList()
        assertEquals(emptyList<String>(), copyToggles)
    }

    @Test fun composerAttachMenuIsOneStroke() {
        val chat = ui.resolve("ChatScreen.kt").readText()
        val offenders = listOf("Add", "PhotoCamera", "AttachFile").filter { Regex("""Icons\.\w+\.$it\b""").containsMatchIn(chat) }
        assertEquals(emptyList<String>(), offenders)
    }

    @Test fun theMicButtonNeverSwapsFamily() {
        val voice = ui.resolve("voice/ComposerVoice.kt").readText()
        assertEquals(emptyList<String>(), materialIn("ComposerVoice.kt", voice))
    }

    @Test fun theFileViewerHeaderAndRowChevronsAreOneStroke() {
        val files = ui.resolve("FilesScreen.kt").readText()
        val offenders = listOf("ContentCopy", "Check", "Save", "KeyboardArrowRight").filter { Regex("""Icons\.(?:AutoMirrored\.)?\w+\.$it\b""").containsMatchIn(files) }
        assertEquals(emptyList<String>(), offenders)
    }
}
