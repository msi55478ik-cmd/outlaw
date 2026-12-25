package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX12 (DR-DRFIX10 SHOULD 1, regression from 8628bc75): the dictation stop became an outline square that read as an
 * empty checkbox while the reply stop in the same disc was Material's filled square — two stop glyphs for one meaning.
 * Reads the shipped sources: both stops use OutlawIcons.Stop, declared filled, and the send arrow beside it is Lucide.
 * RED on 3f049946 and d5924717.
 */
class UxAOneStopGlyphRedTest {
    private val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")

    @Test fun dictationAndReplyStopShareOneFilledGlyph() {
        val voice = ui.resolve("voice/ComposerVoice.kt").readText()
        val chat = ui.resolve("ChatScreen.kt").readText()
        assertTrue("dictation stop", Regex("""listening -> OutlawIcons\.Stop\b""").containsMatchIn(voice))
        assertTrue("reply stop and send arrow", Regex("""if \(stop\) OutlawIcons\.Stop else OutlawIcons\.ArrowUp\b""").containsMatchIn(chat))
        val materialStops = Regex("""Icons\.(?:AutoMirrored\.)?\w+\.(?:Stop|ArrowUpward)\b""").findAll(voice + chat).map { it.value }.toList()
        assertEquals(emptyList<String>(), materialStops)
        val icons = ui.resolve("design/OutlawIcons.kt").readText()
        val stopDef = icons.substringAfter("val Stop: ImageVector", "").substringBefore("val ", "")
        assertTrue("OutlawIcons.Stop is declared filled: $stopDef", "fill = SolidColor" in stopDef && "lucide(" !in stopDef)
    }
}
