package com.jarves.mh.hooks

import java.io.File

/**
 * AGYCUT (1.4.1): whether an agent is waiting on the person right now — a hook holds a tool call whose request file is
 * still live under [approvalsDir]/requests. While it does, agy writes nothing to its stream (the tool step is reported
 * when it runs), so the bridge's no-event watchdogs must not read that wait as agy's silence: before 1.4.1 they closed
 * agy's input or killed it mid-approval, and the turn ended right after the approved tool.
 *
 * Only one agent turn runs at a time on the phone, so any live request means the running turn is the one waiting.
 * Read-only: nothing here answers, removes or trusts a request (the answer path stays [ApprovalChannel]).
 */
object ApprovalWait {
    fun pending(approvalsDir: File, now: Long = System.currentTimeMillis()): Boolean {
        val files = File(approvalsDir, "requests").listFiles() ?: return false
        return files.any { f ->
            f.name.endsWith(".json") && ApprovalLiveness.isLive(approvalsDir, f.name.removeSuffix(".json"), now)
        }
    }
}
