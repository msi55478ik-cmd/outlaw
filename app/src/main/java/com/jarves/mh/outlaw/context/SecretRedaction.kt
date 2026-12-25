package com.jarves.mh.outlaw.context

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * What the context engine writes into the person's project (OUTLAW.md « remember » lines, vaccins rules) and what it
 * keeps from tool errors must never carry a credential: an error line like `invalid key sk-proj-…` or a pasted
 * `Authorization: Bearer eyJ…` would otherwise land in a committed file and in every later system prompt (RV-H5 MUST 4, S8).
 * Own code (lane H5b); the token shapes are the vendors' public key formats.
 */
object SecretRedaction {
    const val MASK = "‹secret›"

    private val PATTERNS: List<Pair<Regex, String>> = listOf(
        // URL user-info: https://user:pass@host → https://‹secret›@host
        Regex("(?i)\\b([a-z][a-z0-9+.-]*://)[^\\s/@:]+:[^\\s/@]+@") to "$1$MASK@",
        // Authorization headers and bearer/basic tokens.
        Regex("(?i)\\b(bearer|basic)\\s+[A-Za-z0-9._~+/=-]{8,}") to "$1 $MASK",
        // key=value / key: value for secret-sounding keys (the key name is kept, the value masked).
        Regex(
            "(?i)\\b((?:[a-z0-9_.-]*)(?:api[_-]?key|apikey|access[_-]?key|secret|token|passwd|password|pwd|authorization|credential|cookie)[a-z0-9_.-]*)" +
                "(\\s*[=:]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;]+)",
        ) to "$1$2$MASK",
        // Vendor key shapes.
        Regex("\\bsk-(?:ant-|proj-|or-|live-|test-)?[A-Za-z0-9_-]{8,}") to MASK,
        Regex("\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{8,}") to MASK,
        Regex("\\bgithub_pat_[A-Za-z0-9_]{8,}") to MASK,
        Regex("\\bglpat-[A-Za-z0-9_-]{8,}") to MASK,
        Regex("\\bAIza[0-9A-Za-z_-]{10,}") to MASK,
        Regex("\\bxox[abposr]-[A-Za-z0-9-]{6,}") to MASK,
        Regex("\\b(?:AKIA|ASIA)[0-9A-Z]{12,}") to MASK,
        Regex("\\bhf_[A-Za-z0-9]{10,}") to MASK,
        Regex("\\bnpm_[A-Za-z0-9]{10,}") to MASK,
        // JWTs.
        Regex("\\beyJ[A-Za-z0-9_-]{6,}\\.[A-Za-z0-9_-]{6,}(?:\\.[A-Za-z0-9_-]+)?") to MASK,
        // PEM private keys (one line or many).
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)") to MASK,
        // Any other long random-looking token: 24+ chars mixing digits, upper and lower case (paths, kebab-case names
        // and hex hashes do not match).
        Regex("(?<![A-Za-z0-9_-])(?=[A-Za-z0-9_-]*\\d)(?=[A-Za-z0-9_-]*[A-Z])(?=[A-Za-z0-9_-]*[a-z])[A-Za-z0-9_-]{24,}(?![A-Za-z0-9_-])") to MASK,
    )

    /** [text] with every secret-shaped token replaced by [MASK]. */
    fun redact(text: String): String {
        var out = text
        for ((re, repl) in PATTERNS) out = re.replace(out, repl)
        return out
    }
}

/**
 * Project-file safety for the context engine (RV-H5 MUST 3): a cloned repository can ship `OUTLAW.md` or `.outlaw` as a
 * symlink to a file of the app (a CLI token) or anywhere else on the phone. Every read and write of ours goes through
 * these checks: the canonical path must stay inside the project, and writes never follow a link.
 */
object ProjectFiles {
    /** True when [f] (resolved through every link) is [root] or under it. */
    fun inside(root: File, f: File): Boolean = runCatching {
        val r = root.canonicalPath
        val c = f.canonicalPath
        c == r || c.startsWith(r + File.separator)
    }.getOrDefault(false)

    fun isLink(f: File): Boolean = Files.isSymbolicLink(f.toPath())

    /**
     * Writes [text] to [f] atomically without following links: a temp file created fresh next to it (CREATE_NEW, so a
     * planted link under the temp name is refused) is moved over [f] (a link at [f] is replaced, not written through).
     * Refuses when [f]'s folder resolves outside [root].
     */
    fun writeAtomic(root: File, f: File, text: String) {
        val parent = f.absoluteFile.parentFile ?: throw IllegalStateException("no parent folder")
        check(inside(root, parent)) { "refused: ${parent.name} leaves the project" }
        if (!parent.exists()) {
            parent.mkdirs()
            check(inside(root, parent)) { "refused: ${parent.name} leaves the project" }
        }
        val tmp = File(parent, "." + f.name + ".tmp")
        Files.deleteIfExists(tmp.toPath())
        Files.write(tmp.toPath(), text.toByteArray(Charsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)
        try {
            val atomic = runCatching {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }.isSuccess
            if (!atomic) Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(tmp.toPath())
        }
    }
}
