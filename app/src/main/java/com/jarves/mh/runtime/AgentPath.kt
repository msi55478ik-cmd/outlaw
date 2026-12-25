package com.jarves.mh.runtime

/**
 * beta3 (Guest 2026-10-24 15:54 PDT, chantier 3e): the default PATH of every agent and shell Outlaw starts in Linux gains
 * the project's `.outlaw-harness/bin`, `~/.outlaw-studio/bin` and `~/.outlaw-studio/scripts` — idempotent, no duplicate.
 * They go AFTER the system directories: a folder an agent can write must never shadow `sh`, `bash`, `sha256sum` or
 * `git` (the approval hook pins its own PATH as well).
 */
object AgentPath {
    const val STUDIO_BIN = "/root/.outlaw-studio/bin"
    const val STUDIO_SCRIPTS = "/root/.outlaw-studio/scripts"

    fun extras(guestWorkspace: String?): List<String> = listOfNotNull(
        guestWorkspace?.trimEnd('/')?.takeIf { it.startsWith("/") && it.length > 1 }?.let { "$it/.outlaw-harness/bin" },
        STUDIO_BIN,
        STUDIO_SCRIPTS,
    )

    /** [base] with [extras] appended, each directory once, in order (an entry already in [base] is not moved). */
    fun compose(base: String, guestWorkspace: String?): String {
        val out = LinkedHashSet<String>()
        base.split(':').map { it.trim() }.filter { it.isNotEmpty() }.forEach { out += it }
        extras(guestWorkspace).forEach { out += it }
        return out.joinToString(":")
    }
}
