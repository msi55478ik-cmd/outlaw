package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.vault.VaultMask

/**
 * 2.0.0-beta2 (Guest 08:55Z « un endroit sécurisé pour entrer ces clés »): a key pasted in the chat composer is caught
 * BEFORE the message leaves: the app offers to move it into the Coffre and sends the message with the key replaced by
 * the mask. Pure (unit-tested). Shapes are the providers' documented token prefixes; a match carries the domain the
 * Coffre files it under and the connector it belongs to, when one exists.
 */
object KeyDetector {
    data class Kind(val id: String, val domain: String, val connector: ConnectorId?, val regex: Regex)
    data class Found(val kind: Kind, val value: String, val range: IntRange)

    private fun k(id: String, domain: String, connector: ConnectorId?, pattern: String) = Kind(id, domain, connector, Regex(pattern))

    /** Ordered: the more specific prefix first (sk-ant- before sk-). */
    val kinds: List<Kind> = listOf(
        k("anthropic", "api.anthropic.com", null, "(?<![A-Za-z0-9_-])sk-ant-[A-Za-z0-9_-]{20,}"),
        k("openrouter", "openrouter.ai", ConnectorId.OPENROUTER, "(?<![A-Za-z0-9_-])sk-or-(?:v1-)?[A-Za-z0-9_-]{20,}"),
        k("openai", "api.openai.com", ConnectorId.OPENAI_COMPATIBLE, "(?<![A-Za-z0-9_-])sk-(?:proj-|svcacct-|admin-)?[A-Za-z0-9_-]{20,}"),
        k("groq", "api.groq.com", ConnectorId.GROQ, "(?<![A-Za-z0-9_-])gsk_[A-Za-z0-9]{20,}"),
        k("github", "api.github.com", ConnectorId.GITHUB, "(?<![A-Za-z0-9_-])(?:gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{40,})"),
        k("slack", "slack.com", ConnectorId.SLACK, "(?<![A-Za-z0-9_-])xox[abposr]-[A-Za-z0-9-]{10,}"),
        k("google", "generativelanguage.googleapis.com", ConnectorId.GEMINI, "(?<![A-Za-z0-9_-])AIza[0-9A-Za-z_-]{35}"),
        k("notion", "api.notion.com", ConnectorId.NOTION, "(?<![A-Za-z0-9_-])(?:ntn_[A-Za-z0-9]{30,}|secret_[A-Za-z0-9]{40,})"),
        k("telegram", "api.telegram.org", ConnectorId.TELEGRAM, "(?<![A-Za-z0-9_:-])\\d{6,12}:AA[A-Za-z0-9_-]{30,40}"),
        k("discord", "discord.com", ConnectorId.DISCORD, "https://(?:ptb\\.|canary\\.)?discord(?:app)?\\.com/api/webhooks/\\d+/[A-Za-z0-9_-]{20,}"),
        // v22-mcp: a Tavily key is filed under the host the web search reads it from (WebSearchKeys).
        k("tavily", "api.tavily.com", null, "(?<![A-Za-z0-9_-])tvly-[A-Za-z0-9_-]{20,}"),
        k("huggingface", "huggingface.co", null, "(?<![A-Za-z0-9_-])hf_[A-Za-z0-9]{30,}"),
        k("gitlab", "gitlab.com", null, "(?<![A-Za-z0-9_-])glpat-[A-Za-z0-9_-]{20,}"),
        k("aws", "amazonaws.com", null, "(?<![A-Z0-9])(?:AKIA|ASIA)[0-9A-Z]{16}(?![A-Z0-9])"),
        k("private-key", "private-key", null, "-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"),
    )

    /** Every key-shaped value in [text], non-overlapping, in order. */
    fun find(text: String): List<Found> {
        if (text.length < 20) return emptyList()
        val out = ArrayList<Found>()
        for (kind in kinds) for (m in kind.regex.findAll(text)) {
            if (out.none { it.range.first <= m.range.last && m.range.first <= it.range.last }) out += Found(kind, m.value, m.range)
        }
        return out.sortedBy { it.range.first }
    }

    fun containsKey(text: String): Boolean = find(text).isNotEmpty()

    /** [text] with every found key replaced by the vault mask (« ‹secret› »). */
    fun redact(text: String): String {
        val found = find(text)
        if (found.isEmpty()) return text
        val sb = StringBuilder(text)
        for (f in found.asReversed()) sb.replace(f.range.first, f.range.last + 1, VaultMask.MASK)
        return sb.toString()
    }
}
