package com.jarves.mh.ui.tools

import com.jarves.mh.tools.ApprovalKind

/**
 * 0.4 FD4 (critique R4-M2, minor 3): what the approval card may offer and what it highlights.
 * Pure functions, no Android: unit-tested in ApprovalRiskTest.
 *
 * "Toujours autoriser" remembers a command for the project. It is never offered for a line that
 * deletes recursively, force-pushes, pipes a download into a shell, runs as root, or chains several
 * commands (; && || | newline, command substitution): one remembered "yes" there would allow far
 * more than the person read.
 */
object ApprovalRisk {
    /** Why "Toujours autoriser" is withheld, or null when it may be offered. */
    enum class Reason { RECURSIVE_DELETE, FORCE_PUSH, PIPE_TO_SHELL, ROOT, MULTI_COMMAND, DELETE_KIND, NEVER_REMEMBERED, PUSH }

    fun alwaysAllowBlockedReason(kind: ApprovalKind, commandOrPath: String): Reason? {
        if (kind == ApprovalKind.FILE_DELETE) return Reason.DELETE_KIND
        // Outlaw 0.1.1 final (promise B, item 13): the network and a file edit that reached the person are never remembered.
        if (kind == ApprovalKind.NETWORK || kind == ApprovalKind.FILE_EDIT) return Reason.NEVER_REMEMBERED
        if (kind != ApprovalKind.COMMAND) return null
        val cmd = commandOrPath.trim()
        if (PIPE_TO_SHELL.containsMatchIn(cmd)) return Reason.PIPE_TO_SHELL
        if (isMultiCommand(cmd)) return Reason.MULTI_COMMAND
        val words = words(cmd)
        if (words.firstOrNull() in ROOT_WORDS) return Reason.ROOT
        if (isRecursiveDelete(words)) return Reason.RECURSIVE_DELETE
        if (isForcePush(words)) return Reason.FORCE_PUSH
        if (isPush(cmd)) return Reason.PUSH
        return null
    }

    /** A `git push` of any kind (promise B: a push leaves the phone and is never remembered). */
    fun isPush(cmd: String): Boolean {
        val w = words(cmd.trim()).dropWhile { it.contains('=') }
        val git = w.indexOfFirst { it == "git" || it.endsWith("/git") }
        if (git < 0) return false
        var i = git + 1
        while (i < w.size && w[i].startsWith("-")) i += if (w[i] == "-C" || w[i] == "-c") 2 else 1 // git -C <dir> / -c <k=v>
        return w.getOrNull(i) == "push"
    }

    fun canAlwaysAllow(kind: ApprovalKind, commandOrPath: String): Boolean = alwaysAllowBlockedReason(kind, commandOrPath) == null

    /**
     * Shell operators outside quotes: ; && || | & newline, $( and backticks. A redirection (> >>) alone is
     * not a second command; it is still highlighted by [operatorRanges].
     */
    fun isMultiCommand(cmd: String): Boolean = scan(cmd).any { it.chains }

    /** Character ranges of the shell operators to highlight on the card: && || | ; > >> $( and backticks. */
    fun operatorRanges(cmd: String): List<IntRange> = scan(cmd).map { it.range }

    private data class Op(val range: IntRange, val chains: Boolean)

    private fun scan(s: String): List<Op> {
        val out = mutableListOf<Op>()
        var i = 0
        var quote: Char? = null
        while (i < s.length) {
            val ch = s[i]
            if (quote != null) {
                if (ch == '\\' && quote == '"' && i + 1 < s.length) { i += 2; continue }
                if (ch == quote) quote = null
                // $( inside double quotes still runs a command.
                if (quote == '"' && ch == '$' && s.getOrNull(i + 1) == '(') { out += Op(i..i + 1, true); i += 2; continue }
                i++; continue
            }
            when {
                ch == '\\' -> { i += 2; continue }
                ch == '\'' || ch == '"' -> quote = ch
                ch == '`' -> out += Op(i..i, true)
                ch == '$' && s.getOrNull(i + 1) == '(' -> { out += Op(i..i + 1, true); i += 2; continue }
                ch == '&' && s.getOrNull(i + 1) == '&' -> { out += Op(i..i + 1, true); i += 2; continue }
                ch == '|' && s.getOrNull(i + 1) == '|' -> { out += Op(i..i + 1, true); i += 2; continue }
                ch == '|' -> out += Op(i..i, true)
                ch == ';' -> out += Op(i..i, true)
                ch == '\n' -> if (s.substring(0, i).isNotBlank() && s.substring(i + 1).isNotBlank()) out += Op(i..i, true)
                // A lone & runs the left side in the background and goes on: two commands. Not 2>&1 or &>.
                ch == '&' && s.getOrNull(i - 1) != '>' && s.getOrNull(i + 1) != '>' -> out += Op(i..i, true)
                ch == '>' -> {
                    val end = if (s.getOrNull(i + 1) == '>') i + 1 else i
                    out += Op(i..end, false); i = end + 1; continue
                }
            }
            i++
        }
        return out
    }

    private fun words(cmd: String): List<String> =
        cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }.dropWhile { it.contains('=') && !it.startsWith("-") && !it.startsWith("=") }

    private fun isRecursiveDelete(w: List<String>): Boolean {
        if (w.isEmpty()) return false
        val tool = w[0].substringAfterLast('/')
        return when (tool) {
            "rm" -> w.drop(1).any { a -> a == "--recursive" || (a.startsWith("-") && !a.startsWith("--") && (a.contains('r') || a.contains('R'))) }
            "find" -> w.any { it == "-delete" } || (w.contains("-exec") && w.any { it.substringAfterLast('/') == "rm" })
            "git" -> (w.getOrNull(1) == "clean" && w.drop(2).any { it.startsWith("-") && !it.startsWith("--") && it.contains('f') }) ||
                (w.getOrNull(1) == "reset" && w.contains("--hard"))
            else -> false
        }
    }

    private fun isForcePush(w: List<String>): Boolean {
        if (w.size < 2 || w[0].substringAfterLast('/') != "git") return false
        val pushAt = w.indexOf("push")
        if (pushAt < 0) return false
        return w.drop(pushAt + 1).any { a ->
            a == "--force" || a.startsWith("--force-with-lease") || a == "--mirror" || a == "--delete" ||
                (a.startsWith("-") && !a.startsWith("--") && a.contains('f')) ||
                (a.startsWith("+") && a.length > 1)
        }
    }

    private val ROOT_WORDS = setOf("sudo", "su", "doas", "pkexec")
    private val PIPE_TO_SHELL = Regex("""(curl|wget)\b[^|]*\|\s*(sudo\s+)?(ba|z|da|k)?sh\b""")
}
