package com.jarves.mh.outlaw.tool

import java.io.File

/**
 * `.outlawignore` (HARNESS_ALL 52): files and folders the agent must never read, list, search or edit — secrets,
 * keys, build output. Gitignore syntax: `#` comments, `!` re-includes, a trailing `/` matches directories only,
 * a leading `/` anchors at the project root, `*` stays inside one path segment, `**` crosses segments, `?` is one char.
 * [DEFAULT_SECRETS] apply even with no file (an `.env` is never sent to a model unless the person re-includes it).
 * [NOISE_DIRS] are skipped when walking (list, glob, grep) but stay readable by explicit path.
 */
class IgnoreRules(patterns: List<String>) {
    private data class Rule(val regex: Regex, val negated: Boolean, val dirOnly: Boolean, val source: String)

    private val rules: List<Rule> = patterns.mapNotNull(::compile)

    /** True when [relPath] (project-relative, `/`-separated) is ignored. [isDir]: the path is a directory. */
    fun isIgnored(relPath: String, isDir: Boolean = false): Boolean {
        val path = relPath.replace('\\', '/').trim('/')
        if (path.isEmpty()) return false
        // A path is ignored when it or any parent directory is (gitignore: a re-include cannot revive a child of an ignored dir).
        val segments = path.split('/')
        for (i in 1 until segments.size) {
            if (matchState(segments.take(i).joinToString("/"), true) == true) return true
        }
        return matchState(path, isDir) == true
    }

    /** The pattern that hides [relPath], for the error message (null when not ignored). */
    fun why(relPath: String, isDir: Boolean = false): String? {
        if (!isIgnored(relPath, isDir)) return null
        val path = relPath.replace('\\', '/').trim('/')
        return rules.lastOrNull { !it.negated && (!it.dirOnly || isDir) && it.regex.matches(path) }?.source
            ?: rules.lastOrNull { !it.negated }?.source ?: "ignored"
    }

    private fun matchState(path: String, isDir: Boolean): Boolean? {
        var state: Boolean? = null
        for (r in rules) {
            if (r.dirOnly && !isDir) continue
            if (r.regex.matches(path)) state = !r.negated
        }
        return state
    }

    companion object {
        const val FILE_NAME = ".outlawignore"

        val DEFAULT_SECRETS: List<String> = listOf(
            ".env", ".env.*", "!.env.example", "!.env.sample", "*.pem", "*.key", "*.p12", "*.pfx", "*.jks", "*.keystore",
            "id_rsa*", "id_ed25519*", "id_ecdsa*", ".netrc", ".npmrc", ".pypirc", "secrets/", ".outlaw/approvals/",
        )

        val NOISE_DIRS: Set<String> = setOf(".git", "node_modules", "build", ".gradle", ".idea", "__pycache__", ".venv", "venv", "dist", "target", ".next", ".cache")

        /** The project's rules: defaults first, then `.outlawignore` lines (which may re-include a default with `!`). */
        fun load(projectRoot: File): IgnoreRules {
            val file = File(projectRoot, FILE_NAME)
            val own = if (file.isFile) runCatching { file.readLines() }.getOrDefault(emptyList()) else emptyList()
            return IgnoreRules(DEFAULT_SECRETS + own)
        }

        val NONE = IgnoreRules(emptyList())

        private fun compile(line: String): Rule? {
            var p = line.trimEnd()
            if (p.isBlank() || p.startsWith("#")) return null
            val negated = p.startsWith("!")
            if (negated) p = p.substring(1)
            if (p.startsWith("\\")) p = p.substring(1)
            val dirOnly = p.endsWith("/")
            p = p.trimEnd('/')
            if (p.isEmpty()) return null
            val anchored = p.startsWith("/") || p.trimStart('/').contains('/')
            p = p.trimStart('/')
            val body = globToRegex(p)
            val regex = if (anchored) Regex(body) else Regex("(?:.*/)?$body")
            return Rule(regex, negated, dirOnly, line.trim())
        }

        /** Glob → regex body: double star crosses `/`, single star and `?` stay in one segment. */
        fun globToRegex(glob: String): String {
            val sb = StringBuilder()
            var i = 0
            while (i < glob.length) {
                val c = glob[i]
                when {
                    c == '*' && i + 1 < glob.length && glob[i + 1] == '*' -> {
                        val slashAfter = i + 2 < glob.length && glob[i + 2] == '/'
                        sb.append(if (slashAfter) "(?:.*/)?" else ".*")
                        i += if (slashAfter) 3 else 2
                        continue
                    }
                    c == '*' -> sb.append("[^/]*")
                    c == '?' -> sb.append("[^/]")
                    c == '[' -> {
                        val end = glob.indexOf(']', i + 1)
                        if (end > i) {
                            sb.append('[').append(glob.substring(i + 1, end).replace("\\", "\\\\").replace("!", "^")).append(']')
                            i = end + 1
                            continue
                        }
                        sb.append("\\[")
                    }
                    "\\.^$+{}()|".indexOf(c) >= 0 -> sb.append('\\').append(c)
                    else -> sb.append(c)
                }
                i++
            }
            return sb.toString()
        }
    }
}
