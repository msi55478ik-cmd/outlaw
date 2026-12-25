package com.jarves.mh.ui.v022

import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.session.AgyDropRecovery

/**
 * OUTLAW 0.2.2 audit 3 A3-11 / A3-13 (Guest 2:47 PM: « Connexion perdue / Reprise de la tâche » stacked again and again,
 * « The stream was interrupted » in the thread): what the thread never shows as a row. The live line under the last turn
 * ([com.jarves.mh.ui.ChatScreen]'s one quiet « reprise automatique » line) is the only sign of a reconnect, and it goes
 * away when the work starts again.
 */
object QuietThread {
    /** True for a message that is plumbing, not conversation: Outlaw's own « continue » after a cut, or an engine's cut notice. */
    fun hidden(m: ChatMessage): Boolean =
        (m.fromUser && m.auto && m.autoKind == AutoKind.RESUME) ||
            (!m.fromUser && m.workItems.isEmpty() && AgyDropRecovery.isStreamCutNotice(m.text))
}
