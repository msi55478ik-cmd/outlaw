package com.jarves.mh.hooks

/**
 * v22-chatfix (Guest 2026-10-26 13:03Z « Il y a trop d'autorisation »): the agent's everyday read-only shell lines —
 * `ls -la x 2>/dev/null`, `cat -n a.kt | head -30`, `cd /workspace/p && ls`, `grep -n "a|b" f | wc -l` — split into
 * their simple commands, so [SafeAutoAllow] can judge each one with its read-only rules instead of refusing the whole
 * line on the first `>` or `|` (AGYCUT2 refused every operator, so each of those asked).
 *
 * Accepted, outside quotes only: `|` `&&` `||` `;` between commands, and exactly three redirections: `[1|2]>/dev/null`,
 * `&>/dev/null` and `[1|2]>&[1|2]` (nothing is written, nothing read). Everything else stays « unusual » (null), the
 * safe side: `$` and backquote (substitution), backslash, newline, `<` (input from a file), `>>`, any other target,
 * a lone `&` (background), `|&`, `(` `)`, a leading `#`, unquoted globs and an unquoted `~` where bash expands it (word start, after `=` or `:`) (the shell would expand them),
 * an unbalanced quote, an empty command. Pure (V22ChatFixShellTest).
 */
object ReadOnlyShell {
    private val REFUSED_ANYWHERE = charArrayOf('$', '`', '\\', '\n', '\r', '\u0000')
    private val GLOB_CHARS = setOf('*', '?', '[', ']', '{', '}')
    private const val DEV_NULL = "/dev/null"

    /**
     * The simple commands of [command], each as its words (quotes removed), in order; null when anything is unusual.
     * Pure pipes and lists only: what joins two commands is not returned, since every command must pass on its own.
     */
    fun commands(command: String): List<List<String>>? {
        if (command.isBlank() || command.length > 2000 || command.any { it in REFUSED_ANYWHERE }) return null
        val out = ArrayList<List<String>>()
        var words = ArrayList<String>()
        val cur = StringBuilder()
        var inWord = false
        var quotedWord = false
        var quote: Char? = null
        var i = 0
        val s = command
        fun endWord() {
            if (inWord) words += cur.toString()
            cur.setLength(0); inWord = false; quotedWord = false
        }
        fun endCommand(): Boolean {
            endWord()
            if (words.isEmpty()) return false
            out += words; words = ArrayList()
            return true
        }
        /** Reads a redirection target after optional blanks: it must be exactly /dev/null, unquoted. */
        fun devNullAt(from: Int): Int? {
            var j = from
            while (j < s.length && (s[j] == ' ' || s[j] == '\t')) j++
            val start = j
            while (j < s.length && s[j] !in " \t|&;<>()'\"") j++
            return if (s.substring(start, j) == DEV_NULL) j else null
        }
        while (i < s.length) {
            val c = s[i]
            if (quote != null) {
                if (c == quote) quote = null else cur.append(c)
                i++; continue
            }
            when {
                c == '\'' || c == '"' -> { quote = c; inWord = true; quotedWord = true; i++ }
                c == ' ' || c == '\t' -> { endWord(); i++ }
                c == '|' -> {
                    if (s.getOrNull(i + 1) == '&') return null
                    if (!endCommand()) return null
                    i += if (s.getOrNull(i + 1) == '|') 2 else 1
                }
                c == ';' -> { if (!endCommand()) return null; i++ }
                c == '&' -> when (s.getOrNull(i + 1)) {
                    '&' -> { if (!endCommand()) return null; i += 2 }
                    '>' -> { endWord(); i = devNullAt(i + 2) ?: return null }
                    else -> return null
                }
                c == '>' -> {
                    // `2>` / `1>`: the digit just before, unquoted and glued, is the stream, not a word.
                    val fd = if (inWord && !quotedWord && (cur.toString() == "1" || cur.toString() == "2")) cur.toString() else null
                    if (fd != null) { cur.setLength(0); inWord = false } else endWord()
                    when (s.getOrNull(i + 1)) {
                        '>' -> return null
                        '&' -> {
                            val t = s.getOrNull(i + 2)
                            if (t != '1' && t != '2') return null
                            val after = s.getOrNull(i + 3)
                            if (after != null && after !in " \t|&;") return null
                            i += 3
                        }
                        else -> i = devNullAt(i + 1) ?: return null
                    }
                }
                c == '<' || c == '(' || c == ')' -> return null
                c == '#' && !inWord -> return null
                c in GLOB_CHARS -> return null
                // Critic R1 S3 / R2 S-2: bash expands `~` at a word's start and after `=` or `:` (`a=~/x`, `p=a:~/y`);
                // a `~` there asks, while `HEAD~1` stays a plain word (git's own syntax).
                c == '~' && (!inWord || s.getOrNull(i - 1) == '=' || s.getOrNull(i - 1) == ':') -> return null
                else -> { cur.append(c); inWord = true; i++ }
            }
        }
        if (quote != null) return null
        if (!endCommand()) return null
        return out
    }
}
