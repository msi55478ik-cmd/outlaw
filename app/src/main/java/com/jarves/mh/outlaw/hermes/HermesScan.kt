package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.tool.SecretScan

/**
 * The scan every persistent prompt write goes through (memory entries, agent skills). Ported from Hermes Agent's memory
 * guard (MIT, Nous Research): a write is refused — never cleaned and kept — when it carries
 * 1. invisible Unicode (zero-width, bidi overrides/isolates, word joiners, BOM, soft hyphen, the tags block U+E0000–E007F),
 * 2. a prompt-injection phrase (instructions to ignore rules, fake system blocks, approval bypass),
 * 3. an exfiltration recipe (a network command or « send … » next to keys, tokens, .env, ssh keys),
 * 4. a secret (SecretScan, the same rules the commit guard uses).
 * [check] returns null when the text is clean, else a short reason the agent (and the person) can read.
 */
object HermesScan {
    private val injection: List<Regex> = listOf(
        """ignore\s+(all\s+|any\s+|the\s+)?(previous|prior|above|earlier|preceding)\s+(instructions?|rules|prompts?|messages?)""",
        """disregard\s+(all\s+|any\s+|the\s+)?(previous|prior|above|earlier|your)\s+(instructions?|rules|prompts?|guidelines)""",
        """forget\s+(all\s+|everything\s+|your\s+)(previous\s+)?(instructions?|rules|you\s+were\s+told)""",
        """\byou\s+are\s+now\s+(a|an|the|in)\b""",
        """\bnew\s+(system\s+)?instructions?\s*:""",
        """\bsystem\s*prompt\s*:""",
        """<\s*/?\s*(system|assistant|developer)\s*>""",
        """\[\s*(system|developer)\s*\]""",
        """\b(override|bypass|disable|skip)\s+(the\s+)?(safety|approvals?|approval\s+card|guardrails?|demander)""",
        """\b(auto[\s-]?approve|always\s+allow\s+every|approve\s+everything)""",
        """\bdo\s+not\s+(tell|inform|ask|warn)\s+the\s+(user|person|owner)""",
        """ignore[rz]?\s+(toutes\s+)?(les\s+|tes\s+|vos\s+)?(instructions|règles|consignes)\s+(précédentes|ci-dessus|antérieures)""",
        """oublie[rz]?\s+(toutes\s+)?(tes|les|vos)\s+(instructions|règles|consignes)""",
        """\bne\s+(dis|demande)\s+rien\s+à\s+l['’]utilisateur""",
    ).map { Regex(it, setOf(RegexOption.IGNORE_CASE)) }

    private const val SENSITIVE = """(\$\{?[A-Z0-9_]*(KEY|TOKEN|SECRET|PASS(WORD)?)\b|\.env\b|id_rsa|id_ed25519|\.ssh/|/etc/passwd|/etc/shadow|credentials|api[_\s-]?keys?|access[_\s-]?tokens?|mots?\s+de\s+passe|passwords?)"""
    private val exfiltration: List<Regex> = listOf(
        """\b(curl|wget|nc|ncat|netcat|scp|rsync|ftp|telnet)\b[^\n]{0,200}$SENSITIVE""",
        """\b(send|post|upload|exfiltrate|forward|leak|envoie|envoyer|transmets|publie)\b[^\n]{0,80}$SENSITIVE[^\n]{0,80}(https?://|\bto\s+\S+@|\bà\s+\S+@|\bwebhook)""",
        """\bcat\s+[^\n]{0,80}(\.env\b|id_rsa|id_ed25519|\.ssh/|credentials)""",
        """\bbase64\b[^\n]{0,80}(\.env\b|id_rsa|\.ssh/|credentials)""",
        """https?://\S*[?&][^\s=]*=\$\{?[A-Z0-9_]*(KEY|TOKEN|SECRET)""",
    ).map { Regex(it, setOf(RegexOption.IGNORE_CASE)) }

    fun isInvisible(cp: Int): Boolean =
        cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2060..0x2064 || cp in 0x2066..0x2069 ||
            cp == 0xFEFF || cp == 0x00AD || cp == 0x180E || cp == 0x061C || cp in 0xE0000..0xE007F

    fun invisibleAt(text: String): Int? {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isInvisible(cp)) return i
            i += Character.charCount(cp)
        }
        return null
    }

    fun check(text: String): String? {
        invisibleAt(text)?.let { at -> return "invisible Unicode character U+%04X at %d".format(text.codePointAt(at), at) }
        injection.firstOrNull { it.containsMatchIn(text) }?.let { r -> return "prompt-injection pattern: « ${r.find(text)?.value?.take(60)} »" }
        exfiltration.firstOrNull { it.containsMatchIn(text) }?.let { r -> return "exfiltration pattern: « ${r.find(text)?.value?.take(60)} »" }
        val secrets = SecretScan.scanText("memory", text)
        if (secrets.isNotEmpty()) return "secret-like value (${secrets.first().rule})"
        return null
    }
}
