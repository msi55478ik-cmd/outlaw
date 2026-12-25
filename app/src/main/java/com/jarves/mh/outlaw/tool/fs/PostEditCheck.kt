package com.jarves.mh.outlaw.tool.fs

import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec

/**
 * « Lint à chaque modif » (scope 14, Aider's lint-after-edit): after an approved write, the project's fast check for the
 * changed file runs and its first 40 lines are appended to the tool reply, so the model fixes a syntax error at once.
 * It is part of the same approved call (a syntax check, not a new command the person did not see).
 */
fun interface PostEditCheck {
    /** Problems found in [relPaths] (null or blank = clean or no checker for that language). */
    suspend fun check(relPaths: List<String>, context: ToolContext): String?

    companion object {
        val NONE = PostEditCheck { _, _ -> null }
    }
}

/** The checkers a stock Linux env has, by extension; a missing checker is skipped silently. */
class LinuxFastCheck(private val exec: LinuxExec, private val timeoutMs: Long = 20_000) : PostEditCheck {
    override suspend fun check(relPaths: List<String>, context: ToolContext): String? {
        if (!exec.available()) return null
        val dir = ExecDir(context.hostWorkspace, context.guestWorkspace)
        val out = StringBuilder()
        for (rel in relPaths.distinct().take(5)) {
            val argv = commandFor(rel) ?: continue
            val r = exec.run(argv, dir, timeoutMs = timeoutMs)
            if (r.exitCode == 127 || r.timedOut) continue // checker not installed / too slow on this phone: skip
            if (r.exitCode != 0 && r.output.isNotBlank()) out.append("$rel:\n").append(r.output.trim()).append('\n')
        }
        if (out.isEmpty()) return null
        return out.lines().take(MAX_LINES).joinToString("\n").let { OutputClip.clip(it, 4_000) }
    }

    companion object {
        const val MAX_LINES = 40

        /** One cheap, offline checker per file type (never a network install). */
        fun commandFor(rel: String): List<String>? {
            val q = rel
            return when (rel.substringAfterLast('.', "").lowercase()) {
                "py" -> listOf("sh", "-c", "command -v python3 >/dev/null || exit 127; python3 -m py_compile \"\$1\" 2>&1", "sh", q)
                "sh", "bash" -> listOf("sh", "-c", "sh -n \"\$1\" 2>&1", "sh", q)
                "json" -> listOf("sh", "-c", "command -v python3 >/dev/null || exit 127; python3 -m json.tool \"\$1\" >/dev/null 2>&1 || python3 -m json.tool \"\$1\" 2>&1 >/dev/null", "sh", q)
                "js", "mjs", "cjs" -> listOf("sh", "-c", "command -v node >/dev/null || exit 127; node --check \"\$1\" 2>&1", "sh", q)
                "kt", "kts" -> listOf("sh", "-c", "command -v ktlint >/dev/null || exit 127; ktlint --relative \"\$1\" 2>&1", "sh", q)
                "ts", "tsx" -> listOf("sh", "-c", "[ -x node_modules/.bin/eslint ] || exit 127; node_modules/.bin/eslint --no-color \"\$1\" 2>&1", "sh", q)
                else -> null
            }
        }
    }
}
