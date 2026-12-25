package com.jarves.mh.ui.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** DRFIX2 (DR-UXA MUST 4): the real rules the chat composer uses while the mic listens. */
class UxADictationLineTest {
    @Test fun micStopTakesSendsPlace() {
        assertEquals(ComposerTrailing.MIC_STOP, composerTrailing(listening = true, running = false, canSend = false))
        assertEquals(ComposerTrailing.MIC_STOP, composerTrailing(listening = true, running = false, canSend = true))
    }

    @Test fun aRunningTurnKeepsItsStop() =
        assertEquals(ComposerTrailing.RUN_STOP_AND_MIC_STOP, composerTrailing(listening = true, running = true, canSend = false))

    @Test fun notListeningIsUnchanged() {
        assertEquals(ComposerTrailing.SEND_OR_STOP, composerTrailing(listening = false, running = false, canSend = true))
        assertEquals(ComposerTrailing.SEND_OR_STOP, composerTrailing(listening = false, running = true, canSend = false))
        assertEquals(ComposerTrailing.STOP_SIDE_AND_SEND, composerTrailing(listening = false, running = true, canSend = true))
    }

    @Test fun placeholderUntilTheFirstWord() {
        assertEquals("J\u2019\u00e9coute\u2026", listeningLineText(null, "J\u2019\u00e9coute\u2026"))
        assertEquals("J\u2019\u00e9coute\u2026", listeningLineText("  ", "J\u2019\u00e9coute\u2026"))
        assertEquals("et ajoute un bouton", listeningLineText("et ajoute un bouton", "J\u2019\u00e9coute\u2026"))
    }

    @Test fun theDotIsSmall() = assertEquals(8f, LISTENING_DOT.value)
}
