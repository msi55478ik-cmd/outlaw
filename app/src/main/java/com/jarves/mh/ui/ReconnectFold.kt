package com.jarves.mh.ui

import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.session.AgyDropRecovery

/**
 * Outlaw 0.1.1 (Guest's phone test 2026-10-31: « Connexion perdue · 1 étape › », « Reprise de la tâche », « Connexion
 * perdue · 2 étapes › », « Reprise de la tâche »… down the whole screen). Automatic resumes after a dropped line, one after
 * the other with no message of the person between them, read as ONE quiet line — « Reconnecté automatiquement
 * (N coupures) » — drawn where the last of them sits; the dropped work rows above them no longer say « Connexion
 * perdue ». A stop that was not a dropped line (the person's Stop, a refusal) keeps its own words and line.
 */
object ReconnectFold {
    class Plan(
        /** Timeline index of the resume message that draws the folded line → the number of cuts it stands for. */
        val lineAt: Map<Int, Int>,
        /** Resume messages folded into a later line (nothing drawn). */
        val hidden: Set<Int>,
        /** Agent messages whose stop was a dropped line that was then resumed: their work row reads as ordinary work. */
        val quietStops: Set<Int>,
    )

    val EMPTY = Plan(emptyMap(), emptySet(), emptySet())

    fun plan(messages: List<ChatMessage>): Plan {
        val lineAt = HashMap<Int, Int>()
        val hidden = HashSet<Int>()
        val quiet = HashSet<Int>()
        var chain = 0
        var last = -1
        for ((i, m) in messages.withIndex()) {
            if (!m.fromUser) continue
            if (!m.auto) {
                chain = 0; last = -1
                continue
            }
            if (m.autoKind != AutoKind.RESUME) continue
            val stops = droppedBefore(messages, i)
            if (stops.isEmpty()) {
                // A resume after something else (the person's Stop, « Reprendre » after a refusal): its own line.
                chain = 0; last = -1
                continue
            }
            quiet += stops
            chain++
            if (last >= 0) {
                lineAt.remove(last)
                hidden += last
            }
            lineAt[i] = chain
            last = i
        }
        return if (lineAt.isEmpty()) EMPTY else Plan(lineAt, hidden, quiet)
    }

    /** The agent messages right before [resumeAt] whose work ended on a dropped line (empty = not a reconnection). */
    private fun droppedBefore(messages: List<ChatMessage>, resumeAt: Int): List<Int> {
        val out = ArrayList<Int>()
        var j = resumeAt - 1
        while (j >= 0 && !messages[j].fromUser) {
            val stop = messages[j].workItems.lastOrNull()?.takeIf { it.kind == ActivityKind.STOPPED }
            if (stop != null) {
                if (stop.stopReason !in AgyDropRecovery.NETWORK_STOPS) return emptyList()
                out += j
            }
            j--
        }
        return out
    }
}
