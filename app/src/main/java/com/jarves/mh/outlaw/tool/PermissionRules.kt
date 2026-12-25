package com.jarves.mh.outlaw.tool

import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.ReadFileTool
import com.jarves.mh.outlaw.tool.fs.StrReplaceEditorTool
import java.io.File
import org.json.JSONObject

/**
 * Permission rules (scope 34; syntax in the style of Claude Code / OpenCode / Gemini CLI policy files):
 * `.outlaw/permissions.json` = `{"deny": ["shell(rm -rf*)", "web_fetch(domain:*.example.com)", "write_file(secrets/<any>)"],
 * "allow": ["shell(npm test*)"]}`. A rule is `tool(pattern)` or a bare `tool`; `*` is a wildcard; `mcp__*` matches names.
 *
 * - DENY rules apply in EVERY mode and win over everything: [RuleGuardedTool] refuses a denied call before any card is
 *   shown (the preview fails → the gate refuses with ERROR) and again in run() (Auto / READ, where no preview runs).
 * - ALLOW rules are the « Toujours autoriser » list: they are never matched here. [allowEntries] turns them into the
 *   broker's own list entries, matched only by the broker → `AllowReplyWriter` (source ALWAYS_LIST), so the single
 *   allow sink and the never-auto-approve invariant are unchanged. A NETWORK allow must name a domain; a DESTRUCTIVE
 *   tool is never allowable.
 */
class PermissionRules(val deny: List<Rule>, val allow: List<Rule>, val failClosed: Boolean = false) {
    data class Rule(val tool: String, val pattern: String?, val source: String) {
        private val toolRegex = wildcard(tool)
        private val patternRegex = pattern?.let { wildcard(it) }

        fun matches(toolName: String, subjects: List<String>): Boolean {
            if (!toolRegex.matches(toolName)) return false
            val p = patternRegex ?: return true
            return subjects.any { p.matches(it) }
        }
    }

    /**
     * The deny rule that blocks [call] on [spec], or null. With [context], every path subject is ALSO matched in its
     * canonical project-relative form (RV-H3 MUST 5: `a/../secrets/k`, `secrets//k`, `/workspace/<slug>/secrets/k`, the
     * host-absolute path and a symlink into `secrets/` all reach `write_file(secrets/<any>)`).
     */
    fun denied(spec: ToolSpec, call: ToolCall, context: ToolContext? = null, access: ToolAccess = spec.access): Rule? {
        // SHOULD 2: an unreadable permissions.json denies every non-read call instead of silently becoming empty.
        // [access] is the call's own access (Tool.accessFor): a str_replace_editor view reads, so it is not blocked here.
        if (failClosed && access != ToolAccess.READ) return MALFORMED
        val canon: ((String) -> String?)? = context?.let { c -> { p: String -> canonicalRel(p, c.hostWorkspace, c.guestWorkspace) } }
        val subjects = subjectsOf(spec.name, call.argumentsJson, canon)
        // A per-call READ of the editor (str_replace_editor view) is a file read: `read_file(secrets/*)` denies it too.
        val names = if (access == ToolAccess.READ && spec.access != ToolAccess.READ && spec.name == StrReplaceEditorTool.NAME) {
            listOf(spec.name, ReadFileTool.NAME)
        } else if (spec.name == com.jarves.mh.outlaw.tool.fs.ViewImageTool.NAME) {
            // RV-v24 MUST 2: looking at an image is reading the file: `read_file(secrets/*)` denies it too.
            listOf(spec.name, ReadFileTool.NAME)
        } else {
            listOf(spec.name)
        }
        return deny.firstOrNull { r -> names.any { n -> r.matches(n, subjects) } }
    }

    /**
     * ALLOW rules the broker can match, as its own « Toujours » entries (tool, raw JSON-encoded value, display, args key).
     * Only exact shell command prefixes and exact paths/URLs: no wildcard in the middle, nothing for DESTRUCTIVE tools,
     * a NETWORK tool only with an exact URL (`web_fetch(https://host/path)`).
     */
    fun allowEntries(specs: List<ToolSpec>): List<ApprovalProtocol.AllowEntry> = allow.mapNotNull { r ->
        val spec = specs.firstOrNull { it.name == r.tool } ?: return@mapNotNull null
        val value = r.pattern?.removeSuffix("*")?.trimEnd()?.takeIf { it.isNotEmpty() && '*' !in it } ?: return@mapNotNull null
        when (spec.access) {
            ToolAccess.DESTRUCTIVE -> null
            ToolAccess.NETWORK -> if (value.startsWith("https://") || value.startsWith("http://")) ApprovalProtocol.AllowEntry(r.tool, JSONObject.quote(value), value, "url") else null
            ToolAccess.EXEC -> ApprovalProtocol.AllowEntry(r.tool, JSONObject.quote(value), value, "command")
            else -> ApprovalProtocol.AllowEntry(r.tool, JSONObject.quote(value), value, "file_path")
        }
    }

    companion object {
        const val FILE = ".outlaw/permissions.json"
        val EMPTY = PermissionRules(emptyList(), emptyList())

        fun load(projectRoot: File): PermissionRules {
            val f = File(projectRoot, FILE)
            val own = if (!f.isFile) EMPTY else runCatching { parse(f.readText()) }.getOrDefault(PermissionRules(emptyList(), emptyList(), failClosed = true))
            return withPerson(own)
        }

        /**
         * 0.2.0 AA1/AA3: the person's « Règles » on top of a project's rules — every REFUSE / « Jamais » is a deny rule here,
         * and an ASK rule drops the project's allow entries for its tools (the card shows every time). Nothing is added to
         * any allow list.
         */
        fun withPerson(rules: PermissionRules, person: HumanRules.State = HumanRules.state.value): PermissionRules {
            val deny = HumanRules.denyRules(person)
            val ask = HumanRules.askTools(person)
            if (deny.isEmpty() && ask.isEmpty()) return rules
            return PermissionRules(rules.deny + deny, rules.allow.filter { it.tool !in ask }, rules.failClosed)
        }

        /** Project rules plus the person's app-level rules (both deny lists apply; allow lists add up). */
        fun merge(a: PermissionRules, b: PermissionRules) = PermissionRules(a.deny + b.deny, a.allow + b.allow, a.failClosed || b.failClosed)

        val MALFORMED = Rule("*", null, "$FILE (unreadable: fix it by hand; every change is refused until then)")

        fun parse(json: String): PermissionRules {
            val o = JSONObject(json)
            fun list(key: String): List<Rule> {
                val arr = o.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() }?.let(::parseRule) }
            }
            return PermissionRules(list("deny"), list("allow"))
        }

        /** `shell(git status*)` → Rule("shell", "git status*"); `web_fetch` → Rule("web_fetch", null). */
        fun parseRule(text: String): Rule? {
            val t = text.trim()
            val open = t.indexOf('(')
            if (open < 0) return if (t.matches(Regex("[A-Za-z0-9_*\\-]+"))) Rule(t, null, t) else null
            if (!t.endsWith(")")) return null
            val tool = t.substring(0, open).trim()
            if (tool.isEmpty()) return null
            return Rule(tool, t.substring(open + 1, t.length - 1).trim().ifEmpty { null }, t)
        }

        private fun wildcard(p: String): Regex = Regex(p.split('*').joinToString(".*") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL)

        /**
         * What a rule's pattern is matched against, per tool: a shell command AND each of its segments (so
         * `shell(rm -rf*)` also catches `cd x && rm -rf y`), file paths, `domain:<host>` + the URL for the web,
         * the git action line, or the raw arguments for any other tool.
         */
        fun subjectsOf(toolName: String, argumentsJson: String, canon: ((String) -> String?)? = null): List<String> {
            val args = Args.parse(argumentsJson) ?: return listOf(argumentsJson)
            val out = ArrayList<String>()
            fun path(p: String) {
                val t = p.trim()
                out += t.removePrefix("./")
                canon?.invoke(t)?.let { out += it }
            }
            args.str("command")?.let { c -> out += c.trim(); out += ShellSplit.segments(c) }
            listOfNotNull(args.str("file_path"), args.str("path")).forEach { path(it) }
            args.strList("paths")?.forEach { path(it) }
            args.str("url")?.let { u ->
                out += u
                hostOf(u)?.let { out += "domain:$it" }
            }
            args.str("query")?.let { out += it }
            args.str("action")?.let { a -> out += listOfNotNull(a, args.str("target")).joinToString(" ") }
            args.str("input")?.let { patch ->
                Regex("""^\*\*\* (?:(?:Add|Update|Delete) File|Move to): (.+)$""", RegexOption.MULTILINE).findAll(patch).forEach { path(it.groupValues[1]) }
            }
            if (out.isEmpty()) out += argumentsJson
            return out.distinct()
        }

        /**
         * [path] as a canonical project-relative path (`.`/`..`/`//` folded, guest- or host-absolute prefixes removed,
         * symlinks of the existing part resolved), or null when it is outside the project or unreadable.
         */
        fun canonicalRel(path: String, hostRoot: File, guestRoot: String): String? = runCatching {
            val root = hostRoot.canonicalFile
            val raw = path.trim().replace('\\', '/')
            if (raw.isEmpty() || '\u0000' in raw) return null
            val g = guestRoot.trimEnd('/')
            val rel = when {
                g.isNotEmpty() && (raw == g || raw.startsWith("$g/")) -> raw.removePrefix(g)
                raw == hostRoot.absolutePath || raw.startsWith(hostRoot.absolutePath + "/") -> raw.removePrefix(hostRoot.absolutePath)
                raw == root.path || raw.startsWith(root.path + "/") -> raw.removePrefix(root.path)
                raw.startsWith("/") || raw.startsWith("~") -> return null
                else -> raw
            }.trimStart('/')
            val normalized = File(root, rel).toPath().normalize().toFile()
            // Resolve symlinks on the part that exists; keep the not-yet-existing tail as spelled (normalised).
            var existing: File = normalized
            val tail = ArrayList<String>()
            while (!existing.exists()) {
                tail.add(0, existing.name)
                existing = existing.parentFile ?: return null
            }
            var resolved = existing.canonicalFile
            tail.forEach { resolved = File(resolved, it) }
            if (resolved != root && !resolved.path.startsWith(root.path + File.separator)) return null
            resolved.relativeTo(root).invariantSeparatorsPath
        }.getOrNull()

        fun hostOf(url: String): String? = Regex("""^[a-zA-Z][a-zA-Z0-9+.\-]*://(?:[^@/]*@)?([^/:?#]+)""").find(url.trim())?.groupValues?.get(1)?.lowercase()
    }
}

/**
 * Splits a shell line on `&&`, `||`, `;`, `|` and newlines, outside quotes.
 * Adapted from Gemini CLI packages/core/src/utils/shell-utils.ts (splitCommands), Copyright 2025 Google LLC,
 * Apache License 2.0 (assets/licenses/Apache-2.0.txt); re-written in Kotlin for Outlaw. See THIRD_PARTY_NOTICES.
 */
object ShellSplit {
    fun segments(command: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char? = null
        var i = 0
        fun flush() { cur.toString().trim().takeIf { it.isNotEmpty() }?.let { out += it }; cur.setLength(0) }
        while (i < command.length) {
            val c = command[i]
            when {
                quote != null -> { cur.append(c); if (c == quote) quote = null else if (c == '\\' && quote == '"' && i + 1 < command.length) { cur.append(command[i + 1]); i++ } }
                c == '\'' || c == '"' -> { quote = c; cur.append(c) }
                c == '\\' && i + 1 < command.length -> { cur.append(c).append(command[i + 1]); i++ }
                c == ';' || c == '\n' -> flush()
                c == '&' && command.getOrNull(i + 1) == '&' -> { flush(); i++ }
                c == '|' -> { flush(); if (command.getOrNull(i + 1) == '|') i++ }
                c == '&' -> flush()
                else -> cur.append(c)
            }
            i++
        }
        flush()
        return out
    }
}

/**
 * Wraps any tool with the project's deny rules (DENY wins in every mode). The preview of a denied call throws, which
 * the gate turns into a refusal before any card; run() re-checks for the calls that never preview (READ, Auto).
 */
class RuleGuardedTool(private val inner: Tool, private val rules: (ToolContext) -> PermissionRules) : Tool, CallAccess {
    class DeniedByRule(val rule: PermissionRules.Rule) : Exception("refused by the project's rule ${rule.source}")

    override val spec: ToolSpec get() = inner.spec

    /** RV-H3b MUST 1 (ii): the wrapper never hides the wrapped tool's per-call access (str_replace_editor view, shell curl). */
    override fun accessFor(call: ToolCall): ToolAccess = inner.accessFor(call)

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        rules(context).denied(spec, call, context, accessFor(call))?.let { throw DeniedByRule(it) }
        return inner.preview(call, context)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        rules(context).denied(spec, call, context, accessFor(call))?.let { r ->
            return ToolOutcome(content = "refused: DENIED by the project's rule ${r.source}; the action did not happen", summary = "refusé par la règle ${r.source}", isError = true)
        }
        return inner.run(call, context)
    }
}

/**
 * « Moins de demandes » (HARNESS_ALL 67): after the person allowed the same command [threshold] times, Outlaw offers to
 * add it to « Toujours autoriser ». It only SUGGESTS; the person confirms in the UI, which calls `ApprovalBroker.remember`
 * (never this class). Compound, destructive and network commands are never suggested.
 */
class AllowSuggestions(private val threshold: Int = 3) {
    data class Suggestion(val tool: String, val display: String, val entry: ApprovalProtocol.AllowEntry, val timesAllowed: Int)

    private val counts = LinkedHashMap<Pair<String, String>, Int>()
    private val dismissed = HashSet<Pair<String, String>>()

    /** Call after a person-allowed EXEC call ran (never for Auto runs, never for refusals). */
    @Synchronized
    fun recordAllowed(toolName: String, command: String) {
        val key = suggestionKey(command) ?: return
        val k = toolName to key
        counts[k] = (counts[k] ?: 0) + 1
    }

    @Synchronized
    fun dismiss(toolName: String, display: String) { dismissed += toolName to display }

    @Synchronized
    fun suggestions(): List<Suggestion> = counts.filter { (k, n) -> n >= threshold && k !in dismissed }.map { (k, n) ->
        Suggestion(k.first, k.second, ApprovalProtocol.AllowEntry(k.first, JSONObject.quote(k.second), k.second, "command"), n)
    }

    companion object {
        val INTERPRETERS = setOf(
            "node", "nodejs", "python", "python3", "python2", "bash", "sh", "zsh", "dash", "fish", "npx", "pnpx", "bunx", "uvx",
            "deno", "bun", "perl", "ruby", "php", "lua", "env", "sudo", "xargs", "eval", "exec", "nohup", "timeout", "nice", "busybox",
        )

        /** The stable prefix of a simple command (`npm test -- --watch` → `npm test`), or null when not suggestible. */
        fun suggestionKey(command: String): String? {
            val c = command.trim()
            if (c.isEmpty() || '\n' in c) return null
            if (listOf(";", "|", "&", "<", ">", "`", "$(").any { it in c }) return null
            if (ShellTool.accessFor(c) != ToolAccess.EXEC) return null
            val words = c.split(Regex("\\s+"))
            // SHOULD 7: a prefix « Toujours » on an interpreter or launcher would cover arbitrary code.
            if (words.first().substringAfterLast('/') in INTERPRETERS) return null
            val keep = words.takeWhile { !it.startsWith("-") && !it.contains('/') && !it.contains('=') }.take(2)
            return keep.joinToString(" ").takeIf { it.isNotEmpty() }
        }
    }
}
