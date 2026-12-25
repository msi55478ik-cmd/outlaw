package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import org.json.JSONObject

/**
 * The file protocol between Outlaw's PreToolUse hook script (inside Linux) and the app.
 *
 * agy runs the hook synchronously for each tool call. The script answers read-only tools (and `outlaw-ask`) at
 * once, otherwise writes the raw PreToolUse JSON to requests/<slug>__<id>.json, connects to the app's loopback
 * [ApprovalChannel] and prints the answer it receives on that connection (at most [WAIT_SECONDS]). No answer = deny.
 * SEC-P5 (P5): no file in the guest is ever read as an answer, and the "Toujours autoriser" list is app-private.
 * Everything lives under the Linux HOME so it works whatever directories agy was started with.
 */
object ApprovalProtocol {
    const val HOOK_NAME = "outlaw-approval"
    const val GUEST_SCRIPT = "/root/.outlaw/approval-hook.sh"
    const val HOME_SCRIPT = ".outlaw/approval-hook.sh"
    const val HOME_DIR = ".outlaw/approvals"
    /**
     * OUTLAW 0.2.2 B2 (Top 20 n°8, Grok): a card — one from a background task included — waits 30 minutes for the
     * person's tap, then expires as « Expirée — rien n'a été fait » (no answer is still a refusal, never an allow).
     * Every wait, stale check, notification timeout and hook handler timeout derives from this one value.
     */
    const val WAIT_SECONDS = 1800
    /** agy's per-handler timeout must outlive the script's own wait. */
    const val HANDLER_TIMEOUT_SECONDS = WAIT_SECONDS + 30
    const val SEP = "__"

    fun hookCommand(slug: String): String = "sh $GUEST_SCRIPT $slug"

    /**
     * R4-M1: agy's built-in LOCAL read tools, by exact name. These alone pass without a card; every other
     * name (url/web/search tools, any MCP tool, a tool agy adds later) asks.
     *
     * v22-mcp R2: deliberately NO exemption for the app's own `outlaw` bridge tools (Claude has one, `mcp__outlaw__*`,
     * checked on the real binary). agy's MCP tool name in this payload is unverified (prefixed `mcp_<server>_<tool>` or the
     * `call_mcp_tool` dispatcher; plugin servers become `<plugin>_<server>`), so a prefix rule could also match a server the
     * app does not control. The cost is a second card (agy's, then the bridge's), never a skipped one. V22AgyBridgeNamesTest.
     */
    val READ_ONLY_TOOLS: Set<String> = linkedSetOf(
        "view_file", "list_dir", "grep_search", "find_by_name", "codebase_search", "view_file_outline", "view_code_item",
    )

    fun isReadOnly(tool: String): Boolean = tool in READ_ONLY_TOOLS

    /** v22-chatfix: every engine's read tool names, lowercased, for [kindOf] only (what passes is decided elsewhere). */
    private val READ_TOOL_NAMES: Set<String> = setOf(
        "view_file", "list_dir", "view_file_outline", "view_code_item", "read_file", "list_directory", "read_many_files", "read",
    )

    internal val COMMAND_KEYS = listOf("CommandLine", "commandLine", "command", "Command", "cmd")
    private val PATH_KEYS = listOf("TargetFile", "targetFile", "target_file", "AbsolutePath", "absolutePath", "file_path", "filePath", "FilePath", "path", "Path", "Url", "url")
    private val NEW_TEXT_KEYS = listOf("CodeContent", "codeContent", "content", "ReplacementContent", "replacementContent", "new_string", "newString")
    private val OLD_TEXT_KEYS = listOf("TargetContent", "targetContent", "old_string", "oldString")

    /** What the app keeps per pending request, beyond the UI's [ApprovalRequest]. */
    data class Pending(
        val request: ApprovalRequest,
        val slug: String,
        val rawValue: String?,
        val key: String? = null,
        /** RV-H3 MUST 4: the native port said `outlaw.canAlwaysAllow = false` — no « Toujours » button, never remembered, never matched against the list. */
        val alwaysRefused: Boolean = false,
        /** Approvals rework: what the level's classifier says this call does (« L’agent veut … »); null in « Prudent ». */
        val askKind: ActionKind? = null,
        /** Design critic B1 R2 M3: the family a « Toujours pour ce projet » would cover (« npm »), every level; null = exact match. */
        val family: String? = null,
    )

    fun kindOf(tool: String): ApprovalKind {
        val t = tool.lowercase()
        return when {
            // v22-chatfix: a READ tool is never « a file edit » because its name holds "file" (agy 1.3.4's read_file, view_file).
            t in READ_TOOL_NAMES -> ApprovalKind.OTHER
            // 0.4.3: "bash" is Claude Code's command tool (Bash), asked through the same broker.
            listOf("command", "shell", "exec", "terminal", "bash").any { it in t } || t.startsWith("run_") -> ApprovalKind.COMMAND
            "delete" in t || "remove" in t -> ApprovalKind.FILE_DELETE
            listOf("write", "edit", "replace", "create", "file", "patch").any { it in t } -> ApprovalKind.FILE_EDIT
            listOf("url", "fetch", "browser", "web", "http").any { it in t } -> ApprovalKind.NETWORK
            else -> ApprovalKind.OTHER
        }
    }

    /** Parses one request file; null when it is not ours or not JSON. Tolerant of unknown arg names. */
    fun parseRequest(fileName: String, body: String, createdAt: Long): Pending? {
        if (!fileName.endsWith(".json")) return null
        val id = fileName.removeSuffix(".json")
        val slug = id.substringBefore(SEP, "").ifEmpty { return null }
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val call = root.optJSONObject("toolCall") ?: return null
        val tool = call.optString("name", "").ifEmpty { "tool" }
        val args = call.optJSONObject("args") ?: call.optJSONObject("arguments") ?: JSONObject()
        val kind = kindOf(tool)
        val keys = if (kind == ApprovalKind.COMMAND) COMMAND_KEYS + PATH_KEYS else PATH_KEYS + COMMAND_KEYS
        val key = keys.firstOrNull { args.optString(it, "").isNotBlank() }
            ?: args.keys().asSequence().firstOrNull { args.opt(it) is String && args.optString(it).isNotBlank() }
        val value = key?.let { args.optString(it) }.orEmpty()
        val raw = key?.let { rawStringValue(body, it, value) }
        val preview = if (kind == ApprovalKind.FILE_EDIT) diffPreview(args) else null
        val base = ApprovalRequest(
            id = id,
            tool = tool,
            kind = kind,
            summary = "",
            commandOrPath = value.ifEmpty { tool },
            diffPreview = preview,
            createdAt = createdAt,
            projectId = slug,
        )
        // RV-H3 MUST 4: a native request carries its own verdict on « Toujours » (DESTRUCTIVE, compound, network…);
        // the tool name alone cannot say it, and offering a button the port then refuses kills the tool silently.
        val alwaysRefused = root.optJSONObject("outlaw")?.let { it.has("canAlwaysAllow") && !it.optBoolean("canAlwaysAllow", false) } ?: false
        val request = base.copy(canAlwaysAllow = !alwaysRefused && key != null && canRemember(base))
        return Pending(
            request,
            slug,
            raw,
            key,
            alwaysRefused,
        )
    }

    /** The value exactly as agy encoded it (Go escapes &, <, > as \\u0026…), so the script's literal match works. */
    internal fun rawStringValue(body: String, key: String, decoded: String): String {
        return fieldRaw(body, key) ?: JSONObject.quote(decoded)
    }

    private fun diffPreview(args: JSONObject): String? {
        val new = NEW_TEXT_KEYS.firstOrNull { args.has(it) }?.let { args.optString(it) } ?: return null
        val old = OLD_TEXT_KEYS.firstOrNull { args.has(it) }?.let { args.optString(it) }
        val lines = buildList {
            old?.lines()?.forEach { add("-$it") }
            new.lines().forEach { add("+$it") }
        }
        val shown = lines.take(MAX_PREVIEW_LINES)
        return (shown + if (lines.size > shown.size) listOf("… +${lines.size - shown.size}") else emptyList()).joinToString("\n")
    }

    /** A deny reply. Anyone may deny (Refuser, timeout, stop, orphan drain): deny is always safe. */
    fun denyJson(reason: String? = null): String = replyJson(false, reason)

    /** An allow reply: ONLY [AllowReplyWriter] may call this (NeverAutoApproveInvariantTest). */
    internal fun allowJson(reason: String): String = replyJson(true, reason)

    fun replyJson(allow: Boolean, reason: String? = null): String {
        val o = JSONObject().put("decision", if (allow) "allow" else "deny")
        if (!reason.isNullOrBlank()) o.put("reason", reason)
        return o.toString() + "\n"
    }

    /**
     * One "Toujours autoriser" entry: the tool, its value as agy encodes it, what the UI shows, and the args
     * field the value was taken from. An entry without a field (written before 0.4) never matches.
     * B4.4 C: [expiresAt] is when the grant ends (epoch ms); 0 = a grant saved before 4.4, which counts as ended.
     */
    data class AllowEntry(val tool: String, val raw: String, val display: String, val key: String? = null, val expiresAt: Long = 0L) {
        fun line(): String = listOf(tool, raw, display, key.orEmpty(), expiresAt.coerceAtLeast(0).toString())
            .joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }

        /** Whole days left, rounded up (the last day reads 1); 0 once ended. */
        fun daysLeft(now: Long): Int = if (expiresAt <= now) 0 else ((expiresAt - now + DAY_MS - 1) / DAY_MS).toInt()
    }

    private const val DAY_MS: Long = 86_400_000L

    /** B4.4 C: a « Toujours » grant lasts seven days, then its card comes back once and the person decides again. */
    const val ALWAYS_TTL_MS: Long = 7 * DAY_MS

    /** The grants still running at [now] (an ended or pre-4.4 grant never matches). */
    fun live(entries: List<AllowEntry>, now: Long): List<AllowEntry> = entries.filter { it.expiresAt > now }

    fun parseAllow(text: String): List<AllowEntry> = text.lines().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) null
        else AllowEntry(parts[0], parts[1], parts.getOrNull(2)?.ifBlank { null } ?: parts[1], parts.getOrNull(3)?.ifBlank { null }, parts.getOrNull(4)?.trim()?.toLongOrNull()?.coerceAtLeast(0) ?: 0L)
    }

    private val KEY_NAME = Regex("[A-Za-z0-9_]+")
    /** Shell operators (raw and as Go encodes them) that must not follow a remembered command prefix. */
    private val OPERATORS = listOf(";", "|", "&", "<", ">", "`", "$(", "\\u0026", "\\u003c", "\\u003e", "\\n", "\\r")

    /** The encoded string value of [key] inside the tool call only (never the cwd or another top-level field). */
    internal fun fieldRaw(body: String, key: String): String? {
        val at = body.indexOf("\"toolCall\"")
        if (at < 0) return null
        return Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*(\"(?:[^\"\\\\]|\\\\.)*\")").find(body, at)?.groupValues?.get(1)
    }

    /**
     * Same rule as the script (minor 1): same tool (or "*"), and the remembered value equals the same field of
     * this call, or, for a command field, is a prefix ending at a space and the rest carries no shell operator
     * ("npm test" covers "npm test -- --watch", never "npm test && curl …").
     */
    fun matchesAllow(entries: List<AllowEntry>, tool: String, body: String): Boolean = entries.any { e ->
        if (e.tool != tool && e.tool != "*") return@any false
        val key = e.key?.takeIf { KEY_NAME.matches(it) } ?: return@any false
        val cur = fieldRaw(body, key) ?: return@any false
        if (cur == e.raw) return@any true
        if (key !in COMMAND_KEYS) return@any false
        // R1 (A1 follow-up): a build's « Toujours » matches that exact command only; extra words such as
        // `--init-script=/tmp/x.gradle` or `-Dorg.gradle…` after it would make Gradle run code the person never saw.
        // R2 S1: nor any command whose words the shell would rewrite (quotes, backslashes, globs): the prefix would not
        // mean what the person saw. `npm test -- --watch` still extends « npm test »; `npm test -- --grep 'auth'` asks.
        if (SafeAutoAllow.mayBuild(cur) || cur.drop(1).dropLast(1).any { it in "'\\\"*?[{~" }) return@any false
        val pre = e.raw.removeSuffix("\"") + " "
        cur.startsWith(pre) && OPERATORS.none { it in cur.substring(pre.length) }
    }

    /**
     * Guest 2026-10-26 10:30 (« fais ce que les meilleurs harness font »): a « Toujours pour ce projet » rule covers the
     * command's whole FAMILY in that project — `npm test` remembered also lets `npm install lodash` and `npm run build`
     * through — not one exact string. Same program (its basename, after any VAR=value prefixes), one plain command: no
     * shell operator, no quote, glob or brace the shell would rewrite, and never through a wrapper that runs another
     * program (sh -c, env, sudo, xargs, eval…). A build tool's family never takes a path outside the project (an
     * absolute path or `..`: `--init-script=/tmp/x.gradle` would run code the person never saw). The broker adds the
     * rest: never the hard-deny list, never a protected file, and a build-file change brings the card back.
     */
    fun matchesFamily(entries: List<AllowEntry>, tool: String, body: String): Boolean = entries.any { e ->
        if (e.tool != tool && e.tool != "*") return@any false
        val key = e.key?.takeIf { KEY_NAME.matches(it) && it in COMMAND_KEYS } ?: return@any false
        val cur = fieldRaw(body, key) ?: return@any false
        val text = cur.removeSurrounding("\"")
        if (OPERATORS.any { it in text } || text.any { it in "'\\\"*?[{~" }) return@any false
        val program = familyOf(e.raw.removeSurrounding("\"")) ?: return@any false
        if (familyOf(text) != program) return@any false
        // Code critic B1 R4 S3: drop the VAR= words and the program word by index (like familyOf); every assignment's value
        // and, for a build tool, every word after the program is checked for a path outside the project.
        val words = text.trim().split(Regex("\\s+"))
        val assigns = words.takeWhile { Regex("[A-Za-z_][A-Za-z0-9_]*=.*").matches(it) }
        fun outside(w: String) = w.startsWith("/") || "=/" in w || ".." in w
        assigns.none { outside(it.substringAfter('=')) } &&
            !(SafeAutoAllow.mayBuild(text) && words.drop(assigns.size + 1).any(::outside))
    }

    /**
     * The program a command line runs, after VAR=value prefixes; null for a wrapper or an empty line. Code critic B1 R3 M2:
     * the program as WRITTEN decides the family, so a copy elsewhere never rides a rule: a bare name (found on PATH) and a
     * system folder's program (`/usr/bin/npm`) give the name; a path inside the project gives that path (`./gradlew`,
     * `scripts/build.sh`, with or without `./`); a path outside it (absolute, `..`, `~`: /tmp/x/gradlew, ../other/gradlew,
     * /sdcard/Download/npm) has no family at all.
     */
    internal fun familyOf(command: String): String? {
        val words = command.trim().split(Regex("\\s+")).dropWhile { Regex("[A-Za-z_][A-Za-z0-9_]*=.*").matches(it) }
        val written = words.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val program = when {
            '/' !in written -> written
            FAMILY_SYSTEM_DIRS.any { written.startsWith("$it/") && '/' !in written.removePrefix("$it/") } -> written.substringAfterLast('/')
            written.startsWith("/") || written.startsWith("~") || written.split('/').any { it == ".." } -> return null
            else -> "./" + written.removePrefix("./").split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
        }
        return program.takeIf { it.substringAfterLast('/') !in FAMILY_WRAPPERS && it != "./" }
    }

    /** « npm (projet) »: the family a « Toujours pour ce projet » rule covers, for the card and the Approbations list. */
    fun familyName(command: String): String? {
        if (OPERATORS.any { it in command } || command.any { it in "'\\\"*?[{~" }) return null
        return familyOf(command)?.removePrefix("./")
    }

    /**
     * Design critic B1 R2 M3: the family (« npm ») a remembered command covers in project [slug], as the broker applies
     * it — a plain command whose kind stays inside the project (SAFE) — or null when the rule keeps its exact match.
     */
    fun familyRuleName(slug: String, command: String, resolve: ((String) -> java.io.File?)? = null): String? {
        val name = familyName(command) ?: return null
        val kind = runCatching { ApprovalPolicy.classifyCommand(command, "/workspace/$slug", ApprovalPolicy.Context(slug, resolve)) }.getOrNull() ?: return null
        return name.takeIf { kind.risk == ActionRisk.SAFE }
    }

    private val FAMILY_SYSTEM_DIRS = listOf("/usr/bin", "/bin", "/usr/local/bin", "/usr/sbin", "/sbin")

    private val FAMILY_WRAPPERS = setOf(
        "sh", "bash", "zsh", "dash", "ash", "ksh", "fish", "env", "sudo", "su", "doas", "eval", "exec", "xargs", "busybox", "toybox",
        "nohup", "timeout", "nice", "ionice", "time", "command", "builtin", "watch", "strace", "chroot", "proot", "script", "parallel",
    )

    private val DESTRUCTIVE = Regex("""(^|[\s;&|(])(rm\s+-[a-zA-Z]*[rRf]|rm\s+--(recursive|force)|git\s+push\b.*(\s-f\b|--force)|git\s+(reset\s+--hard|clean\s+-[a-zA-Z]*f)|mkfs|dd\s|chmod\s+-R|chown\s+-R|sudo\b)""")

    /**
     * Minor 3 / R4-M2: whether "Toujours autoriser" may be offered for this request. Not for multi-command lines,
     * pipes, redirections, substitutions, or destructive commands (rm -rf, force push, reset --hard…).
     * The broker refuses to remember those even if asked; the card should hide the button (lane D).
     */
    fun canRemember(request: ApprovalRequest): Boolean {
        // Outlaw 0.1.1 final (promise B, item 13): the network, a push and a file edit that reached the person (in-project
        // writes no longer ask, so it is outside the project or a secret) are never remembered.
        if (request.kind == ApprovalKind.NETWORK || request.kind == ApprovalKind.FILE_EDIT) return false
        if (request.kind != ApprovalKind.COMMAND) return request.kind != ApprovalKind.FILE_DELETE
        if (com.jarves.mh.ui.tools.ApprovalRisk.isPush(request.commandOrPath)) return false
        val c = request.commandOrPath
        if (c.isBlank() || '\n' in c) return false
        if (listOf(";", "|", "&", "<", ">", "`", "$(").any { it in c }) return false
        return !DESTRUCTIVE.containsMatchIn(c)
    }

    private const val MAX_PREVIEW_LINES = 40

    /**
     * The hook script, written to [GUEST_SCRIPT] whenever approval mode is switched on (and re-checked before each
     * launch). SEC-P5: it carries this process's [ApprovalChannel] port, so it changes when the app restarts.
     */
    val SCRIPT: String get() = script(ApprovalChannel.port(), fast = runCatching(fastPathOn).getOrDefault(false))

    /**
     * beta3 (Guest 2026-10-24 15:54 PDT, chantier 2b): true while « Mode strict » is OFF — the app sets it next to the
     * broker's safe list. Baked into the script as `fast=1|0`; [ApprovalGuard] rewrites the script before every launch
     * when it differs, so turning Mode strict on switches the fast path off from the next agent launch.
     */
    @Volatile
    var fastPathOn: () -> Boolean = { false }

    /** Claude Code's and Gemini CLI's read tools (agy's are [READ_ONLY_TOOLS]); fast-pathed only inside the project. */
    val READ_EXTRA_TOOLS: Set<String> = linkedSetOf("Read", "Glob", "Grep", "LS", "read_file", "list_directory", "glob", "search_file_content", "read_many_files")

    /**
     * R3 M1: the read tools that SEARCH below a folder (content, not one named file): agy's grep_search /
     * codebase_search, Claude Code's Grep, Gemini CLI's search_file_content / read_many_files. Each one runs the secret
     * walk ([SecretPaths.findArgs]) whatever the fast path says; read_many_files also walks the project (its relative
     * globs resolve there). The Gemini names are checked if a Gemini call reaches this script; no Gemini route does
     * in 2.2 (no Gemini hook is installed; ACP calls do not come here).
     */
    val SEARCH_TOOLS: List<String> = listOf("grep_search", "codebase_search", "Grep", "search_file_content", "read_many_files", "grep")

    /** The argument names a read tool carries its path in (agy, Claude Code, Gemini CLI). */
    val READ_PATH_KEYS: List<String> = listOf(
        "AbsolutePath", "DirectoryPath", "SearchPath", "SearchDirectory", "TargetFile", "file_path", "filePath", "path", "Path",
        "absolute_path", "dir_path", "directory", "File", "file",
    )

    private fun sha256(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /**
     * 2.0 item 3: the hook's unix-socket client (perl-base ships in every Ubuntu rootfs; IO::Socket::UNIX is core).
     * Exit 3 = could not connect (module or socket missing): the hook falls back to the loopback socket. Otherwise it
     * prints the app's one answer line, or nothing (EOF, or no answer within the wait = exit 4) — a deny for the hook.
     * No single quote inside (it sits in a single-quoted shell word).
     */
    val UNIX_CLIENT: String get() =
        "eval { require IO::Socket::UNIX; 1 } or exit 3; " +
            "my \$s = IO::Socket::UNIX->new(Peer => \$ARGV[0]) or exit 3; " +
            "my \$l = <STDIN>; print \$s \$l; " +
            "local \$SIG{ALRM} = sub { exit 4 }; alarm(\$ARGV[1] + 0); " +
            "my \$a = <\$s>; print \$a if defined \$a; exit 0"

    fun script(port: Int, fast: Boolean = false, workspaceRoot: String = "/workspace"): String = """
#!/bin/sh
# Outlaw approval hook for agy (PreToolUse). Installed and overwritten by the Outlaw app.
# stdin: agy's PreToolUse JSON. stdout: {"decision": "allow"|"deny", "reason": ...}.
# The request goes in requests/<slug>__<id>.json; the answer comes back on the app's loopback socket (SEC-P5).
slug="${'$'}{1:-default}"
base="${'$'}{OUTLAW_APPROVAL_DIR:-/root/.outlaw/approvals}"
wait_s="${'$'}{OUTLAW_APPROVAL_WAIT:-600}"
in="${'$'}(cat)"
# Critic 5 m13: the tool name is toolCall's OWN "name" (depth 1 of that object, outside any string),
# never a "name" inside its args (MCP tools take a name arg) whatever the key order. No awk, or no
# toolCall: the name stays empty and the call asks.
tool="${'$'}(printf '%s' "${'$'}in" | tr '\n' ' ' | awk '{
  s = ${'$'}0; i = index(s, "\"toolCall\""); if (i == 0) exit
  s = substr(s, i + 10); n = length(s); d = 0; ins = 0; esc = 0; cur = ""; last = ""; want = 0
  for (j = 1; j <= n; j++) {
    c = substr(s, j, 1)
    if (ins) {
      if (esc) { esc = 0; cur = cur c; continue }
      if (c == "\\") { esc = 1; cur = cur c; continue }
      if (c == "\"") { ins = 0; if (want && d == 1) { print cur; exit } last = cur; continue }
      cur = cur c; continue
    }
    if (c == "\"") { ins = 1; cur = ""; continue }
    if (c == "{") { d++; want = 0; last = ""; continue }
    if (c == "}") { d--; if (d <= 0) exit; last = ""; continue }
    if (c == ":") { want = (d == 1 && last == "name"); last = ""; continue }
    if (c == "," || c == "[" || c == "]") { want = 0; last = ""; continue }
  }
}' 2>/dev/null)"
allow() { printf '{"decision":"allow","reason":"%s"}\n' "${'$'}1"; exit 0; }
# beta3 (Guest 2026-10-24 15:54 PDT): the hook's own tools are the system's, never a copy an agent dropped on PATH.
PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; export PATH
fast="@FAST@"
ws="${'$'}{OUTLAW_WS_ROOT:-@WS@}"
slugok=1
case "${'$'}slug" in ""|.*|*[!A-Za-z0-9._-]*) fast=0; slugok=0;; esac
flat="${'$'}(printf '%s' "${'$'}in" | tr '\n' ' ')"
flat="${'$'}{flat#*\"toolCall\"}"
# Critic R10 S1-r10: the Claude Code route is the forwarder's request (it always starts with this exact prefix and puts
# the session cwd in args.cwd); a model's text cannot put it there. Any other request is agy's (or another engine's).
claude=0
case "${'$'}in" in '{"engine":"claude",'*) claude=1;; esac
# A3 (2.1): a secret is never read without the person — one denylist shared with Claude's hook and the safe list
# (SecretPaths): .env*, keys and keystores, .git/ .agents/ .outlaw/ .ssh/, the CLIs' credential homes, /proc/…
@IS_SECRET@
# beta3 2b: a READ strictly inside /workspace/<slug> (symlinks and .. resolved by realpath -m) passes at once, without the
# app round trip; a secret anywhere always goes to the card. A3 (2.1): a read OUTSIDE the project asks too (every
# absolute path in the call counts, whatever its key), for agy's own read tools as well.
case "${'$'}tool" in
  @READ_ONLY@|@READ_EXTRA@)
    # R2 NIT: a search's own text (agy Query, a regex Pattern) is not a path, even when it starts with / (`/api/v1`).
    flatp="${'$'}(printf '%s' "${'$'}flat" | sed -E 's/"(Query|Pattern|pattern|cwd)"[[:space:]]*:[[:space:]]*"([^"\\]|\\.)*"//g')"
    # R3: the session cwd Claude Code forwards is checked on its own below (inside the project, never a secret) and is
    # the search root only when the call names no path.
    cwdv="${'$'}(printf '%s' "${'$'}flat" | grep -oE '"cwd"[[:space:]]*:[[:space:]]*"/([^"\\]|\\.)*"' | head -n 1 | sed -E 's/^"cwd"[[:space:]]*:[[:space:]]*"//; s/"${'$'}//')"
    cwdr=""
    vals="${'$'}( (for k in @READ_PATH_KEYS@; do printf '%s' "${'$'}flat" | grep -oE "\"${'$'}k\"[[:space:]]*:[[:space:]]*\"([^\"\\\\]|\\\\.)*\"" | sed -E 's/^"[^"]*"[[:space:]]*:[[:space:]]*"//; s/"${'$'}//'; done; printf '%s' "${'$'}flatp" | grep -oE "\"[/~]([^\"\\\\]|\\\\.)*\"" | sed -E 's/^"//; s/"${'$'}//') )"
    secret=0; inside=1; n=0; search_dirs=""
    # Sec R4 S1: the "cwd" this script trusts is the session's, which Claude Code's forwarder writes (a model-supplied one
    # arrives renamed "tool_cwd"). Either a model cwd or two "cwd" keys (which one a CLI keeps is not ours to guess) ask.
    [ "${'$'}(printf '%s' "${'$'}flat" | grep -oE '"cwd"[[:space:]]*:' | wc -l)" -gt 1 ] && secret=1
    printf '%s' "${'$'}flat" | grep -qE '"tool_cwd"[[:space:]]*:' && secret=1
    # Critic R10 S1-r10: the argument names of the call itself (depth 1 of its args, outside any string; a "path" nested
    # in another value or written inside a string is not one).
    keys2="${'$'}(printf '%s' "${'$'}flat" | awk '{
      s = ${'$'}0; n = length(s); d = 0; ins = 0; esc = 0; cur = ""; last = ""
      for (j = 1; j <= n; j++) {
        c = substr(s, j, 1)
        if (ins) {
          if (esc) { esc = 0; cur = cur c; continue }
          if (c == "\\") { esc = 1; cur = cur c; continue }
          if (c == "\"") { ins = 0; last = cur; continue }
          cur = cur c; continue
        }
        if (c == "\"") { ins = 1; cur = ""; continue }
        if (c == "{") { d++; last = ""; continue }
        if (c == "}") { d--; if (d <= 0) exit; last = ""; continue }
        if (c == ":") { if (d == 2 && last != "") print last; last = ""; continue }
        if (c == "," || c == "[" || c == "]") { last = ""; continue }
      }
    }' 2>/dev/null)"
    haskey() { printf '%s\n' "${'$'}keys2" | grep -qxE "${'$'}1"; }
    # Sec R4 S1 / critic R10 S1-r10: no agy read tool takes a working directory: a "cwd" (any case) there is the model's
    # word, which could move the search root below a secret, so it asks. Only Claude's forwarder writes "cwd".
    [ "${'$'}claude" = 0 ] && printf '%s\n' "${'$'}keys2" | grep -qixE 'cwd|tool_cwd' && secret=1
    # R1 M4: every JSON string that starts with / or ~ counts, wherever it sits (arrays too: TargetDirectories,
    # Includes, NodePaths). A JSON-escaped slash or tilde cannot be resolved here, and a `..` anywhere may climb out of
    # the project from a relative path: both ask.
    # R2 S4: an escaped dot or backslash builds a path just as well (`\u002e\u002e/`).
    case "${'$'}flat" in *'\/'*|*'\u002'[eEfF]*|*'\u007'[eE]*|*'\u005'[cC]*) secret=1;; esac
    # `"..` also catches text that merely starts with `..` and `/..` a name like `..hidden`: both only ask (safe side).
    case "${'$'}flat" in *'"..'*|*'/..'*) inside=0;; esac
    # R2 S4: TargetDirectories may hold only absolute folders, each one checked below.
    printf '%s' "${'$'}flat" | grep -qE '"TargetDirectories"[[:space:]]*:[[:space:]]*\[[[:space:]]*("([^"\\]|\\.)*"[[:space:]]*,[[:space:]]*)*"[^/"]' && inside=0
    oldifs="${'$'}IFS"; IFS='
'
    set -f
    for v in ${'$'}vals; do
      n=${'$'}((n + 1))
      case "${'$'}v" in *'\'*) secret=1; continue;; esac
      is_secret "${'$'}v" && secret=1
      case "${'$'}v" in /*) ;; *) inside=0; continue;; esac
      r="${'$'}(realpath -m -- "${'$'}v" 2>/dev/null)" || { inside=0; continue; }
      [ -n "${'$'}r" ] || { inside=0; continue; }
      is_secret "${'$'}r" && secret=1
      case "${'$'}r/" in "${'$'}ws/${'$'}slug/"*) ;; *) inside=0;; esac
      [ -d "${'$'}r" ] && search_dirs="${'$'}search_dirs
${'$'}r"
    done
    if [ -n "${'$'}cwdv" ]; then
      n=${'$'}((n + 1))
      case "${'$'}cwdv" in *'\'*) secret=1;; esac
      cwdr="${'$'}(realpath -m -- "${'$'}cwdv" 2>/dev/null)"
      if [ -z "${'$'}cwdr" ]; then inside=0; else
        is_secret "${'$'}cwdr" && secret=1
        case "${'$'}cwdr/" in "${'$'}ws/${'$'}slug/"*) ;; *) inside=0;; esac
      fi
    fi
    # R2 M1 / R3 M1+M3: a SEARCH over a folder reads every file below it, with the fast path on or off. A secret
    # anywhere below asks, and so does whatever the walk could not see: entries past the depth limit (the -path
    # pattern), a find that failed or timed out, a folder whose name the -path pattern cannot hold. The start folder is
    # never pruned (-mindepth 1). The session cwd (Claude Code forwards it) is the search root only when no path is named.
    case "${'$'}tool" in
      @SEARCH_TOOLS@)
        # Sec R4 S3: Gemini's read_many_files reads its relative globs (`include`, `paths`) from the workspace root,
        # which no path check sees: the project is walked as well.
        [ "${'$'}tool" = read_many_files ] && search_dirs="${'$'}search_dirs
${'$'}ws/${'$'}slug"
        # Critic R10 S1-r10: a search that does not name its folder under its OWN key searches the CLI's default root,
        # whatever other key names a folder: Claude's Grep (no "path") the session cwd, agy's codebase_search (no or
        # empty TargetDirectories) and grep_search (no SearchPath) the project. That root is walked as well.
        rk=""
        case "${'$'}tool" in
          Grep) rk='path';;
          codebase_search) rk='TargetDirectories'
            printf '%s' "${'$'}flat" | grep -qE '"TargetDirectories"[[:space:]]*:[[:space:]]*\[[[:space:]]*\]' && rk='-';;
          grep_search) rk='SearchPath|SearchDirectory';;
          search_file_content|grep) rk='path|dir_path';;
        esac
        # A project folder that does not exist holds nothing to search (and no secret): it is not walked.
        if [ -n "${'$'}rk" ] && ! haskey "${'$'}rk"; then
          if [ "${'$'}claude" = 1 ] && [ -n "${'$'}cwdr" ]; then search_dirs="${'$'}search_dirs
${'$'}cwdr"; elif [ -e "${'$'}ws/${'$'}slug" ]; then search_dirs="${'$'}search_dirs
${'$'}ws/${'$'}slug"; fi
        fi
        [ -z "${'$'}search_dirs" ] && [ -n "${'$'}cwdr" ] && search_dirs="${'$'}cwdr"
        [ -z "${'$'}search_dirs" ] && [ "${'$'}n" -eq 0 ] && search_dirs="${'$'}ws/${'$'}slug"
        for d in ${'$'}search_dirs; do
          case "${'$'}d" in *[][*?\\]*) secret=1; continue;; esac
          deep="${'$'}d@DEEP_GLOB@"
          hit="${'$'}(timeout 5 find "${'$'}d" -mindepth 1 @FIND_SECRET@ -quit 2>/dev/null)"; rc=${'$'}?
          if [ -n "${'$'}hit" ] || [ "${'$'}rc" != 0 ]; then secret=1; fi
        done;;
    esac
    set +f; IFS="${'$'}oldifs"
    # R2 S4: only codebase_search may name no path at all (it then searches the project, walked above).
    [ "${'$'}n" -eq 0 ] && [ "${'$'}tool" != codebase_search ] && inside=0
    if [ "${'$'}secret" = 0 ] && [ "${'$'}inside" = 1 ] && [ "${'$'}slugok" = 1 ]; then
      [ "${'$'}fast" = 1 ] && [ "${'$'}n" -gt 0 ] && allow "read inside the project (fast path)"
      # Only agy's built-in LOCAL read tools pass without asking (exact names), inside the project (or with no path at
      # all: they then search the workspace). Anything else, including url/web/search tools and every MCP tool, asks.
      case "${'$'}tool" in
        @READ_ONLY@) allow "read-only tool";;
      esac
    fi
    ;;
esac
# beta3 2b: exactly `outlaw-wait <name> [s]` passes at once, only when the file the shell would run is byte-for-byte the
# one Outlaw wrote. A1 (2.1): a BUILD never passes here — the app's safe list judges it, and asks once a build file
# (build.gradle, the wrapper, gradle/, settings.gradle…) changed during the run.
resolve_tool() {
  for d in /usr/local/sbin /usr/local/bin /usr/sbin /usr/bin /sbin /bin "${'$'}ws/${'$'}slug/.outlaw-harness/bin" /root/.outlaw-studio/bin /root/.outlaw-studio/scripts; do
    [ -f "${'$'}d/${'$'}1" ] && [ -x "${'$'}d/${'$'}1" ] && { printf '%s' "${'$'}d/${'$'}1"; return 0; }
  done
  return 1
}
intact() { f="${'$'}(resolve_tool "${'$'}1")" || return 1; [ "${'$'}(sha256sum < "${'$'}f" 2>/dev/null | cut -d ' ' -f 1)" = "${'$'}2" ]; }
if [ "${'$'}fast" = 1 ]; then
  case "${'$'}tool" in
    *command*|*Command*|*shell*|*Shell*|*exec*|*terminal*|run_*|Bash)
      for k in @COMMAND_KEYS_SP@; do
        cmd="${'$'}(printf '%s' "${'$'}flat" | grep -oE "\"${'$'}k\"[[:space:]]*:[[:space:]]*\"([^\"\\\\]|\\\\.)*\"" | head -n 1 | sed -E 's/^"[^"]*"[[:space:]]*:[[:space:]]*"//; s/"${'$'}//')"
        [ -n "${'$'}cmd" ] && break
      done
      case "${'$'}cmd" in
        *';'*|*'|'*|*'&'*|*'<'*|*'>'*|*'`'*|*'${'$'}'*|*'('*|*')'*|*'\'*|*'*'*|*'?'*|*'['*|*'~'*|"") ;;
        *)
          set -f; set -- ${'$'}cmd; set +f
          bad=0; for w in "${'$'}@"; do case "${'$'}w" in *[!A-Za-z0-9._/=:-]*) bad=1;; esac; done
          if [ "${'$'}bad" = 0 ]; then
            case "${'$'}1:${'$'}#" in
              outlaw-wait:2|outlaw-wait:3)
                case "${'$'}2" in *[!A-Za-z0-9._-]*|.*) ;; *)
                  case "${'$'}{3:-1}" in *[!0-9]*) ;; *) intact outlaw-wait "@WAIT_SHA@" && allow "outlaw-wait (fast path)";; esac;;
                esac;;
            esac
          fi;;
      esac;;
  esac
fi
# 0.5 lane A (ADR 0013 #3): `outlaw-ask "question" [option…]` only asks the person (andon), so a command tool whose
# command field is exactly that program, with no shell operator anywhere, runs without a card first.
case "${'$'}tool" in
  *command*|*Command*|*shell*|*Shell*|*exec*|*terminal*|run_*)
    flat="${'$'}(printf '%s' "${'$'}in" | tr '\n' ' ')"
    flat="${'$'}{flat#*\"toolCall\"}"
    for k in @COMMAND_KEYS_SP@; do
      ask="${'$'}(printf '%s' "${'$'}flat" | grep -oE "\"${'$'}k\"[[:space:]]*:[[:space:]]*\"([^\"\\\\]|\\\\.)*\"" | head -n 1 | sed -E 's/^"[^"]*"[[:space:]]*:[[:space:]]*//')"
      [ -n "${'$'}ask" ] && break
    done
    case "${'$'}ask" in
      '"outlaw-ask '*|'"/usr/local/bin/outlaw-ask '*)
        case "${'$'}ask" in
          *';'*|*'|'*|*'&'*|*'<'*|*'>'*|*'`'*|*'${'$'}('*|*'\u0026'*|*'\u003c'*|*'\u003e'*|*'\n'*|*'\r'*) ;;
          *) allow "andon question (outlaw-ask)";;
        esac;;
    esac;;
esac
# SEC-P5 (P5): no « Toujours autoriser » list is read here — the app matches its own app-private list. Every other
# call is written as a request and the answer comes back on the app's loopback socket, never from a file.
mkdir -p "${'$'}base/requests" "${'$'}base/replies" 2>/dev/null
id="${'$'}{slug}__${'$'}(date +%s)-${'$'}${'$'}"
req="${'$'}base/requests/${'$'}id.json"
reply="${'$'}base/replies/${'$'}id.json"
trap 'rm -f "${'$'}req" "${'$'}req.tmp"' EXIT
trap 'exit 143' TERM INT HUP
printf '%s' "${'$'}in" > "${'$'}req.tmp" && mv -f "${'$'}req.tmp" "${'$'}req"
port="@PORT@"
case "${'$'}port" in ""|0|*[!0-9]*) printf '{"decision":"deny","reason":"The Outlaw approval channel is not available; the command was not run."}\n'; exit 0;; esac
command -v bash >/dev/null 2>&1 || { printf '{"decision":"deny","reason":"bash is missing in Linux, so Outlaw cannot be asked; the command was not run."}\n'; exit 0; }
# ARCH-H (RV-125 #3): the sha-256 of the body this hook wrote rides the WAIT line; the app allows only that body, so a
# request file swapped after it was written gets no allow. No sha256sum = no way to bind the answer = deny.
sha="${'$'}(printf '%s' "${'$'}in" | sha256sum 2>/dev/null | cut -d ' ' -f 1)"
case "${'$'}sha" in *[!0-9a-f]*|"") sha="";; esac
[ "${'$'}{#sha}" -eq 64 ] || { printf '{"decision":"deny","reason":"sha256sum is missing in Linux, so Outlaw cannot be asked safely; the command was not run."}\n'; exit 0; }
# 2.0 (v2b item 3): the app's supervised endpoint on a stable unix socket in this folder first (its path survives an app
# restart; the loopback port does not). Only « could not connect » (perl missing, no socket, exit 3) falls back to the
# loopback socket below; a connection that gives no decision is a deny (fail-closed, no second wait).
sock="${'$'}base/approval.sock"
if [ -S "${'$'}sock" ] && command -v perl >/dev/null 2>&1; then
  uans="${'$'}(printf 'WAIT %s %s\n' "${'$'}id" "${'$'}sha" | perl -e '@UNIX_CLIENT@' "${'$'}sock" "${'$'}wait_s" 2>/dev/null)"; urc=${'$'}?
  case "${'$'}uans" in
    '{'*'"decision"'*) printf '%s\n' "${'$'}uans"; exit 0;;
  esac
  [ "${'$'}urc" -eq 3 ] || { printf '{"decision":"deny","reason":"No answer in the Outlaw app within %s s; the command was not run."}\n' "${'$'}wait_s"; exit 0; }
fi
ans="${'$'}(printf 'WAIT %s %s\n' "${'$'}id" "${'$'}sha" | bash -c 'exec 3<>"/dev/tcp/127.0.0.1/${'$'}1" || exit 1; cat >&3; IFS= read -r -t "${'$'}2" line <&3 && printf "%s\n" "${'$'}line"' outlaw-approval "${'$'}port" "${'$'}wait_s" 2>/dev/null)"
case "${'$'}ans" in
  '{'*'"decision"'*) printf '%s\n' "${'$'}ans"; exit 0;;
esac
printf '{"decision":"deny","reason":"No answer in the Outlaw app within %s s; the command was not run."}\n' "${'$'}wait_s"
""".trimStart()
        .replace("@READ_ONLY@", READ_ONLY_TOOLS.joinToString("|"))
        .replace("@READ_EXTRA@", READ_EXTRA_TOOLS.joinToString("|"))
        .replace("@READ_PATH_KEYS@", READ_PATH_KEYS.joinToString(" "))
        .replace("@FAST@", if (fast) "1" else "0")
        .replace("@IS_SECRET@", SecretPaths.shellFunction())
        .replace("@FIND_SECRET@", SecretPaths.findArgs().replace("@DEEP@", "\$deep"))
        // Sec R4 S2: past [SecretPaths.WALK_DEPTH] levels the sh walk cannot tell, the same limit as the node walk's.
        .replace("@DEEP_GLOB@", "/*".repeat(SecretPaths.WALK_DEPTH + 1))
        .replace("@SEARCH_TOOLS@", SEARCH_TOOLS.joinToString("|"))
        .replace("@WS@", workspaceRoot)
        .replace("@WAIT_SHA@", sha256(com.jarves.mh.atelier.StudioWorkspace.WAIT))
        .replace("@RUN_SHA@", sha256(com.jarves.mh.atelier.StudioWorkspace.RUN))
        .replace("@COMMAND_KEYS@", COMMAND_KEYS.joinToString("|"))
        .replace("@COMMAND_KEYS_SP@", COMMAND_KEYS.joinToString(" "))
        .replace("@PORT@", port.toString())
        .replace("@UNIX_CLIENT@", UNIX_CLIENT)
}
