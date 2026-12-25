package com.jarves.mh.ui

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.session.AgyDropRecovery
import com.jarves.mh.ui.v022.QuietThread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.2 audit 3 A3-11 + A3-13 (Guest 2:47 PM): the thread stacked « Reprise de la tâche » rows and showed
 * « The stream was interrupted », then waited for a manual relaunch. Now: no plumbing rows, the cut notice is a dropped
 * stream resumed silently (once, as every non-network cut), and a real answer is never mistaken for one.
 */
class V022dQuietThreadTest {
    private val ask = ChatMessage(fromUser = true, text = "Ajoute un mode sombre")
    private fun reply(text: String, items: List<ActivityItem> = emptyList()) = ChatMessage(fromUser = false, text = text, workItems = items)
    private val resume = ChatMessage(fromUser = true, text = "continue", auto = true, autoKind = AutoKind.RESUME)
    private val tool = ActivityItem(title = "Bash", detail = "ls", kind = ActivityKind.TOOL, tool = "Bash")

    @Test fun cutNoticesAreRecognised() {
        listOf("The stream was interrupted", "Error: stream interrupted.", "stream error", "Connection reset", "Le flux a été interrompu")
            .forEach { assertTrue(it, AgyDropRecovery.isStreamCutNotice(it)) }
        listOf("The stream was interrupted because the file is too large, so I split the work in three parts and finished each one of them, see below for the full list of what changed in the project and why.",
            "J'ai ajouté le mode sombre.", "Streams in Kotlin are cold")
            .forEach { assertFalse(it, AgyDropRecovery.isStreamCutNotice(it)) }
    }

    @Test fun aCutNoticeIsADropThatResumesSilently() {
        val messages = listOf(ask, reply("", listOf(tool)), reply("The stream was interrupted"))
        assertEquals(AgyDropRecovery.Drop.STREAM_STOPPED, AgyDropRecovery.dropOf(messages))
        assertTrue(AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, messages))
    }

    /** The single silent resume of a non-network cut stays single (AgyDropRecoveryTest's guard): a second cut shows the card. */
    @Test fun oneSilentResumeThenTheCard() {
        val again = listOf(ask, reply("The stream was interrupted"), resume, reply("The stream was interrupted"))
        assertFalse(AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, again))
    }

    @Test fun aRealAnswerIsNeverResumed() {
        assertFalse(AgyDropRecovery.shouldAutoResume(AgentKind.ANTIGRAVITY, listOf(ask, reply("C'est fait : le mode sombre est là."))))
    }

    @Test fun theThreadHidesPlumbingRows() {
        assertTrue(QuietThread.hidden(resume))
        assertTrue(QuietThread.hidden(reply("The stream was interrupted")))
        assertFalse(QuietThread.hidden(ask))
        assertFalse(QuietThread.hidden(reply("Voici le résumé.")))
        assertFalse(QuietThread.hidden(reply("The stream was interrupted", listOf(tool))))
    }
}
