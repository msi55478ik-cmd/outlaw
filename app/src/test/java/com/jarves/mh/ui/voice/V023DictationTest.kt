package com.jarves.mh.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.3 streaming dictation (x-refs/videos/grokbot-dictation): the newest word is drawn paler, a live waveform follows. */
class V023DictationTest {
    @Test fun theNewestWordIsSplitOff() {
        assertEquals("ask Evan why" to " there", streamingSplit("ask Evan why there"))
        assertEquals("" to "Bonjour", streamingSplit("Bonjour"))
        assertEquals("deux" to " mots", streamingSplit("deux mots  "))
    }

    @Test fun theListeningLineDrawsAWaveAndKeepsItsLevelDot() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val src = File(main, "com/jarves/mh/ui/voice/ComposerVoice.kt").readText().substringAfter("fun ComposerListeningLine(")
        assertTrue(src.contains("DictationWave(level, reduced)"))
        assertTrue(src.contains("background(c.danger, CircleShape)"))
        val wave = File(main, "com/jarves/mh/ui/voice/ComposerVoice.kt").readText().substringAfter("fun DictationWave(")
        assertTrue("springs only", wave.contains("animateDpAsState") && wave.contains("outlawSpring("))
    }
}
