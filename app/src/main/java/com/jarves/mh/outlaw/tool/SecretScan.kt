package com.jarves.mh.outlaw.tool

/**
 * « Bouclier secrets » (HARNESS_ALL 41): a commit or a push whose added lines carry a key, a token or a private key is
 * blocked before git runs. Rules are well-known token shapes (provider prefixes, PEM headers) plus an assignment rule
 * for long random-looking values named like a secret; a line can opt out with the marker `outlaw:allow-secret`.
 * Matches are reported redacted — the secret itself never goes back to the model or the chat.
 */
object SecretScan {
    data class Finding(val path: String, val line: Int, val rule: String, val redacted: String)

    private data class Rule(val name: String, val regex: Regex, val needsEntropy: Boolean = false)

    private val RULES = listOf(
        Rule("private key", Regex("""-----BEGIN (?:RSA |EC |DSA |OPENSSH |PGP |ENCRYPTED )?PRIVATE KEY(?: BLOCK)?-----""")),
        Rule("AWS access key", Regex("""\b(?:AKIA|ASIA)[0-9A-Z]{16}\b""")),
        Rule("GitHub token", Regex("""\b(?:gh[pousr]_[A-Za-z0-9]{36,}|github_pat_[A-Za-z0-9_]{60,})\b""")),
        Rule("GitLab token", Regex("""\bglpat-[A-Za-z0-9_\-]{20,}\b""")),
        Rule("Anthropic key", Regex("""\bsk-ant-[A-Za-z0-9_\-]{20,}""")),
        Rule("OpenAI key", Regex("""\bsk-(?:proj-|svcacct-|admin-)?[A-Za-z0-9_\-]{32,}""")),
        Rule("Google API key", Regex("""\bAIza[0-9A-Za-z_\-]{35}\b""")),
        Rule("Slack token", Regex("""\bxox[abprs]-[A-Za-z0-9\-]{10,}""")),
        Rule("Stripe live key", Regex("""\b(?:sk|rk)_live_[A-Za-z0-9]{20,}""")),
        Rule("Hugging Face token", Regex("""\bhf_[A-Za-z0-9]{30,}\b""")),
        Rule("npm token", Regex("""\bnpm_[A-Za-z0-9]{36}\b""")),
        Rule("JSON web token", Regex("""\beyJ[A-Za-z0-9_\-]{10,}\.eyJ[A-Za-z0-9_\-]{10,}\.[A-Za-z0-9_\-]{10,}""")),
        Rule("URL with password", Regex("""\b[a-z][a-z0-9+.\-]*://[^\s:/@]+:[^\s:/@]{6,}@[^\s/]+""")),
        Rule(
            "secret assignment",
            Regex("""(?i)\b[\w.\-]*(?:secret|passw(?:or)?d|api[_\-]?key|access[_\-]?token|auth[_\-]?token|private[_\-]?key)[\w.\-]*\s*[:=]\s*["']?([A-Za-z0-9+/_\-!@#$%^&*.=]{16,})["']?"""),
            needsEntropy = true,
        ),
    )

    const val ALLOW_MARKER = "outlaw:allow-secret"

    /** Scans the ADDED lines of a unified diff (`git diff`, `git show`, `git log -p`). */
    fun scanDiff(diff: String): List<Finding> {
        val out = ArrayList<Finding>()
        var path = "?"
        var newLine = 0
        for (line in diff.lineSequence()) {
            when {
                line.startsWith("+++ ") -> path = line.removePrefix("+++ ").removePrefix("b/").trim()
                line.startsWith("@@") -> newLine = Regex("""\+(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()?.minus(1) ?: 0
                line.startsWith("+") && !line.startsWith("+++") -> {
                    newLine++
                    out += scanLine(path, newLine, line.substring(1))
                }
                line.startsWith(" ") -> newLine++
            }
        }
        return out
    }

    /** Scans whole file contents (an untracked file about to be added). */
    fun scanText(path: String, text: String): List<Finding> =
        text.lineSequence().flatMapIndexed { i, l -> scanLine(path, i + 1, l).asSequence() }.toList()

    fun scanLine(path: String, lineNo: Int, line: String): List<Finding> {
        if (ALLOW_MARKER in line) return emptyList()
        val found = ArrayList<Finding>()
        for (rule in RULES) {
            val m = rule.regex.find(line) ?: continue
            val value = m.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: m.value
            if (rule.needsEntropy && (!looksRandom(value) || isPlaceholder(value))) continue
            found += Finding(path, lineNo, rule.name, redact(value))
            break
        }
        return found
    }

    /** What the model and the person read: rule, place, and a redacted hint (first 4 chars, never more). */
    fun report(findings: List<Finding>): String = findings.take(20).joinToString("\n") { "${it.path}:${it.line}: ${it.rule} (${it.redacted})" } +
        if (findings.size > 20) "\n… ${findings.size - 20} more" else ""

    fun redact(value: String): String = if (value.length <= 8) "****" else value.take(4) + "…(${value.length} chars)"

    private fun isPlaceholder(v: String): Boolean {
        val l = v.lowercase()
        return listOf("example", "placeholder", "changeme", "your_", "xxxx", "<", "\${", "process.env", "getenv", "redacted").any { it in l } ||
            v.toSet().size <= 3
    }

    /** Shannon entropy ≥ 3.5 bits/char and both letters and digits: a real token, not a word. */
    fun looksRandom(v: String): Boolean {
        if (v.length < 16) return false
        if (v.none { it.isDigit() } || v.none { it.isLetter() }) return false
        val counts = v.groupingBy { it }.eachCount().values
        val entropy = counts.sumOf { c -> val p = c.toDouble() / v.length; -p * (Math.log(p) / Math.log(2.0)) }
        return entropy >= 3.5
    }
}
