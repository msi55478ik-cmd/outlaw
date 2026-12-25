package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.core.ToolAccess

/**
 * beta3 (Guest 2026-10-24 15:54 PDT, chantier 3c): the doom-loop detector. The same failing edit (same tool, same file,
 * same error) or the same build / compile error (its first error line, numbers and paths' line:col normalised) seen
 * [threshold] times in a run makes the loop add a system note to that tool reply: re-read the target, change approach.
 * The identical-call counter (warn 3, stop 5) stays; this one catches a model that varies its call but hits the same wall.
 */
class DoomLoopDetector(private val threshold: Int = 3) {
    private val seen = HashMap<String, Int>()

    /** The note to add to this reply, or null. Successful calls never count. */
    fun record(tool: String, argumentsJson: String, access: ToolAccess, isError: Boolean, content: String): String? {
        if (!isError) return null
        val err = firstErrorLine(content)
        val sig = when {
            access == ToolAccess.WRITE || access == ToolAccess.DESTRUCTIVE -> "edit:$tool:${pathOf(argumentsJson) ?: argumentsJson.hashCode()}:${err ?: normalise(content.take(200))}"
            err != null -> "build:$err"
            else -> return null
        }
        val count = (seen[sig] ?: 0) + 1
        seen[sig] = count
        if (count < threshold) return null
        val target = pathOf(argumentsJson)
        return buildString {
            append("\n[Outlaw] Same failure $count times in this run")
            if (err != null) append(" (").append(err.take(160)).append(')')
            append(". Stop repeating it. ")
            if (target != null) append("Re-read ").append(target).append(" now (its current content, not your memory of it) before any new edit, ")
            else append("Re-read the file the error points to before any new edit, ")
            append("then change approach: check the exact error, the API or the build file instead of trying the same fix again.")
        }
    }

    companion object {
        private val ERROR = Regex("""(^e: .*|.*\berror:.*|.*FAILED.*|.*Exception.*)""", RegexOption.MULTILINE)
        private val PATH = Regex(""""(?:path|file_path|filePath|TargetFile|target_file|AbsolutePath|file)"\s*:\s*"((?:[^"\\]|\\.)*)"""")

        internal fun firstErrorLine(text: String): String? =
            ERROR.find(text)?.value?.trim()?.takeIf { it.isNotEmpty() }?.let(::normalise)

        internal fun pathOf(args: String): String? = PATH.find(args)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

        /** Line:col numbers and run-to-run noise (timings, hashes) do not make a new error. */
        internal fun normalise(line: String): String = line
            .replace(Regex("""\b\d+(\.\d+)?\s*(ms|s)\b"""), "#t")
            .replace(Regex("""\b[0-9a-f]{7,40}\b"""), "#h")
            .replace(Regex("""\d+"""), "#")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(240)
    }
}
