package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File

/**
 * beta3 (Guest 2026-10-24 15:54 PDT, chantier 4): the immutable prefix of a native session. The system prompt — the
 * profile's prompt (`live/prompts/<profil>.md`), the harness section, OUTLAW.md + rules/ + vaccins/ + the project map — is
 * snapshotted on the session's first request and sent BYTE-IDENTICAL on every later request of that session, so the
 * provider's prompt cache keeps the whole prefix. What changed since (a vaccin learned, the mode, the map, STATUS.md,
 * the state of `outlaw-run` tasks) is tail-injected: appended to the new user turn, at the end of the conversation.
 * No cache hit rate is measured or claimed here; the tests prove the bytes.
 */
object SessionPrefix {
    private const val MAX_SESSIONS = 32
    private const val MAX_TAIL_CHARS = 2_000

    private data class Frozen(val system: String, val projectPart: String)

    private val frozen = object : LinkedHashMap<String, Frozen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Frozen>?): Boolean = size > MAX_SESSIONS
    }
    private val lastStatus = HashMap<String, String>()

    /** The system prompt to send for [key] and, when the fresh one differs, the changed lines to tail-inject. */
    @Synchronized
    fun freeze(key: String, freshSystem: String, freshProjectPart: String): Pair<String, String?> {
        val f = frozen[key] ?: run {
            frozen[key] = Frozen(freshSystem, freshProjectPart)
            return freshSystem to null
        }
        if (f.system == freshSystem) return f.system to null
        val old = f.projectPart.lines().map { it.trimEnd() }.toHashSet()
        val changed = freshProjectPart.lines().map { it.trimEnd() }.filter { it.isNotBlank() && it !in old }
        val profileChanged = !freshSystem.endsWith(freshProjectPart) || freshSystem.removeSuffix(freshProjectPart) != f.system.removeSuffix(f.projectPart)
        val tail = buildString {
            if (changed.isNotEmpty()) append(changed.joinToString("\n"))
            if (profileChanged) { if (isNotEmpty()) append('\n'); append("- The model profile's instructions were updated; they apply from the next session.") }
        }
        return f.system to tail.take(MAX_TAIL_CHARS).ifBlank { null }
    }

    /** STATUS.md and the `outlaw-run` tasks of the project's Studio folder, when they changed since the last turn of [key]. */
    @Synchronized
    fun status(key: String, context: ToolContext): String? {
        val dir = File(context.hostWorkspace, ".outlaw-harness")
        // 2.0 item 4: the last 5 Harness² ledger lines ride the turn tail too (never the frozen prefix).
        val ledger = runCatching { com.jarves.mh.v2arch.harness2.HarnessLedger(dir.parentFile ?: dir).injection() }.getOrDefault("")
        val text = runCatching { listOf(read(dir), ledger).filter { it.isNotBlank() }.joinToString("\n\n") }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        if (lastStatus[key] == text) return null
        lastStatus[key] = text
        return text
    }

    @Synchronized
    fun forget(key: String) { frozen.remove(key); lastStatus.remove(key) }

    /** The tail block appended to the person's new message (null = nothing changed). */
    fun tailBlock(changed: String?, status: String?): String? {
        val parts = listOfNotNull(
            changed?.let { "Context updated since this session started (it overrides the system prompt where they differ):\n$it" },
            status,
        )
        return if (parts.isEmpty()) null else "\n\n[Outlaw · état actuel]\n" + parts.joinToString("\n\n")
    }

    private fun read(dir: File): String {
        if (!dir.isDirectory) return ""
        val out = StringBuilder()
        File(dir, "STATUS.md").takeIf { it.isFile && it.length() < 256_000 }?.readLines()?.takeLast(15)?.let { lines ->
            if (lines.any { it.isNotBlank() }) out.append("STATUS.md (fin) :\n").append(lines.joinToString("\n"))
        }
        val logs = File(dir, "logs").listFiles { f -> f.isFile && f.name.endsWith(".log") }.orEmpty().sortedBy { it.name }
        if (logs.isNotEmpty()) {
            if (out.isNotEmpty()) out.append("\n")
            out.append("Tâches outlaw-run : ")
            out.append(logs.take(12).joinToString(", ") { f ->
                val name = f.name.removeSuffix(".log")
                val exit = File(f.parentFile, "$name.exit").takeIf { it.isFile }?.readText()?.trim()
                if (exit == null) "$name (en cours)" else "$name (terminée, code $exit)"
            })
        }
        return out.toString()
    }
}
