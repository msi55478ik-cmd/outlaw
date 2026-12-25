package com.jarves.mh.ui.voice

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX2 (DR-UXA MUST 4): on 3f049946 dictation into an empty composer left line 1 empty (the words sat under it), had
 * no live sign and kept the stop disc beside a disabled Send. Reads the shipped ChatScreen.kt / ComposerVoice.kt.
 * RED on 3f049946.
 */
class UxADictationLineRedTest {
    private fun src(path: String): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun emptyFieldShowsTheListeningLine() =
        assertTrue("ComposerListeningLine(voice.listeningPartial" in src("com/jarves/mh/ui/ChatScreen.kt"))

    // v2j (b7a33b16) passes stopShown (= isRunning, or a phone-network resume in progress) where this read isRunning:
    // the same call and the same rule — the mic stop replaces Send whenever the Stop/Send slot is shown.
    @Test fun micStopReplacesSend() =
        assertTrue("composerTrailing(voiceListening, stopShown, canSend)" in src("com/jarves/mh/ui/ChatScreen.kt"))

    @Test fun listeningLineHasALevelDot() =
        assertTrue("background(c.danger, CircleShape)" in src("com/jarves/mh/ui/voice/ComposerVoice.kt"))
}
