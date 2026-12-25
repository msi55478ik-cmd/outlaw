package com.jarves.mh.ui

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 (Guest's phone test 2026-10-31): « Connexion perdue · 1 étape › / Reprise de la tâche / Connexion perdue ·
 * 2 étapes › / Reprise de la tâche » down the screen. Consecutive automatic reconnections fold into ONE line
 * « Reconnecté automatiquement (N coupures) » at the last resume, and the dropped rows above it read as plain work.
 */
class Outlaw011ReconnectFoldTest {
    private var n = 0
    private fun person(text: String) = ChatMessage(id = "u${n++}", text = text, fromUser = true)
    private fun resume() = ChatMessage(id = "r${n++}", text = "Continue", fromUser = true, auto = true, autoKind = AutoKind.RESUME)
    private fun dropped(reason: StopReason = StopReason.NETWORK) = ChatMessage(
        id = "a${n++}", text = "", fromUser = false,
        workItems = listOf(
            ActivityItem(id = "t${n++}", kind = ActivityKind.TOOL, title = "Read", detail = "a.png", isComplete = true),
            ActivityItem(id = "s${n++}", kind = ActivityKind.STOPPED, title = "stop", detail = "", stopReason = reason),
        ),
    )
    private fun answer() = ChatMessage(id = "a${n++}", text = "Voilà.", fromUser = false)

    @Test fun twoCutsInARowAreOneLine() {
        val msgs = listOf(person("Regarde mes captures"), dropped(), resume(), dropped(StopReason.PHONE_NETWORK), resume(), answer())
        val plan = ReconnectFold.plan(msgs)
        assertEquals(mapOf(4 to 2), plan.lineAt)
        assertEquals(setOf(2), plan.hidden)
        assertEquals(setOf(1, 3), plan.quietStops)
    }

    @Test fun aNewMessageOfThePersonStartsAgain() {
        val msgs = listOf(person("a"), dropped(), resume(), answer(), person("b"), dropped(), resume(), answer())
        val plan = ReconnectFold.plan(msgs)
        assertEquals(mapOf(2 to 1, 6 to 1), plan.lineAt)
        assertTrue(plan.hidden.isEmpty())
    }

    @Test fun aResumeAfterThePersonsStopKeepsItsOwnLine() {
        val msgs = listOf(person("a"), dropped(StopReason.USER), resume(), answer())
        val plan = ReconnectFold.plan(msgs)
        assertTrue(plan.lineAt.isEmpty())
        assertTrue(plan.quietStops.isEmpty())
    }

    @Test fun theChatDrawsTheFoldedLine() {
        val src = listOf(java.io.File("src/main/java/com/jarves/mh/ui/ChatScreen.kt"), java.io.File("app/src/main/java/com/jarves/mh/ui/ChatScreen.kt")).first { it.exists() }.readText()
        assertTrue(src.contains("ReconnectFold.plan(messages)"))
        assertTrue(src.contains("R.plurals.o11_reconnected"))
    }
}
