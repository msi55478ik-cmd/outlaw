package com.jarves.mh.ui.obsidian

/**
 * v22-chatfix (Guest 2026-10-26 13:03Z: a red « Manage task A…kill ✗ » card with no word on why): the reason a failed
 * step gives, in plain words, read from what it printed. Pure (V22ChatFixGroupingTest); the card shows the matching
 * string ([ToolFailure.Reason.res]) above the raw output, which stays one tap away.
 */
object ToolFailure {
    enum class Reason(val res: Int) {
        REFUSED(com.jarves.mh.R.string.chatfix_fail_refused),
        PERMISSION(com.jarves.mh.R.string.chatfix_fail_permission),
        NOT_FOUND(com.jarves.mh.R.string.chatfix_fail_not_found),
        COMMAND_NOT_FOUND(com.jarves.mh.R.string.chatfix_fail_command_not_found),
        TIMEOUT(com.jarves.mh.R.string.chatfix_fail_timeout),
        /** R3: the person's approval was waited for too long (the approval hook gave up). */
        APPROVAL_TIMEOUT(com.jarves.mh.R.string.chatfix_fail_approval_timeout),
        /** R3: the harness's own plumbing or a crash (hook, JSON, exception, traceback) — never shown by its names. */
        INTERRUPTED(com.jarves.mh.R.string.chatfix_fail_interrupted),
        NO_SPACE(com.jarves.mh.R.string.chatfix_fail_no_space),
        NETWORK(com.jarves.mh.R.string.chatfix_fail_network),
        KILLED(com.jarves.mh.R.string.chatfix_fail_killed),
        TASK_GONE(com.jarves.mh.R.string.chatfix_fail_task_gone),
        EXIT_CODE(com.jarves.mh.R.string.chatfix_fail_exit_code),
        UNKNOWN(com.jarves.mh.R.string.chatfix_fail_unknown),
    }

    data class Explained(val reason: Reason, val exitCode: Int? = null)

    private fun has(text: String, vararg needles: String) = needles.any { text.contains(it, ignoreCase = true) }
    /** Critic R1 S8: whole words only and case as the system prints them (`OOM` is not « room », the shell's « Killed » is not « process killed 0 tests »). */
    private fun word(text: String, vararg words: String) = words.any { Regex("(?<![A-Za-z])" + Regex.escape(it) + "(?![A-Za-z])").containsMatchIn(text) }

    private fun internalHook(o: String) = has(o, "jsonhook__", "json hook", "hook.sh", "outlaw-approval")
    private fun crash(o: String) = Regex("(?m)^Traceback \\(most recent call last\\)|\\b[a-z]+(?:\\.[a-z0-9_]+)+\\.[A-Z]\\w*(?:Exception|Error)\\b|^\\s+at [a-z]+\\.[\\w.$]+\\(").containsMatchIn(o)

    /**
     * 0.2.2 B3 (audit 3 A3-10): stopping a task that had already finished is not a failure — the step reads « Déjà
     * terminée » in grey, never in red.
     */
    fun isAlreadyDone(tool: String?, output: String?, detail: String): Boolean = explain(tool, output, detail).reason == Reason.TASK_GONE

    /** R3: a failure whose raw text is the harness's own (the card stays closed; « Détails » shows it). */
    fun isInternal(output: String?): Boolean = output.orEmpty().let { internalHook(it) || crash(it) }

    fun explain(tool: String?, output: String?, detail: String): Explained {
        val o = output.orEmpty()
        val t = tool.orEmpty().lowercase()
        return when {
            has(o, "denied by the user", "user denied", "refused by the user", "not approved", "approval denied", "was not run", "decision\":\"deny", "headless print mode cannot ask") -> Explained(Reason.REFUSED)
            // R3 (Guest 2026-10-31): « JSON hook "jsonhook__outlaw-app…" », hook ids, exceptions → plain words.
            internalHook(o) && has(o, "timed out", "timeout", "deadline exceeded") -> Explained(Reason.APPROVAL_TIMEOUT)
            internalHook(o) || crash(o) -> Explained(Reason.INTERRUPTED)
            has(o, "no space left", "ENOSPC", "disk full") -> Explained(Reason.NO_SPACE)
            has(o, "permission denied", "EACCES", "operation not permitted", "EPERM", "read-only file system") -> Explained(Reason.PERMISSION)
            has(o, "command not found", "not found in PATH", "executable file not found") -> Explained(Reason.COMMAND_NOT_FOUND)
            (t.contains("task") || t.contains("subagent")) && has(o + " " + detail, "no such task", "task not found", "not running", "already finished", "already completed", "already exited", "unknown task", "no task") -> Explained(Reason.TASK_GONE)
            has(o, "no such file or directory", "ENOENT", "file not found") || Regex("(?i)cannot access '").containsMatchIn(o) -> Explained(Reason.NOT_FOUND)
            // Network before timeout: « Connection timed out » is the network.
            has(o, "could not resolve host", "network is unreachable", "connection refused", "temporary failure in name resolution", "no route to host", "connection timed out") -> Explained(Reason.NETWORK)
            has(o, "timed out", "deadline exceeded", "timeout expired") || Regex("(?im)^\\s*timeout\\b").containsMatchIn(o) -> Explained(Reason.TIMEOUT)
            word(o, "Killed", "SIGKILL", "OOM", "OOM-killer") || has(o, "signal 9", "out of memory") -> Explained(Reason.KILLED)
            else -> Regex("(?i)exit(?:ed)?(?: with)?(?: status| code)?[:= ]+(-?\\d{1,3})\\b").find(o)?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it != 0 }?.let { Explained(Reason.EXIT_CODE, it) } ?: Explained(Reason.UNKNOWN)
        }
    }
}
