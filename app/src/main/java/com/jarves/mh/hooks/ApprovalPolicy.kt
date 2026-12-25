package com.jarves.mh.hooks

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** What the policy says about one tool call, before anyone is asked. */
enum class PolicyVerdict { ALLOW, ASK, DENY }

/** How risky a [ActionKind] is: SAFE runs in Auto, SENSITIVE/UNKNOWN ask in Auto, PROTECTED always asks, FORBIDDEN never runs. */
enum class ActionRisk { SAFE, SENSITIVE, UNKNOWN, PROTECTED, FORBIDDEN }

/**
 * What one tool call (or shell command) does, as far as approvals care. The card says « L’agent veut … » with the
 * kind's label; the tool card's « Fait automatiquement » line would use it too (not shown yet: see AutoRanLine).
 */
enum class ActionKind(val risk: ActionRisk) {
    // Auto runs these without asking (Guest 2026-10-26 10:18Z).
    READ(ActionRisk.SAFE),
    SEARCH_WEB(ActionRisk.SAFE),
    /**
     * OUTLAW 0.2.2 A (Guest 2026-11-03 « demander pour faire des recherches c'est stupide », like ChatGPT mobile): a web
     * page READ with a plain GET — no body, no upload, no header, cookie or login sent, nothing written outside the
     * project. Quiet in every level; never remembered (it is the internet). A request that sends data stays [NETWORK],
     * [SEND] or [UPLOAD].
     */
    WEB_READ(ActionRisk.SAFE),
    GIT_READ(ActionRisk.SAFE),
    GIT_LOCAL(ActionRisk.SAFE),
    EDIT_IN_PROJECT(ActionRisk.SAFE),
    DELETE_IN_PROJECT(ActionRisk.SAFE),
    TEST_OR_BUILD(ActionRisk.SAFE),
    /** B4.4 C (owner's rule « ask for network: installs, clones »): a package fetched from the internet asks in Auto. */
    INSTALL_IN_PROOT(ActionRisk.SENSITIVE),
    MCP_READ(ActionRisk.SAFE),
    MEMORY_READ(ActionRisk.SAFE),
    RENDER(ActionRisk.SAFE),
    LOCAL_TOOL(ActionRisk.SAFE),

    // Auto asks; Libre runs them. Guest was told (2026-10-26 10:31) that Auto asks only for what leaves the project:
    // the internet, files elsewhere on the phone, his keys, a push (code critic B1 R3 M3).
    /** A command on another computer (`ssh host …`, « Ordinateur »). */
    SSH_COMMAND(ActionRisk.SENSITIVE),
    /** The internet: a download, a fetched page, a clone/fetch/pull, a package fetched and run, a listening server. */
    NETWORK(ActionRisk.SENSITIVE),
    READ_PRIVATE(ActionRisk.SENSITIVE),
    SECRET_FILE_EDIT(ActionRisk.SENSITIVE),
    WRITE_OUTSIDE_PROJECT(ActionRisk.SENSITIVE),
    DELETE_OUTSIDE(ActionRisk.SENSITIVE),
    DELETE_RECURSIVE(ActionRisk.SENSITIVE),
    GIT_PUSH(ActionRisk.SENSITIVE),
    GIT_DESTRUCTIVE(ActionRisk.SENSITIVE),
    SEND(ActionRisk.SENSITIVE),
    PAYMENT(ActionRisk.SENSITIVE),
    SSH_SENSITIVE(ActionRisk.SENSITIVE),
    VAULT_READ(ActionRisk.SENSITIVE),
    UPLOAD(ActionRisk.SENSITIVE),
    SYSTEM_PACKAGE(ActionRisk.SENSITIVE),
    MEMORY_WRITE(ActionRisk.SENSITIVE),
    MCP_WRITE(ActionRisk.SENSITIVE),
    BROWSER(ActionRisk.SENSITIVE),
    PROCESS_KILL(ActionRisk.SENSITIVE),
    OTHER(ActionRisk.UNKNOWN),

    // HARNESS_STUDY #6: the agent's own instruction/policy files ask in every level, Libre included, never « Toujours ».
    PROTECTED_FILE(ActionRisk.PROTECTED),
    /** 0.2.0 AC3 (gauntlet R1 code MUST 2): the phone's calendar, contacts and alarms — a card every time, Libre included. */
    PHONE_DATA(ActionRisk.PROTECTED),

    // The hard-deny list: refused in every level, Libre included.
    SECRET_EXFIL(ActionRisk.FORBIDDEN),
    WRITE_OUTSIDE_SANDBOX(ActionRisk.FORBIDDEN),
    KILL_FOREIGN(ActionRisk.FORBIDDEN),
}

/** The policy's answer: [verdict], the [kind] that decided it, and whether « Toujours pour ce projet » may be offered. */
data class LevelDecision(val verdict: PolicyVerdict, val kind: ActionKind, val canAlways: Boolean)

/**
 * The approval classifier of the three levels ([ApprovalLevel]), pure. It EXTENDS the existing layer: « Prudent » adds only
 * the hard-deny list in front of today's « Demander » flow (the broker's « Toujours » list, [SafeAutoAllow], the card);
 * « Auto » lets the safe kinds through; « Libre » lets everything through but [ActionRisk.PROTECTED] (asks) and
 * [ActionRisk.FORBIDDEN] (refused).
 *
 * Where it is enforced: the approval broker only ([ApprovalBroker], the one caller of `decideRequest`), for every call an
 * engine shows the approval hook (agy, Claude Code, the ACP engines). The native engine's own gate does not read the
 * levels yet (critic B1 R1 S5). Honest limits:
 * - it parses the command the engine shows; it does not see inside the programs that command runs (no OS sandbox in the
 *   PRoot): `npm test` runs scripts the agent may have edited, so Auto's tests/builds are « code the agent wrote runs »;
 * - a `$(…)`/backtick substitution is opaque: it asks in Auto, runs in Libre after the credential-word scan;
 * - the hard-deny reads what the command WRITES OUT (code critic B1 R2 M1/M2): variables set in the same command (chained,
 *   with their operators, `set --`, `read <<<`, `for … in`), `$'…'`, braces, globs, `~user`, control words, `eval`,
 *   `sh -c`, `busybox`, program paths, pagers/editors/`git -c`/`GIT_CONFIG_*`/`alias`/`trap` values (judged as the command
 *   they become), the write targets of read programs (`tar -f`, `sort -o`, `find -fprint`, awk/sed `w`/`e`), here-docs fed
 *   to a shell, links that lead out. What a program then does is opaque to it: a project build or test (SAFE in Auto by
 *   the owner's choice), a program file (`awk -f`, `jq -f`, `sed -f`), interpreter code, a variable exported by an EARLIER
 *   call, `xargs` input from a pipe: Auto asks (but for project builds/tests), Libre runs it — no OS sandbox in the PRoot;
 * - directory searches look for credential files below the folder only with the app's path resolver; without it they ask.
 */
object ApprovalPolicy {
    const val HOME = "/root"

    /** A call's world: the project's slug (null = a free chat, no project folder), the guest→host resolver, MCP annotations. */
    class Context(
        val slug: String?,
        val resolve: ((String) -> File?)? = null,
        /** True when an MCP tool's server marked it read-only (readOnlyHint); unknown = false (it asks in Auto). */
        val mcpReadOnly: (String) -> Boolean = { false },
    ) {
        val root: String? get() = slug?.takeIf { it.isNotBlank() && '/' !in it && !it.startsWith(".") && '\u0000' !in it }?.let { SafeAutoAllow.projectRoot(it) }
    }

    /**
     * OUTLAW 0.2.2 A (Guest 2026-11-03, ChatGPT mobile as the model): what NEVER asks, in every level, « Prudent » and Plan
     * included — a web search, a web page read with GET, reading files of the project or of the conversation's own
     * attachments, ls / grep / find, git status / log / diff, read-only commands and the project's tests. Exactly this
     * list: everything else keeps its level's rule (payments and sends ask everywhere, see [verdict]).
     */
    val QUIET_EVERYWHERE: Set<ActionKind> = setOf(
        ActionKind.READ, ActionKind.SEARCH_WEB, ActionKind.WEB_READ, ActionKind.GIT_READ, ActionKind.TEST_OR_BUILD,
    )

    /** True for [QUIET_EVERYWHERE]: the broker lets these through without a card in every level. */
    fun quietEverywhere(kind: ActionKind): Boolean = kind in QUIET_EVERYWHERE

    fun verdict(level: ApprovalLevel, kind: ActionKind): PolicyVerdict = when {
        // OUTLAW 0.2.2 A: reads, searches and tests never ask, in any level.
        kind in QUIET_EVERYWHERE -> PolicyVerdict.ALLOW
        // OUTLAW 0.2.2 A: a send (mail, message, post…) asks in EVERY level, « Libre » included, like a payment.
        kind == ActionKind.SEND -> PolicyVerdict.ASK
        // Outlaw 0.1.1 F (Guest 2026-10-31): writing inside the project never asks, in every level — the run's « Annuler »
        // puts the files back. Plan still refuses it ([ApprovalBroker] checks Plan before letting a Prudent edit through).
        kind == ActionKind.EDIT_IN_PROJECT -> PolicyVerdict.ALLOW
        // OUTLAW 0.2.1 (Auto made visible): a payment asks in EVERY level, « Libre » included.
        kind == ActionKind.PAYMENT -> PolicyVerdict.ASK
        else -> verdictByRisk(level, kind)
    }

    private fun verdictByRisk(level: ApprovalLevel, kind: ActionKind): PolicyVerdict = when (kind.risk) {
        ActionRisk.FORBIDDEN -> PolicyVerdict.DENY
        ActionRisk.PROTECTED -> PolicyVerdict.ASK
        ActionRisk.SAFE -> if (level == ApprovalLevel.PRUDENT) PolicyVerdict.ASK else PolicyVerdict.ALLOW
        ActionRisk.SENSITIVE, ActionRisk.UNKNOWN -> if (level == ApprovalLevel.LIBRE) PolicyVerdict.ALLOW else PolicyVerdict.ASK
    }

    fun decide(level: ApprovalLevel, tool: String, args: JSONObject, ctx: Context): LevelDecision {
        val kind = runCatching { classify(tool, args, ctx) }.getOrDefault(ActionKind.OTHER)
        val v = verdict(level, kind)
        // 0.2.5 ROOT STEER 6: outside the project's scope (folder + allowed sites) is asked in every level, read included,
        // and never remembered — as for the native engine's gate.
        val slug = ctx.slug
        val root = ctx.root
        if (slug != null && root != null && v != PolicyVerdict.DENY) {
            val out = runCatching { CliScope.outside?.invoke(slug, tool, args, root) }.getOrNull()
            if (out != null) return LevelDecision(PolicyVerdict.ASK, kind, canAlways = false)
        }
        // B4.4 C: « Toujours » (a seven-day grant) is offered only for what stays inside the project. 0.2 (Guest's rule,
        // design audit C3): the network is never remembered — an install fetched from the internet and a web search
        // included — nor a push, secrets, paths elsewhere, /sdcard, an unknown program or Blender: asked every time.
        return LevelDecision(v, kind, canAlways = rememberable(kind))
    }

    /** Whether a « Toujours » grant may ever cover [kind]: the SAFE kinds that stay inside the project and off the internet. */
    fun rememberable(kind: ActionKind): Boolean = kind.risk == ActionRisk.SAFE && kind != ActionKind.SEARCH_WEB && kind != ActionKind.WEB_READ

    /** The broker's entry: a hook request body (`{"toolCall":{"name":…,"args":…}}`). Unreadable = ask, in every level. */
    fun decideRequest(level: ApprovalLevel, tool: String, body: String, ctx: Context): LevelDecision {
        val call = runCatching { JSONObject(body).optJSONObject("toolCall") }.getOrNull()
        val args = call?.optJSONObject("args") ?: call?.optJSONObject("arguments")
            ?: return LevelDecision(PolicyVerdict.ASK, ActionKind.OTHER, canAlways = false)
        val name = call?.optString("name", "").orEmpty().ifEmpty { tool }
        val d = decide(level, name, args, ctx)
        // An unreadable call is never let through by Libre either.
        return d
    }

    // ------------------------------------------------------------------------------------------------------------
    // Tool calls
    // ------------------------------------------------------------------------------------------------------------

    private val COMMAND_KEYS = listOf("CommandLine", "commandLine", "command", "Command", "cmd")
    private val CWD_KEYS = listOf("Cwd", "cwd", "workdir", "WorkingDirectory", "directory", "dir_path")
    private val PATH_KEYS = listOf(
        "TargetFile", "AbsolutePath", "file_path", "filePath", "path", "Path", "target_file", "notebook_path", "absolute_path",
        "DirectoryPath", "SearchPath", "SearchDirectory", "dir_path", "directory", "Directory",
    )
    private val SHELL_TOOLS = setOf(
        "bash", "run_command", "run_shell_command", "shell", "execute", "exec", "execute_command", "terminal", "run_in_terminal",
        "local_shell", "run_terminal_cmd", "shell_command",
    )
    private val READ_TOOLS = setOf(
        "read", "view_file", "read_file", "notebookread", "view_code_item", "open_file", "cat_file",
        // OUTLAW 0.2.2 A (Guest's screenshot: a card to open the photo HE had just sent): the engines' image readers.
        "view_image", "read_image", "image_view", "open_image", "view_media", "read_media_file", "view_attachment", "read_attachment",
    )
    /** OUTLAW 0.2.2 A: a tool name that only looks (never writes, deletes, sends or runs). */
    private val LOOK_NAME = Regex("(view|read|open|look|show|image|photo|describe|inspect|analy[sz]e|preview)")
    private val ACT_NAME = Regex("(write|edit|delete|remove|move|rename|send|upload|post|exec|run|shell|command|create|replace|patch|pay|share|publish|fetch|url|http|web)")
    private val LIST_TOOLS = setOf("ls", "list_dir", "list_directory", "glob", "find_by_name", "list_files")
    private val SEARCH_TOOLS = setOf(
        "grep", "grep_search", "search_file_content", "codebase_search", "read_many_files", "search_code", "find_symbol", "search",
    )
    private val EDIT_TOOLS = setOf(
        "write", "edit", "multiedit", "notebookedit", "write_to_file", "replace_file_content", "multi_replace_file_content",
        "write_file", "replace", "edit_file", "create_file", "str_replace_editor", "str_replace_based_edit_tool", "apply_patch",
        "edit_notebook", "move", "move_file", "rename_file",
    )
    private val DELETE_TOOLS = setOf("delete_file", "delete", "remove_file", "rm")
    /** A web SEARCH (a query to a search engine): quiet in Auto, like Claude Code's WebSearch. */
    private val WEB_TOOLS = setOf("websearch", "web_search", "google_web_search", "search_web", "tavily_search", "exa_search", "brave_search")
    /** Opening an address on the internet (code critic B1 R3 M3): asks in Auto, but for this phone's own servers (localhost). */
    private val FETCH_TOOLS = setOf("webfetch", "web_fetch", "read_url_content", "fetch", "fetch_url", "url_fetch")
    private val MEMORY_READ_TOOLS = setOf(
        "memory_read", "read_memory", "recall", "search_memory", "memory_search", "session_search", "list_memories", "read_memories",
        "memory_view", "get_memory",
    )
    private val MEMORY_WRITE_TOOLS = setOf("save_memory", "memory_write", "remember", "add_memory", "update_memory", "delete_memory", "write_memory")
    private val LOCAL_TOOLS = setOf(
        "todowrite", "todo_write", "todoread", "ask_user", "think", "load_skill", "skill", "tool_search", "diagnostics", "doctor",
        "process_list", "process_output", "note_side_quest", "spawn_agent", "task", "agent", "exitplanmode", "send_file",
        "process_stop", "update_plan", "planning", "sequentialthinking", "outlaw-ask",
    )
    private val GIT_READ_TOOLS = setOf("git_inspect", "git_history", "git_status", "git_diff", "git_log")
    private val SEND_VERBS = listOf(
        "send", "post", "reply", "publish", "tweet", "email", "mail", "message", "comment", "invite", "share", "create_pr",
        "create_issue", "merge_pr", "notify", "sms", "dm",
    )
    private val PAY_VERBS = listOf("pay", "purchase", "checkout", "charge", "transfer", "buy", "order", "refund", "invoice", "stripe", "wallet")
    private val VAULT_WORDS = listOf("vault", "coffre", "secret", "credential", "keychain", "password")

    fun classify(tool: String, args: JSONObject, ctx: Context): ActionKind {
        val name = tool.trim().lowercase()
        val cwd = CWD_KEYS.firstNotNullOfOrNull { k -> args.optString(k, "").takeIf { it.isNotBlank() } }
            ?.let { norm(it, ctx.root ?: HOME) } ?: (ctx.root ?: HOME)
        val command = COMMAND_KEYS.firstNotNullOfOrNull { k -> args.optString(k, "").takeIf { it.isNotBlank() } }

        // The Coffre first: a vault/secret tool never runs without the person (its name can look like anything else).
        if (name == "request_secret" || VAULT_WORDS.any { it in name }) return ActionKind.VAULT_READ
        if (name.startsWith("mcp__") || name.startsWith("mcp_") || name.startsWith("mcp.")) return mcpKind(tool, name, ctx)
        if (name in FETCH_TOOLS) {
            val urls = listOf("url", "Url", "URL", "uri", "href").mapNotNull { k -> args.optString(k, "").takeIf { it.isNotBlank() } }
            if (urls.isNotEmpty() && urls.all { isLoopbackUrl(it) }) return ActionKind.READ
            // OUTLAW 0.2.2 A: a plain GET of an http(s) page is a read (quiet everywhere); a method, a body or headers
            // (data or a login sent to the host) keep it NETWORK.
            val method = listOf("method", "Method").firstNotNullOfOrNull { k -> args.optString(k, "").takeIf { it.isNotBlank() } }
            val sends = listOf("body", "data", "headers", "Headers", "json", "form", "cookies", "auth").any { args.has(it) }
            val plain = urls.isNotEmpty() && urls.all { u -> u.trim().lowercase().let { it.startsWith("https://") || it.startsWith("http://") } }
            return if (plain && !sends && urls.none { hasUserinfo(it) } && (method == null || method.equals("GET", ignoreCase = true))) ActionKind.WEB_READ else ActionKind.NETWORK
        }
        if ("ssh" in name || name.startsWith("remote_") || name.startsWith("computer_exec")) {
            return command?.let { if (sshSensitive(it)) ActionKind.SSH_SENSITIVE else ActionKind.SSH_COMMAND } ?: ActionKind.SSH_COMMAND
        }
        if (name in SHELL_TOOLS || (command != null && ApprovalProtocol.kindOf(tool) == com.jarves.mh.tools.ApprovalKind.COMMAND)) {
            return command?.let { classifyCommand(it, cwd, ctx) } ?: ActionKind.OTHER
        }
        if ("blender" in name || name == "render" || name.startsWith("render_")) return ActionKind.RENDER
        if (name in WEB_TOOLS) return ActionKind.SEARCH_WEB
        if (name == "browser" || name.startsWith("browser_") || name.startsWith("playwright")) return ActionKind.BROWSER
        if (name in MEMORY_READ_TOOLS) return ActionKind.MEMORY_READ
        if (name in MEMORY_WRITE_TOOLS) return ActionKind.MEMORY_WRITE
        if (name == "memory") {
            val action = (args.optString("action", "") + args.optString("command", "")).lowercase()
            return if (action in setOf("view", "read", "list", "search", "get", "show")) ActionKind.MEMORY_READ else ActionKind.MEMORY_WRITE
        }
        if (name in GIT_READ_TOOLS) return ActionKind.GIT_READ
        if (name == "git_commit") return ActionKind.GIT_LOCAL
        if (name == "git_push") return ActionKind.GIT_PUSH
        if (name == "run_checks") return ActionKind.TEST_OR_BUILD
        if (name == "propose_harness_change") return ActionKind.PROTECTED_FILE
        if (name == "github") {
            val action = args.optString("action", "").lowercase()
            return if (action.startsWith("get") || action.startsWith("list") || action.startsWith("search")) ActionKind.NETWORK else ActionKind.SEND
        }
        if (name in LOCAL_TOOLS) return ActionKind.LOCAL_TOOL
        if (name in READ_TOOLS) return readKind(paths(args), cwd, ctx, search = false)
        if (name in LIST_TOOLS) return readKind(paths(args).ifEmpty { listOf(cwd) }, cwd, ctx, search = false, namesOnly = true)
        if (name in SEARCH_TOOLS) return readKind(paths(args).ifEmpty { listOf(cwd) }, cwd, ctx, search = true, probe = toolProbe(name, args))
        if (name == "str_replace_editor" && args.optString("command") == "view") return readKind(paths(args), cwd, ctx, search = false)
        if (name in DELETE_TOOLS) return worst(paths(args).map { deleteTarget(norm(it, cwd), ctx, recursive = false) })
        if (name in EDIT_TOOLS) {
            val targets = paths(args) + patchPaths(args) + listOfNotNull(args.optString("destination", "").takeIf { it.isNotBlank() })
            if (targets.isEmpty()) return ActionKind.OTHER
            return worst(targets.map { writeTarget(norm(it, cwd), ctx) })
        }
        if (PAY_VERBS.any { it in name }) return ActionKind.PAYMENT
        // OUTLAW 0.2.2 A: any look-only tool opening the conversation's OWN attachments (`.outlaw/attachments/<chat>/…`
        // in the project) is a read — the person sent those files.
        attachmentRead(name, args, cwd, ctx)?.let { return it }
        if (SEND_VERBS.any { Regex("(^|[_.\\-])$it").containsMatchIn(name) }) return ActionKind.SEND
        return when (ApprovalProtocol.kindOf(tool)) {
            com.jarves.mh.tools.ApprovalKind.FILE_DELETE -> worst(paths(args).map { deleteTarget(norm(it, cwd), ctx, false) }.ifEmpty { listOf(ActionKind.OTHER) })
            com.jarves.mh.tools.ApprovalKind.FILE_EDIT -> worst(paths(args).map { writeTarget(norm(it, cwd), ctx) }.ifEmpty { listOf(ActionKind.OTHER) })
            else -> ActionKind.OTHER
        }
    }

    /** A URL carrying a login (`https://user:pass@host`, `http://[::1]@example.com`): credentials are sent, never a plain read. */
    private fun hasUserinfo(url: String): Boolean = url.substringAfter("://", url).substringBefore('/').substringBefore('?').contains('@')

    /** The conversation's own attachments folder, under the project root (ConversationMover: `.outlaw/attachments/<chat>/`). */
    fun isOwnAttachment(abs: String, ctx: Context): Boolean {
        val root = ctx.root ?: return false
        val dir = "$root/.outlaw/attachments/"
        return abs.startsWith(dir) && abs.length > dir.length && !abs.contains("/../") && where(abs, ctx) == Where.PROJECT && !credentialAnyWay(abs, ctx)
    }

    private fun attachmentRead(name: String, args: JSONObject, cwd: String, ctx: Context): ActionKind? {
        if (!LOOK_NAME.containsMatchIn(name) || ACT_NAME.containsMatchIn(name)) return null
        val ps = paths(args)
        if (ps.isEmpty() || COMMAND_KEYS.any { args.has(it) }) return null
        return if (ps.all { isOwnAttachment(norm(it, cwd), ctx) }) ActionKind.READ else null
    }

    private fun mcpKind(tool: String, name: String, ctx: Context): ActionKind {
        // B4.4 C (owner's rule): every Blender MCP call asks, even one its server marks read-only (it runs code in Blender).
        if ("blender" in name.lowercase() || "blender" in tool.lowercase()) return ActionKind.MCP_WRITE
        // 0.2.0 AC3: the phone's own data (Outlaw's built-in `telephone` server) asks in every level, never « Toujours ».
        if (name.startsWith("mcp__" + com.jarves.mh.outlaw.connect.PhoneTools.SERVER + "__")) return ActionKind.PHONE_DATA
        if (runCatching { ctx.mcpReadOnly(tool) }.getOrDefault(false)) return ActionKind.MCP_READ
        val op = name.substringAfterLast("__").substringAfterLast('.')
        return when {
            PAY_VERBS.any { it in op } -> ActionKind.PAYMENT
            SEND_VERBS.any { Regex("(^|[_\\-])$it").containsMatchIn(op) } -> ActionKind.SEND
            else -> ActionKind.MCP_WRITE
        }
    }

    private fun paths(args: JSONObject): List<String> {
        val out = ArrayList<String>()
        for (k in PATH_KEYS) {
            when (val v = args.opt(k)) {
                is String -> if (v.isNotBlank()) out += v
                is JSONArray -> for (i in 0 until v.length()) v.optString(i, "").takeIf { it.isNotBlank() }?.let { out += it }
            }
        }
        args.optJSONArray("paths")?.let { a -> for (i in 0 until a.length()) a.optString(i, "").takeIf { it.isNotBlank() }?.let { out += it } }
        args.optJSONArray("edits")?.let { a ->
            for (i in 0 until a.length()) a.optJSONObject(i)?.optString("file_path", "")?.takeIf { it.isNotBlank() }?.let { out += it }
        }
        return out.distinct()
    }

    /** The files a patch (Codex `*** Update File:` or unified `+++ b/`) touches. */
    private fun patchPaths(args: JSONObject): List<String> {
        val text = listOf("patch", "input", "diff").firstNotNullOfOrNull { k -> args.optString(k, "").takeIf { it.isNotBlank() } } ?: return emptyList()
        val rx = Regex("""^(?:\*\*\* (?:Add|Update|Delete) File: |\*\*\* Move to: |\+\+\+ (?:b/)?|--- (?:a/)?)(.+)$""", RegexOption.MULTILINE)
        return rx.findAll(text).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() && it != "/dev/null" }.toList()
    }

    // ------------------------------------------------------------------------------------------------------------
    // Paths
    // ------------------------------------------------------------------------------------------------------------

    enum class Where { PROJECT, TEMP, PROOT, HOST }

    private val HOST_PREFIXES = listOf("/sdcard", "/storage", "/mnt", "/data", "/system", "/vendor", "/apex", "/product", "/odm", "/proc", "/sys", "/dev", "/linkerconfig")
    private val HARMLESS_DEV = setOf("/dev/null", "/dev/stdout", "/dev/stderr", "/dev/tty", "/dev/zero", "/dev/random", "/dev/urandom")
    private val TEMP_DIRS = setOf(
        "build", "dist", "out", "node_modules", ".cache", "target", "__pycache__", "coverage", ".gradle", ".pytest_cache", ".next",
        ".nuxt", "tmp", ".tmp", ".turbo", ".parcel-cache", ".mypy_cache", ".ruff_cache", ".venv-cache",
    )
    private val CRED_DIRS = setOf(".ssh", ".gnupg", ".aws", ".kube", ".docker", ".azure", ".copilot", ".android")
    /** Binary key stores: a text search cannot print them usefully (grep says « binary file matches »). */
    private val BINARY_KEYSTORES = setOf("*.jks", "*.keystore", "*.p12", "*.pfx", "*.bks")
    private val PROTECTED_NAMES = setOf(
        "OUTLAW.md", "AGENTS.md", "AGENT.md", "CLAUDE.md", "CLAUDE.local.md", "GEMINI.md", ".cursorrules", ".windsurfrules",
        ".mcp.json", ".claude.json", "SOUL.md",
    )
    private val PROTECTED_NAMES_LC = PROTECTED_NAMES.map { it.lowercase() }.toSet()
    private val PROTECTED_DIRS = setOf(".outlaw", ".outlaw-harness", ".agents", ".claude", ".gemini", ".codex", ".cursor")

    /** [p] made absolute against [cwd] (`~` = the PRoot home), `.` and `..` folded lexically; null when unusable. */
    fun norm(p: String, cwd: String): String {
        var s = p.trim().replace("\${HOME}", HOME).replace("\$HOME", HOME)
        if (s == "~") s = HOME else if (s.startsWith("~/")) s = HOME + s.drop(1)
        else if (s.startsWith("~")) {
            // `~root/…` is /root; `~+` the cwd; `~-` the previous cwd and `~bob` another home: unknown (code critic B1 R2 M1).
            val user = s.drop(1).substringBefore('/')
            val rest = s.drop(1 + user.length)
            s = when (user) {
                "root" -> HOME + rest
                "+" -> cwd.trimEnd('/') + rest
                else -> UNKNOWN_HOME + rest
            }
        }
        val abs = if (s.startsWith("/")) s else cwd.trimEnd('/') + "/" + s
        val out = ArrayDeque<String>()
        for (part in abs.split('/')) when (part) {
            "", "." -> {}
            ".." -> out.removeLastOrNull()
            else -> out.addLast(part)
        }
        return "/" + out.joinToString("/")
    }

    fun where(abs: String, ctx: Context): Where {
        if (abs in HARMLESS_DEV || abs.startsWith("/dev/fd/")) return Where.TEMP
        if (HOST_PREFIXES.any { abs == it || abs.startsWith("$it/") }) return Where.HOST
        val root = ctx.root
        if (root != null && (abs == root || abs.startsWith("$root/"))) {
            return if (realInside(abs, root, ctx)) Where.PROJECT else realOutside(abs, root, ctx)
        }
        if (abs == "/tmp" || abs.startsWith("/tmp/") || abs == "/var/tmp" || abs.startsWith("/var/tmp/")) return Where.TEMP
        return Where.PROOT
    }

    /**
     * A project path whose links lead out of the project (M1, critic B1 R1): where the REAL path is. Outside the app's own
     * files (the common folder of the PRoot and the projects on the host) is shared storage or the system: [Where.HOST].
     */
    private fun realOutside(abs: String, root: String, ctx: Context): Where {
        val r = ctx.resolve ?: return Where.PROOT
        var f = runCatching { r(abs) }.getOrNull() ?: return Where.PROOT
        while (!f.exists()) f = f.parentFile ?: return Where.PROOT
        val real = runCatching { f.canonicalFile }.getOrNull() ?: return Where.HOST
        val base = runCatching {
            val a = r("/")?.canonicalFile?.path?.split(File.separatorChar)
            val b = r(root)?.canonicalFile?.path?.split(File.separatorChar)
            if (a == null || b == null) null else a.zip(b).takeWhile { (x, y) -> x == y }.map { it.first }.joinToString(File.separator)
        }.getOrNull()
        if (base == null || base.count { it == File.separatorChar } < 2) {
            return if (HOST_PREFIXES.any { h -> real.path == h || real.path.startsWith("$h/") } && !real.path.startsWith("/data/data/") && !real.path.startsWith("/data/user/")) Where.HOST else Where.PROOT
        }
        return if (real.path == base || real.path.startsWith(base + File.separator)) Where.PROOT else Where.HOST
    }

    /** With the resolver: the nearest existing ancestor of [abs] really lies inside [root] (a symlink out is not « inside »). */
    private fun realInside(abs: String, root: String, ctx: Context): Boolean {
        val r = ctx.resolve ?: return true
        val rootReal = runCatching { r(root)?.canonicalFile }.getOrNull() ?: return true
        var f = runCatching { r(abs) }.getOrNull() ?: return true
        while (!f.exists()) f = f.parentFile ?: return true
        val real = runCatching { f.canonicalFile }.getOrNull() ?: return false
        return real == rootReal || real.path.startsWith(rootReal.path + File.separator)
    }

    /** A secret that must never be printed or sent: keys, tokens, env files, credential homes, a process's environment. */
    fun isCredential(path: String): Boolean {
        if ('\\' in path || '\u0000' in path) return true
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it in CRED_DIRS }) return true
        val joined = "/" + parts.joinToString("/") + "/"
        if (SecretPaths.DIR_PAIRS.any { "/$it/" in joined }) return true
        val base = parts.lastOrNull() ?: return false
        if (path.startsWith("/proc/") && base in setOf("environ", "mem", "cmdline", "auxv")) return true
        return SecretPaths.NAMES.any { SecretPaths.glob(it, base) }
    }

    /** [isCredential] by the written path, or by the real path its links lead to (with the resolver). */
    private fun credentialAnyWay(abs: String, ctx: Context): Boolean {
        if (isCredential(abs)) return true
        val real = runCatching { ctx.resolve?.invoke(abs)?.takeIf { it.exists() }?.canonicalPath }.getOrNull() ?: return false
        return isCredential(real)
    }

    private fun isProtected(abs: String, ctx: Context): Boolean {
        val parts = abs.split('/').filter { it.isNotEmpty() }
        if (parts.any { it in PROTECTED_DIRS }) return true
        val base = parts.lastOrNull() ?: return false
        // Case-insensitive (critic B1 R1 N5): `Agents.md` / `claude.md` are read by engines on case-insensitive lookups.
        if (PROTECTED_NAMES_LC.contains(base.lowercase())) return true
        // .git internals (hooks, config) can run code.
        val gi = parts.indexOf(".git")
        if (gi >= 0 && (parts.getOrNull(gi + 1) == "hooks" || parts.getOrNull(gi + 1) == "config" || gi == parts.lastIndex)) return true
        return ctx.root != null && abs == ctx.root
    }

    /**
     * A read that asks: elsewhere on the phone, or a secret. OUTLAW 0.2.2 A (Guest 13:59: reads in the Linux environment
     * never ask): /proc and /sys system files are not « elsewhere » — a process's environ / cmdline / mem stay secrets.
     */
    private fun privateRead(abs: String, ctx: Context): Boolean {
        if (isCredential(abs)) return true
        val system = abs == "/proc" || abs == "/sys" || abs.startsWith("/proc/") || abs.startsWith("/sys/")
        // Root's steer (Guest 13:59): the project's own `.outlaw/` (the conversation's attachments, notes) reads quietly;
        // a key, token or env file in it is still a credential (caught above).
        val root = ctx.root
        val projectOutlaw = root != null && (abs == "$root/.outlaw" || abs.startsWith("$root/.outlaw/")) && where(abs, ctx) == Where.PROJECT
        if (SecretPaths.isSecret(abs) && !system && !projectOutlaw) return true
        return where(abs, ctx) == Where.HOST && !system
    }

    private fun readKind(raw: List<String>, cwd: String, ctx: Context, search: Boolean, namesOnly: Boolean = false, probe: SearchProbe? = null): ActionKind {
        if (raw.isEmpty()) return ActionKind.READ
        val kinds = raw.map { p ->
            val abs = norm(p, cwd)
            when {
                !namesOnly && credentialAnyWay(abs, ctx) -> ActionKind.SECRET_EXFIL
                privateRead(abs, ctx) -> ActionKind.READ_PRIVATE
                search && !namesOnly && !searchClean(abs, ctx, probe) -> ActionKind.READ_PRIVATE
                else -> ActionKind.READ
            }
        }
        return worst(kinds)
    }

    /**
     * Code critic B1 R3 S6 / R4 brief item 4: what a content search can PRINT. A `.env` in the project does not make a search
     * ask when no line of it can reach the output: the search skips it (rg and ag skip hidden files unless told otherwise;
     * `--glob '!…'`, `--exclude`, `--iglob '!…'` drop it), or prints names only (`-l`, `--files-with-matches`, a count), or
     * its pattern matches no line of the secret (the secret is read here, in the app, never shown). Anything the probe cannot
     * judge (an inverted match, a pattern file, an empty or match-all pattern, a regex that does not compile, a file over
     * 64 KB) counts as a match: the search asks, as before.
     */
    class SearchProbe(
        val patterns: List<String>?,
        val ignoreCase: Boolean = false,
        val fixed: Boolean = false,
        val skipsHidden: Boolean = false,
        val excludes: List<String> = emptyList(),
        val namesOnly: Boolean = false,
        val invert: Boolean = false,
    ) {
        /** True when this search cannot print any line of [secret] (path below the searched folder, name [name]). */
        fun cannotPrint(secret: File, name: String, hiddenOnPath: Boolean): Boolean {
            if (excludes.any { g -> SecretPaths.glob(g, name) }) return true
            if (skipsHidden && (name.startsWith(".") || hiddenOnPath)) return true
            if (namesOnly) return true
            if (invert) return false
            val pats = patterns?.takeIf { it.isNotEmpty() } ?: return false
            if (pats.any { it.isEmpty() || it == "." || it == ".*" || it == "^" || it == "$" }) return false
            val text = runCatching { if (secret.length() > 65_536) null else secret.readText() }.getOrNull() ?: return false
            for (p in pats) {
                val opts = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
                // Literal, extended (Java) and basic (BRE: \| \( \) swapped) readings: any one that matches counts as a match.
                val readings = buildList {
                    add(Regex(Regex.escape(p), opts))
                    if (!fixed) {
                        runCatching { Regex(p, opts) }.getOrNull()?.let { add(it) } ?: return false
                        val bre = p.replace("\\|", "\u0001").replace("|", "\\|").replace("\u0001", "|")
                            .replace("\\(", "\u0002").replace("(", "\\(").replace("\u0002", "(")
                            .replace("\\)", "\u0003").replace(")", "\\)").replace("\u0003", ")")
                        runCatching { Regex(bre, opts) }.getOrNull()?.let { add(it) }
                    }
                }
                if (readings.any { rx -> rx.containsMatchIn(text) }) return false
            }
            return true
        }
    }

    /** The probe of a search TOOL call (Claude Code's Grep, agy's grep_search, Gemini's search_file_content). */
    private fun toolProbe(name: String, args: JSONObject): SearchProbe? {
        if (name in setOf("codebase_search", "read_many_files", "search_code", "find_symbol", "search")) return null
        val pattern = listOf("pattern", "Pattern", "Query", "query", "regex").firstNotNullOfOrNull { k -> args.optString(k, "").takeIf { it.isNotEmpty() } }
            ?: return null
        val mode = args.optString("output_mode", "")
        val glob = listOf("glob", "Includes", "include").mapNotNull { k -> args.optString(k, "").takeIf { it.startsWith("!") }?.drop(1) }
        return SearchProbe(
            patterns = listOf(pattern),
            ignoreCase = args.optBoolean("-i", false) || args.optBoolean("CaseInsensitive", false) || args.optBoolean("case_insensitive", false),
            fixed = args.has("IsRegex") && !args.optBoolean("IsRegex", true),
            excludes = glob,
            namesOnly = mode == "files_with_matches" || mode == "count",
        )
    }

    /** The probe of a search COMMAND (rg / ag / grep -r), from its options; null when a pattern comes from a file. */
    private fun commandProbe(prog: String, words: List<String>): Pair<SearchProbe?, List<String>> {
        val pats = ArrayList<String>(); val excl = ArrayList<String>(); val operands = ArrayList<String>()
        var ic = false; var fixed = prog == "fgrep"; var names = false; var invert = false; var hidden = prog == "rg" || prog == "ag"
        var fromFile = false
        val takesValue = when (prog) {
            "rg" -> setOf("-e", "--regexp", "-f", "--file", "-g", "--glob", "--iglob", "-t", "--type", "-T", "--type-not", "-m", "--max-count",
                "-A", "-B", "-C", "--after-context", "--before-context", "--context", "-M", "--max-columns", "-j", "--threads", "--max-depth", "-d",
                "--color", "--colors", "--sort", "--sortr", "-r", "--replace", "--encoding", "-E", "--type-add", "--max-filesize", "--path-separator", "--ignore-file")
            "ag" -> setOf("-G", "--file-search-regex", "--ignore", "-A", "-B", "-C", "-m", "--depth", "-g")
            else -> setOf("-e", "--regexp", "-f", "--file", "-m", "--max-count", "-A", "-B", "-C", "--include", "--exclude", "--exclude-dir", "-d", "-D", "--label")
        }
        var k = 1
        while (k < words.size) {
            val w = words[k]
            val (name, inline) = if (w.startsWith("--") && '=' in w) w.substringBefore('=') to w.substringAfter('=') else w to null
            fun value(): String? = inline ?: words.getOrNull(k + 1).also { k++ }
            when {
                w == "--" -> { operands += words.drop(k + 1); break }
                name in setOf("-e", "--regexp") -> value()?.let { pats += it }
                name in setOf("-f", "--file") -> { fromFile = true; value() }
                name in setOf("-g", "--glob", "--iglob", "--exclude", "--ignore") -> value()?.let { v ->
                    when {
                        name == "--exclude" || name == "--ignore" -> excl += v
                        v.startsWith("!") -> excl += v.drop(1)
                        else -> {}
                    }
                }
                name == "--exclude-dir" -> value()?.let { excl += it }
                name in takesValue -> value()
                name in setOf("-i", "--ignore-case", "-S", "--smart-case") -> ic = true
                name in setOf("-F", "--fixed-strings", "-Q", "--literal") -> fixed = true
                name in setOf("-l", "--files-with-matches", "-L", "--files-without-match", "-c", "--count", "--files", "-g") -> names = true
                name in setOf("-v", "--invert-match") -> invert = true
                name in setOf("--hidden", "-.", "--no-ignore-hidden", "-u", "-uu", "-uuu", "--unrestricted", "--search-zip", "-z", "-U", "--skip-vcs-ignores") -> hidden = false
                name.startsWith("--") -> {}
                name.startsWith("-") && name.length > 1 -> {
                    // A short cluster (-rin, -rnv): each letter; a letter that takes a value ends it.
                    for ((i, ch) in name.drop(1).withIndex()) {
                        val flag = "-$ch"
                        if (flag in takesValue || flag == "-e" || flag == "-f") {
                            val v = name.drop(2 + i).ifEmpty { words.getOrNull(k + 1).also { k++ } }
                            if (flag == "-e") v?.let { pats += it } else if (flag == "-f") fromFile = true
                            break
                        }
                        when (ch) {
                            'i' -> ic = true; 'F' -> fixed = true; 'l', 'L', 'c' -> names = true; 'v' -> invert = true
                            'u', '.' -> hidden = false
                        }
                    }
                }
                else -> operands += w
            }
            k++
        }
        if (pats.isEmpty() && operands.isNotEmpty()) pats += operands.removeAt(0)
        val probe = if (fromFile) null else SearchProbe(pats, ic, fixed, hidden, excl, names, invert)
        return probe to operands
    }

    /** A content search over [abs] cannot print a text secret: no credential file below it (bounded walk on the host). */
    private fun searchClean(abs: String, ctx: Context, probe: SearchProbe? = null): Boolean {
        val r = ctx.resolve ?: return false
        val top = runCatching { r(abs) }.getOrNull() ?: return false
        if (!top.exists()) return true
        if (!top.isDirectory) return true
        var n = 0
        val q = ArrayDeque(listOf(top to 0))
        while (q.isNotEmpty()) {
            val (d, depth) = q.removeLast()
            val entries = d.listFiles() ?: return false
            for (e in entries) {
                if (++n > 20_000) return false
                if (e.name in SecretPaths.WALK_PRUNE) continue
                if (java.nio.file.Files.isSymbolicLink(e.toPath())) {
                    val real = runCatching { e.canonicalPath }.getOrNull() ?: return false
                    if (isCredential(real)) return false
                    continue
                }
                if (e.isDirectory) {
                    if (e.name in CRED_DIRS && !(probe?.skipsHidden == true || probe?.excludes?.any { SecretPaths.glob(it, e.name) } == true)) return false
                    if (depth + 1 >= SecretPaths.WALK_DEPTH) return false
                    q.addLast(e to depth + 1)
                } else if (isCredential(e.name) && BINARY_KEYSTORES.none { SecretPaths.glob(it, e.name) }) {
                    val hiddenOnPath = e.relativeTo(top).path.split(File.separatorChar).dropLast(1).any { it.startsWith(".") }
                    if (probe == null || !probe.cannotPrint(e, e.name, hiddenOnPath)) return false
                }
            }
        }
        return true
    }

    private fun writeTarget(abs: String, ctx: Context): ActionKind = when (where(abs, ctx)) {
        Where.HOST -> if (abs in HARMLESS_DEV) ActionKind.LOCAL_TOOL else ActionKind.WRITE_OUTSIDE_SANDBOX
        else -> when {
            isProtected(abs, ctx) -> ActionKind.PROTECTED_FILE
            SecretPaths.isSecret(abs) || isCredential(abs) -> ActionKind.SECRET_FILE_EDIT
            where(abs, ctx) == Where.PROJECT || where(abs, ctx) == Where.TEMP -> ActionKind.EDIT_IN_PROJECT
            else -> ActionKind.WRITE_OUTSIDE_PROJECT
        }
    }

    private fun deleteTarget(abs: String, ctx: Context, recursive: Boolean): ActionKind {
        val w = where(abs, ctx)
        if (w == Where.HOST) return if (abs in HARMLESS_DEV) ActionKind.LOCAL_TOOL else ActionKind.WRITE_OUTSIDE_SANDBOX
        if (isProtected(abs, ctx)) return ActionKind.PROTECTED_FILE
        return when (w) {
            Where.TEMP -> ActionKind.DELETE_IN_PROJECT
            Where.PROJECT -> when {
                abs == ctx.root -> ActionKind.DELETE_RECURSIVE
                recursive && !isTempInProject(abs, ctx) -> ActionKind.DELETE_RECURSIVE
                else -> ActionKind.DELETE_IN_PROJECT
            }
            else -> ActionKind.DELETE_OUTSIDE
        }
    }

    private fun isTempInProject(abs: String, ctx: Context): Boolean {
        val rel = ctx.root?.let { abs.removePrefix(it).trim('/') } ?: return false
        return rel.split('/').any { it in TEMP_DIRS }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Shell commands
    // ------------------------------------------------------------------------------------------------------------

    /** One simple command: its words, where its output goes, what it reads from, and whether a pipe feeds it. */
    private class Seg(val words: List<String>, val outs: List<String>, val ins: List<String>, val piped: Boolean, val here: List<String> = emptyList())

    /** [bodies]: a here-doc's text by the index of the segment that reads it (a shell fed one runs it as commands). */
    private class Parsed(val segs: List<Seg>, val opaque: Boolean, val bodies: Map<Int, String> = emptyMap())

    private val SECRET_VAR = Regex("""(?i)(KEY|TOKEN|SECRET|PASSWORD|PASSWD|CREDENTIAL|AUTH|COOKIE|SESSION)""")

    /** A small sh tokenizer: quotes, escapes, operators, redirections, here-docs. Substitutions make it [Parsed.opaque]. */
    private fun parse(command: String): Parsed {
        val segs = ArrayList<Seg>()
        var words = ArrayList<String>(); var outs = ArrayList<String>(); var ins = ArrayList<String>(); var here = ArrayList<String>()
        val bodies = HashMap<Int, String>()
        var opaque = false
        var piped = false
        val cur = StringBuilder(); var inWord = false
        var pendingRedir: Char? = null // '>' or '<'
        var heredoc: String? = null
        val s = command
        var i = 0
        fun endWord() {
            if (!inWord) return
            val w = cur.toString(); cur.clear(); inWord = false
            when (pendingRedir) {
                '>' -> outs += w
                '<' -> ins += w
                'h' -> heredoc = w
                'H' -> { here += w; words += w } // a here-string: data, kept in the words for the scans that read them
                else -> words += w
            }
            pendingRedir = null
        }
        fun endSeg(nextPiped: Boolean) {
            endWord()
            if (words.isNotEmpty() || outs.isNotEmpty()) segs += Seg(words, outs, ins, piped, here)
            words = ArrayList(); outs = ArrayList(); ins = ArrayList(); here = ArrayList()
            piped = nextPiped
        }
        fun readVar(start: Int): Int {
            var j = start
            if (j < s.length && s[j] == '{') {
                val end = s.indexOf('}', j)
                if (end < 0) { opaque = true; return s.length }
                cur.append('$').append(s, j, end + 1); inWord = true
                return end + 1
            }
            while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
            cur.append('$').append(s, start, j); inWord = true
            return j
        }
        // `$'…'` (ANSI-C quoting): decoded, so `$'\x2fsdcard/x'` is read as the `/sdcard/x` the shell writes to.
        fun readAnsiC(start: Int): Int {
            var j = start
            inWord = true
            while (j < s.length && s[j] != '\'') {
                if (s[j] == '\\' && j + 1 < s.length) {
                    val e = s[j + 1]
                    when (e) {
                        'n' -> { cur.append('\n'); j += 2 }
                        't' -> { cur.append('\t'); j += 2 }
                        'r' -> { cur.append('\r'); j += 2 }
                        'e', 'E' -> { cur.append('\u001b'); j += 2 }
                        'x' -> {
                            var k = j + 2; val hex = StringBuilder()
                            while (k < s.length && hex.length < 2 && s[k].isLetterOrDigit() && s[k].lowercaseChar() in "0123456789abcdef") { hex.append(s[k]); k++ }
                            if (hex.isEmpty()) cur.append('x') else cur.append(hex.toString().toInt(16).toChar())
                            j = k
                        }
                        in '0'..'7' -> {
                            var k = j + 1; val oct = StringBuilder()
                            while (k < s.length && oct.length < 3 && s[k] in '0'..'7') { oct.append(s[k]); k++ }
                            cur.append(oct.toString().toInt(8).toChar()); j = k
                        }
                        'u', 'U', 'c' -> { opaque = true; cur.append(e); j += 2 }
                        else -> { cur.append(e); j += 2 }
                    }
                } else { cur.append(s[j]); j++ }
            }
            if (j >= s.length) { opaque = true; return s.length }
            return j + 1
        }
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> { if (i + 1 < s.length && s[i + 1] != '\n') { cur.append(s[i + 1]); inWord = true }; i += 2; continue }
                c == '\'' -> {
                    val end = s.indexOf('\'', i + 1)
                    if (end < 0) { opaque = true; break }
                    cur.append(s, i + 1, end); inWord = true; i = end + 1; continue
                }
                c == '"' -> {
                    var j = i + 1; inWord = true
                    while (j < s.length && s[j] != '"') {
                        when {
                            s[j] == '\\' && j + 1 < s.length -> { cur.append(s[j + 1]); j += 2 }
                            s[j] == '`' -> { opaque = true; j++ }
                            s[j] == '$' && j + 1 < s.length && s[j + 1] == '(' -> { opaque = true; j++ }
                            s[j] == '$' -> { j = readVar(j + 1) }
                            else -> { cur.append(s[j]); j++ }
                        }
                    }
                    if (j >= s.length) { opaque = true; break }
                    i = j + 1; continue
                }
                c == '`' -> { opaque = true; i++; continue }
                c == '$' && i + 1 < s.length && s[i + 1] == '(' -> { opaque = true; i++; continue }
                c == '$' && i + 1 < s.length && s[i + 1] == '\'' -> { i = readAnsiC(i + 2); continue }
                c == '$' && i + 1 < s.length && s[i + 1] == '"' -> { i++; continue } // $"…": a translated string, read as "…"
                c == '{' && !inWord && i + 1 < s.length && (s[i + 1] == ' ' || s[i + 1] == '\n') -> { endSeg(false); i++; continue } // `{ cmd; }` group
                c == '}' && !inWord && (i + 1 >= s.length || s[i + 1] in " \n;&|)") -> { endSeg(false); i++; continue }
                c == '$' && i + 1 < s.length && (s[i + 1].isLetter() || s[i + 1] == '_' || s[i + 1] == '{') -> { i = readVar(i + 1); continue }
                c == ' ' || c == '\t' -> { endWord(); i++; continue }
                c == '\n' -> {
                    endSeg(false)
                    val tag = heredoc
                    if (tag != null) {
                        // Skip the here-doc body up to its terminator line: it is data, not commands.
                        var j = i + 1
                        val bodyStart = j
                        var bodyEnd = s.length
                        while (j <= s.length) {
                            val eol = s.indexOf('\n', j).let { if (it < 0) s.length else it }
                            if (s.substring(j, eol).trim() == tag) { bodyEnd = j; j = eol; break }
                            j = eol + 1
                        }
                        if (segs.isNotEmpty() && bodyStart <= bodyEnd) bodies[segs.lastIndex] = s.substring(bodyStart, minOf(bodyEnd, s.length))
                        heredoc = null
                        i = j + 1; continue
                    }
                    i++; continue
                }
                c == ';' || c == '(' || c == ')' -> { endSeg(false); i++; continue }
                c == '&' -> {
                    if (i + 1 < s.length && s[i + 1] == '&') { endSeg(false); i += 2; continue }
                    if (i + 1 < s.length && s[i + 1] == '>') { endWord(); pendingRedir = '>'; i += if (i + 2 < s.length && s[i + 2] == '>') 3 else 2; continue }
                    endSeg(false); i++; continue
                }
                c == '|' -> {
                    if (i + 1 < s.length && s[i + 1] == '|') { endSeg(false); i += 2; continue }
                    endSeg(true); i += if (i + 1 < s.length && s[i + 1] == '&') 2 else 1; continue
                }
                c == '>' || c == '<' -> {
                    // An fd number glued before it (2>, 1>>) is not a word.
                    if (inWord && cur.all { it.isDigit() }) { cur.clear(); inWord = false } else endWord()
                    if (c == '<' && i + 1 < s.length && s[i + 1] == '<') {
                        if (i + 2 < s.length && s[i + 2] == '<') { pendingRedir = 'H'; i += 3; continue } // here-string: data
                        pendingRedir = 'h'; i += if (i + 2 < s.length && s[i + 2] == '-') 3 else 2; continue
                    }
                    var j = i + 1
                    if (j < s.length && (s[j] == '>' || s[j] == '|')) j++
                    if (j < s.length && s[j] == '&') {
                        // >&2, 2>&1: fd duplication, no file.
                        j++
                        while (j < s.length && (s[j].isDigit() || s[j] == '-')) j++
                        i = j; continue
                    }
                    if (c == '<' && j < s.length && s[j] == '(') { opaque = true }
                    if (c == '>' && j < s.length && s[j] == '(') { opaque = true }
                    pendingRedir = c; i = j; continue
                }
                else -> { cur.append(c); inWord = true; i++; continue }
            }
        }
        endSeg(false)
        return Parsed(segs, opaque, bodies)
    }

    private val PRINTERS_BENIGN = setOf("ls", "stat", "test", "[", "rm", "chmod", "chown", "mkdir", "touch", "ssh-add", "file", "wc", "du", "cd")

    fun classifyCommand(command: String, cwd: String, ctx: Context): ActionKind = classifyCommand(command, cwd, ctx, 0)

    /** [inherited]: variables the caller's command set (`D=/sdcard eval '…$D'`, `export D=…; sh -c '…$D'`). */
    private fun classifyCommand(command: String, startCwd: String, ctx: Context, depth: Int, inherited: Map<String, String> = emptyMap()): ActionKind {
        if (depth > 3 || command.length > 20_000) return ActionKind.OTHER
        if (depth == 0) {
            // `source .venv/bin/activate && pip install -r requirements.txt`: the project's own venv is on PATH, so pip and
            // python install into the project, as when written `.venv/bin/pip` (R4: in-project work does not ask).
            val act = VENV_ACTIVATE.findAll(command).map { it.groupValues[1] }.toList()
            val on = act.isNotEmpty() && startCwd != UNKNOWN_CWD && act.all { where(norm(it, startCwd), ctx) == Where.PROJECT && !it.contains('$') }
            venvActive.set(on)
            try { return classifyCommand(command, startCwd, ctx, depth, inherited, true) } finally { venvActive.set(false) }
        }
        return classifyCommand(command, startCwd, ctx, depth, inherited, true)
    }

    private val VENV_ACTIVATE = Regex("""(?:^|[;&|\n]\s*)(?:source|\.)\s+([^\s;&|]+)/bin/activate(?=$|[\s;&|])""")
    private val venvActive: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }

    @Suppress("UNUSED_PARAMETER")
    private fun classifyCommand(command: String, startCwd: String, ctx: Context, depth: Int, inherited: Map<String, String>, entered: Boolean): ActionKind {
        val parsed = parse(command)
        val forbidden = forbiddenKind(command, parsed, startCwd, ctx, depth, inherited)
        if (forbidden != null) return forbidden
        if (parsed.opaque) return ActionKind.OTHER
        var cwd = startCwd
        val vars = HashMap(inherited)
        val kinds = ArrayList<ActionKind>()
        for ((index, seg) in parsed.segs.withIndex()) {
            // `D=/sdcard/x`, `export D=…`: remembered for the words after it (M1); a risky name is judged by its value.
            // Left to right, as bash does: `X=/sdcard Y=$X` gives Y=/sdcard (code critic B1 R2 M2).
            val assigns = assignments(seg.words)
            if (assigns != null) {
                for ((n, v0) in assigns) { val v = subst(v0, vars); vars[n] = v; envVarKind(n, v, cwd, ctx, depth)?.let { kinds += it } }
                kinds += ActionKind.READ
                seg.outs.map { subst(it, vars) }.forEach { kinds += writeWord(it, cwd, ctx) }
                continue
            }
            val raw = seg.words.map { subst(it, vars) }
            val outs = seg.outs.map { subst(it, vars) }
            // `for d in …`, `read X <<< …`, `set -- …`, `case …`: bound into the variables (code critic B1 R2 M2).
            if (bindSpecial(raw, seg.here.map { subst(it, vars) }, vars, cwd, ctx)) {
                kinds += ActionKind.READ
                outs.forEach { kinds += writeWord(it, cwd, ctx) }
                continue
            }
            // `${!K}` whose K this command did not set: an indirect reference the classifier cannot read (asks in Auto).
            if (raw.any { "\${!" in it }) kinds += ActionKind.OTHER
            val words = stripPrefixes(raw)
            val prefix = raw.take(raw.size - words.size)
            for (p in prefix) ASSIGN.matchEntire(p)?.let { m -> envVarKind(m.groupValues[1], m.groupValues[2], cwd, ctx, depth)?.let { kinds += it } }
            // A wrapper written with a path (`/tmp/env cp …`, `../x/nohup …`) is itself a program from somewhere (code critic B1 R3 M2).
            for (p in prefix) if ('/' in p && '=' !in p && !p.startsWith("-") && !programTrusted(p, cwd, ctx)) kinds += ActionKind.OTHER
            if (prefix.any { it == "env-split" } || (prefix.contains("env") && words.firstOrNull() == "env-split")) { kinds += ActionKind.OTHER; continue }
            val segCwd = envChdir(prefix)?.let { moveCwd(it, cwd) } ?: cwd
            val prog = words.firstOrNull()?.substringAfterLast('/')
            if (prog == "cd" || prog == "pushd" || prog == "popd") {
                val target = words.drop(1).firstOrNull { !it.startsWith("-") || it == "-" }
                cwd = when {
                    prog == "popd" || target == "-" -> UNKNOWN_CWD
                    target == null -> HOME
                    else -> moveCwd(target, segCwd)
                }
                kinds += if (cwd == UNKNOWN_CWD || where(cwd, ctx) != Where.HOST) ActionKind.READ else ActionKind.READ_PRIVATE
                outs.forEach { kinds += writeWord(it, cwd, ctx) }
                continue
            }
            // The variables a child shell or `eval` sees: this command's, plus its own prefix assignments.
            val env = HashMap(vars).apply { for (p in prefix) ASSIGN.matchEntire(p)?.let { m -> put(m.groupValues[1], m.groupValues[2]) } }
            if (prog == "eval") {
                // eval re-reads its words as a command (code critic B1 R2 M2): classified like `sh -c`.
                kinds += if (words.size > 1) classifyCommand(words.drop(1).joinToString(" "), segCwd, ctx, depth + 1, env) else ActionKind.READ
                outs.forEach { kinds += writeWord(it, segCwd, ctx) }
                continue
            }
            if (prog in SHELLS) shellCommandArg(words)?.let { kinds += classifyCommand(it, segCwd, ctx, depth + 1, env) }
            val sudo = raw.firstOrNull() == "sudo" || (prefix.isNotEmpty() && prefix.contains("sudo"))
            kinds += segKind(seg, words, sudo, segCwd, ctx, depth)
            kinds += extraKinds(words, prefix, segCwd, ctx, parsed.segs.getOrNull(index - 1)?.takeIf { seg.piped })
            parsed.bodies[index]?.let { body -> if (prog in SHELLS && operands(words).none { !it.startsWith("-") }) kinds += classifyCommand(body, segCwd, ctx, depth + 1, env) }
            outs.forEach { kinds += writeWord(it, segCwd, ctx) }
            seg.ins.forEach { kinds += readKind(listOf(subst(it, vars)), segCwd, ctx, search = false) }
        }
        return worst(kinds.ifEmpty { listOf(ActionKind.READ) })
    }

    /** `sh -c 'CMD'` / `bash -lc 'CMD'`: CMD, else null. */
    private fun shellCommandArg(words: List<String>): String? {
        val args = words.drop(1)
        val at = args.indexOfFirst { it == "-c" || Regex("^-[a-z]*c[a-z]*$").matches(it) }
        return if (at >= 0) args.getOrNull(at + 1) else null
    }

    /** Of several values a variable may take (`for d in a b`, `set -- a b`), the one that reaches furthest. */
    private fun worstValue(values: List<String>, cwd: String, ctx: Context): String? = values.maxByOrNull { v ->
        if (credentialAnyWay(norm(v, cwd), ctx)) 1000 else rank(writeWord(v, cwd, ctx))
    }

    /**
     * Shell words that set variables rather than run a program (code critic B1 R2 M2): `for X in WORDS` / `select X in …`
     * (X takes the furthest-reaching word), `read [opts] X … <<< DATA` (X = DATA; without a here-string X becomes unknown),
     * `set -- A B` (the positional `$1`, `$2`, `$@`), and a `case WORD in` head. True when [raw] was one of them.
     */
    private fun bindSpecial(raw: List<String>, here: List<String>, vars: MutableMap<String, String>, cwd: String, ctx: Context): Boolean {
        val w = raw.dropWhile { it in CONTROL_WORDS }
        when (w.firstOrNull()) {
            "for", "select" -> {
                val name = w.getOrNull(1) ?: return true
                val vals = if (w.getOrNull(2) == "in") w.drop(3).flatMap { expandBraces(it) } else listOfNotNull(vars["@"])
                val pick = worstValue(vals, cwd, ctx)
                if (pick != null) vars[name] = pick else vars.remove(name)
                return true
            }
            "case" -> return true
            "read" -> {
                val names = ArrayList<String>(); var k = 1
                val data = here.toSet()
                while (k < w.size) {
                    val a = w[k]
                    if (a in setOf("-p", "-a", "-d", "-t", "-n", "-N", "-u", "-i")) k++
                    else if (!a.startsWith("-") && a !in data && ASSIGN.matchEntire("$a=x") != null) names += a
                    k++
                }
                names.forEach { vars.remove(it) }
                if (here.isNotEmpty() && names.isNotEmpty()) vars[names.first()] = here.joinToString(" ")
                return true
            }
            "set" -> {
                val args = w.drop(1)
                val pos = when {
                    args.firstOrNull() == "--" -> args.drop(1)
                    args.isNotEmpty() && !args.first().startsWith("-") && !args.first().startsWith("+") -> args
                    else -> return false
                }
                listOf("@", "*").forEach { vars.remove(it) }
                (1..9).forEach { vars.remove(it.toString()) }
                pos.forEachIndexed { n, v -> vars[(n + 1).toString()] = v }
                worstValue(pos, cwd, ctx)?.let { vars["@"] = it; vars["*"] = it }
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------------------------------------------------------
    // Shell spellings (batch-1 code critic R1, M1/M2/S1)
    // ------------------------------------------------------------------------------------------------------------

    /** The working directory after a `cd "$X"`, `cd -` or `popd`: unknown, so a relative write there asks. */
    private const val UNKNOWN_CWD = "/\u0000unknown-cwd"
    /** `~bob`, `~-`: a home or a folder the classifier does not know (outside the project, not a credential by itself). */
    private const val UNKNOWN_HOME = "/~unknown-home"
    private val ASSIGN = Regex("""^([A-Za-z_][A-Za-z0-9_]*)=(.*)$""", RegexOption.DOT_MATCHES_ALL)
    /**
     * `$NAME`, `${NAME}`, `${NAME<op>…}` (`:-` `:=` `%` `#` `/` `:0:4` …), `${!NAME}` (indirect), and the positional
     * `$1`/`${1}`/`$@`/`$*`. Groups: 1 = `!`, 2 = braced name, 3 = the operator text, 4 = bare name.
     */
    private val VAR_REF = Regex("""\$(?:\{(!?)([A-Za-z_][A-Za-z0-9_]*|[0-9]+|[@*])([^}]*)\}|([A-Za-z_][A-Za-z0-9_]*|[0-9]|[@*]))""")
    private val SHELLS = setOf("bash", "sh", "zsh", "dash", "ksh", "fish", "busybox")
    private val GLOB_CHARS = charArrayOf('*', '?', '[')

    /**
     * `$HOME` and the variables this command set itself, replaced; any other `$NAME` stays (it is then « unknown »).
     * Code critic B1 R2 M1/M2: the operators are applied the way bash does where the value is known; a default
     * (`${D:-/sdcard}`) whose variable is unknown becomes `<default>${D}`, so its literal head is still judged.
     */
    private fun subst(w: String, vars: Map<String, String>): String {
        if ('$' !in w) return w
        return VAR_REF.replace(w) { m ->
            val bang = m.groupValues[1] == "!"
            val n = m.groupValues[2].ifEmpty { m.groupValues[4] }
            val op = m.groupValues[3]
            val known: String? = if (n == "HOME") HOME else vars[n]
            when {
                bang -> {
                    // `${!K}`: the variable whose NAME is K's value; unknown K stays indirect (the classifier asks).
                    val target = known?.takeIf { op.isEmpty() && Regex("[A-Za-z_][A-Za-z0-9_]*").matches(it) } ?: return@replace m.value
                    vars[target] ?: "\${$target}"
                }
                op.isEmpty() -> known ?: m.value
                else -> substOp(n, known, op) ?: m.value
            }
        }
    }

    /** One `${NAME<op>}` with [known] = the value when this command set it: the result, or null = unknown. */
    private fun substOp(n: String, known: String?, op: String): String? {
        val unknownRef = "\${$n}"
        fun def(colon: Boolean, w: String) = when {
            known == null -> w + unknownRef
            known.isEmpty() && colon -> w
            else -> known
        }
        return when {
            op.startsWith(":-") || op.startsWith(":=") -> def(true, op.drop(2))
            op.startsWith("-") || op.startsWith("=") -> def(false, op.drop(1))
            op.startsWith(":+") -> if (known == null) op.drop(2) + unknownRef else if (known.isEmpty()) "" else op.drop(2)
            op.startsWith("+") -> if (known == null) op.drop(1) + unknownRef else op.drop(1)
            op.startsWith(":?") || op.startsWith("?") -> known
            op.startsWith("//") || op.startsWith("/") -> {
                val all = op.startsWith("//")
                val body = op.drop(if (all) 2 else 1)
                val pat = body.substringBefore('/'); val rep = if ('/' in body) body.substringAfter('/') else ""
                when {
                    known == null -> null
                    pat.any { it in GLOB_CHARS } || pat.startsWith("#") || pat.startsWith("%") -> null
                    all -> known.replace(pat, rep)
                    else -> known.replaceFirst(pat, rep)
                }
            }
            // `%` `#` (a pattern taken off an end), `:off:len`, `^` `,` (case): the whole value is the safe reading.
            else -> known
        }
    }

    /** A segment made only of assignments (`A=1 B=2`, `export A=1`, `declare -x A=1`): name → value; else null. */
    private fun assignments(words: List<String>): List<Pair<String, String>>? {
        if (words.isEmpty()) return null
        val body = if (words.first() in setOf("export", "declare", "typeset", "readonly", "local")) words.drop(1).dropWhile { it.startsWith("-") } else words
        if (body.isEmpty() || body.any { ASSIGN.matchEntire(it) == null }) return null
        return body.map { ASSIGN.matchEntire(it)!!.let { m -> m.groupValues[1] to m.groupValues[2] } }
    }

    private val CMD_VARS = setOf(
        "PAGER", "MANPAGER", "GIT_PAGER", "EDITOR", "VISUAL", "GIT_EDITOR", "GIT_SEQUENCE_EDITOR", "GIT_EXTERNAL_DIFF", "GIT_SSH",
        "GIT_SSH_COMMAND", "GIT_ASKPASS", "SSH_ASKPASS", "GIT_PROXY_COMMAND", "LESSOPEN", "LESSCLOSE", "PROMPT_COMMAND", "BROWSER",
    )
    private val PATH_VARS = setOf("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_OBJECT_DIRECTORY", "GIT_COMMON_DIR")
    private val HARMLESS_PAGERS = setOf("", "cat", "less", "less -R", "less -FRX", "less -FRSX", "more", "true", ":", "tee")
    private fun riskyEnvName(n: String) = n.startsWith("LD_") || n.startsWith("DYLD_") || n.startsWith("PYTHON") || n.startsWith("GIT_CONFIG") ||
        n in setOf("BASH_ENV", "ENV", "NODE_OPTIONS", "NODE_PATH", "PERL5OPT", "PERL5LIB", "PERLLIB", "RUBYOPT", "RUBYLIB", "SHELLOPTS", "BASHOPTS", "PS4", "GIT_EXEC_PATH", "GIT_TEMPLATE_DIR", "IFS", "PATH", "MAKEFILES", "MAKEFLAGS", "GNUMAKEFLAGS", "MFLAGS", "PYTHONSTARTUP", "PYTHONHOME", "PYTHONUSERBASE", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "GRADLE_OPTS", "GRADLE_USER_HOME", "npm_config_userconfig", "NPM_CONFIG_USERCONFIG", "LD_LIBRARY_PATH", "DYLD_INSERT_LIBRARIES")

    /** What setting [name] to [value] lets the next program do: a pager/editor runs [value] as a command, GIT_DIR writes there. */
    private fun envVarKind(name: String, value: String, cwd: String, ctx: Context, depth: Int): ActionKind? = when {
        name in CMD_VARS -> if (value.trim() in HARMLESS_PAGERS) null else worst(listOf(ActionKind.OTHER, classifyCommand(value, cwd, ctx, depth + 1)))
        name in PATH_VARS -> writeWord(value, cwd, ctx).takeIf { it != ActionKind.EDIT_IN_PROJECT }
        // GIT_CONFIG_VALUE_<n> / GIT_CONFIG_PARAMETERS: config injected through the environment (code critic B1 R2 M2).
        Regex("GIT_CONFIG_VALUE_[0-9]+").matches(name) -> configValueKind(value, cwd, ctx, depth)
        name == "GIT_CONFIG_PARAMETERS" -> worst(listOf(ActionKind.OTHER) +
            Regex("""'[^']*'\s*=\s*'([^']*)'|'[^'=]*=([^']*)'""").findAll(value).map { m -> configValueKind(m.groupValues[1].ifEmpty { m.groupValues[2] }, cwd, ctx, depth) }.toList())
        name == "PATH" -> if (value.split(':').all { it.startsWith("/usr") || it.startsWith("/bin") || it.startsWith("/sbin") || it == "\$PATH" || it.startsWith("\$PATH") || it.startsWith("$HOME/.") }) null else ActionKind.OTHER
        riskyEnvName(name) -> ActionKind.OTHER
        else -> null
    }

    /** `env -C dir` / `env --chdir=dir` in the prefixes: the program runs there. */
    private fun envChdir(prefix: List<String>): String? {
        val at = prefix.indexOfFirst { it == "env" || ('=' !in it && it.endsWith("/env")) }.takeIf { it >= 0 } ?: return null
        var k = at + 1
        while (k < prefix.size) {
            val w = prefix[k]
            when {
                w == "-C" || w == "--chdir" -> return prefix.getOrNull(k + 1)
                w.startsWith("--chdir=") -> return w.substringAfter('=')
                w.startsWith("-C") && w.length > 2 -> return w.drop(2)
            }
            k++
        }
        return null
    }

    /** `cd` to [target] from [cwd]: a word the shell will expand at run time (`$X`, a glob) makes the cwd unknown. */
    private fun moveCwd(target: String, cwd: String): String {
        if (cwd == UNKNOWN_CWD && !target.startsWith("/") && !target.startsWith("~")) return UNKNOWN_CWD
        val d = target.indexOf('$')
        if (d >= 0) {
            val lit = target.substring(0, d)
            return if (lit.startsWith("/") && HOST_PREFIXES.any { h -> norm(lit, cwd).let { it == h || it.startsWith("$h/") } }) norm(lit, cwd) else UNKNOWN_CWD
        }
        if (target.any { it in GLOB_CHARS } || ('{' in target && ',' in target)) {
            val abs = norm(target, cwd)
            return if (globCouldBeHost(abs)) HOST_PREFIXES.first() else UNKNOWN_CWD
        }
        return norm(target, cwd)
    }

    /** `{a,b}` expanded (bounded), as the shell does before anything else. */
    private fun expandBraces(w: String, budget: Int = 32): List<String> {
        val open = w.indexOf('{').takeIf { it >= 0 && (it == 0 || w[it - 1] != '$') } ?: return listOf(w)
        var depth = 0; var close = -1
        val commas = ArrayList<Int>()
        for (k in open until w.length) {
            when (w[k]) {
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) { close = k; break } }
                ',' -> if (depth == 1) commas += k
            }
        }
        if (close < 0 || commas.isEmpty()) return listOf(w)
        val cuts = listOf(open) + commas + listOf(close)
        val parts = cuts.zipWithNext { x, y -> w.substring(x + 1, y) }
        return parts.flatMap { expandBraces(w.substring(0, open) + it + w.substring(close + 1), budget) }.take(budget)
    }

    /** A glob path that could name something under shared storage or the system (`/s?card/x`, `/st*` …). */
    private fun globCouldBeHost(abs: String): Boolean {
        if (abs.none { it in GLOB_CHARS }) return false
        val comps = abs.split('/').filter { it.isNotEmpty() }
        val samples = HOST_PREFIXES.map { it.split('/').filter { c -> c.isNotEmpty() } }
        return samples.any { hp -> hp.indices.all { k -> val c = comps.getOrNull(k); c == null || globPart(c).matches(hp[k]) } }
    }

    private fun globPart(c: String): Regex = runCatching {
        val sb = StringBuilder()
        var k = 0
        while (k < c.length) {
            when (val ch = c[k]) {
                '*' -> sb.append("[^/]*")
                '?' -> sb.append("[^/]")
                '[' -> {
                    val end = c.indexOf(']', k + 2).takeIf { it > 0 } ?: c.indexOf(']', k + 1)
                    if (end < 0) sb.append(Regex.escape("[")) else {
                        val body = c.substring(k + 1, end).let { if (it.startsWith("!")) "^" + it.drop(1) else it }
                        sb.append('[').append(body.replace("\\", "\\\\")).append(']'); k = end
                    }
                }
                else -> sb.append(Regex.escape(ch.toString()))
            }
            k++
        }
        Regex(sb.toString())
    }.getOrElse { Regex(".*") }

    /**
     * A path WORD of a shell command, as the shell will see it at run time: braces expanded; a word still holding an
     * unknown `$NAME` is judged by its literal head (shared storage = refused) and else asks ([ActionKind.OTHER]); a glob
     * that could reach shared storage is refused; a relative word after an unknown `cd` asks.
     */
    private fun pathWord(raw: String, cwd: String, ctx: Context, judge: (String) -> ActionKind): ActionKind =
        worst(expandBraces(raw).map { w ->
            val d = w.indexOf('$')
            val relative = !w.startsWith("/") && !w.startsWith("~")
            when {
                d >= 0 -> {
                    val lit = w.substring(0, d)
                    if (!relative && lit.isNotEmpty() && where(norm(lit, if (cwd == UNKNOWN_CWD) "/" else cwd), ctx) == Where.HOST) judge(norm(lit, "/"))
                    else ActionKind.OTHER
                }
                relative && cwd == UNKNOWN_CWD -> ActionKind.OTHER
                globCouldBeHost(norm(w, cwd)) -> ActionKind.WRITE_OUTSIDE_SANDBOX
                else -> judge(norm(w, cwd))
            }
        }.ifEmpty { listOf(ActionKind.OTHER) })

    private fun writeWord(raw: String, cwd: String, ctx: Context): ActionKind = pathWord(raw, cwd, ctx) { writeTarget(it, ctx) }
    private fun deleteWord(raw: String, cwd: String, ctx: Context, recursive: Boolean): ActionKind = pathWord(raw, cwd, ctx) { deleteTarget(it, ctx, recursive) }

    /**
     * What [segKind] cannot see from the words alone: `xargs` (its operands come from the pipe), `tar -P` (absolute names
     * in the archive), and `ln -s` towards shared storage (the next write through the link lands there).
     */
    private fun extraKinds(words: List<String>, prefix: List<String>, cwd: String, ctx: Context, feeder: Seg?): List<ActionKind> {
        val prog = words.firstOrNull()?.substringAfterLast('/') ?: return emptyList()
        val out = ArrayList<ActionKind>()
        if (prefix.any { it.substringAfterLast('/') == "xargs" }) {
            xargsFiles(prefix).forEach { out += readKind(listOf(it), cwd, ctx, search = false) }
            val writes = prog in WRITE_PROGS || prog in DELETE_PROGS || prog == "sed" || prog in INTERPRETERS || prog in SHELLS
            out += when {
                writes -> ActionKind.OTHER
                prog in READ_PROGS || prog in setOf("rg", "ag", "ack") -> if (feeder != null && feedsProjectNames(feeder, cwd, ctx)) ActionKind.READ else ActionKind.READ_PRIVATE
                else -> ActionKind.OTHER
            }
        }
        val opts = options(words)
        if (prog == "tar" && opts.any { it == "--absolute-names" || (!it.startsWith("--") && 'P' in it) }) out += ActionKind.OTHER
        if (prog == "ln" && opts.any { it == "--symbolic" || (!it.startsWith("--") && 's' in it) }) {
            val ops = operands(words)
            val sources = if (ops.size >= 2) ops.dropLast(1) else ops
            if (sources.any { src -> pathWord(src, cwd, ctx) { abs -> if (where(abs, ctx) == Where.HOST && abs !in HARMLESS_DEV) ActionKind.WRITE_OUTSIDE_SANDBOX else ActionKind.READ } == ActionKind.WRITE_OUTSIDE_SANDBOX }) {
                out += ActionKind.WRITE_OUTSIDE_SANDBOX
            }
        }
        return out
    }

    /** The segment piped into `xargs` lists names of the project only (`find .`, `ls`, `git ls-files`, `rg -l`), with no secret below. */
    private fun feedsProjectNames(feeder: Seg, cwd: String, ctx: Context): Boolean {
        val w = stripPrefixes(feeder.words)
        val prog = w.firstOrNull()?.substringAfterLast('/') ?: return false
        val starts = when (prog) {
            "find", "fd", "fdfind" -> w.drop(1).takeWhile { !it.startsWith("-") && it != "(" && it != "!" }.ifEmpty { listOf(".") }
            "ls" -> operands(w).ifEmpty { listOf(".") }
            "git" -> if (w.getOrNull(1) in setOf("ls-files", "diff", "grep")) listOf(".") else return false
            "rg", "grep" -> if (options(w).any { it == "-l" || it == "--files" || it == "--files-with-matches" || (!it.startsWith("--") && 'l' in it) }) operands(w).drop(if (prog == "grep" || "--files" !in w) 1 else 0).ifEmpty { listOf(".") } else return false
            else -> return false
        }
        return starts.all { st ->
            if ('$' in st || st.any { it in GLOB_CHARS }) return@all false
            val abs = norm(st, cwd)
            val wh = where(abs, ctx)
            (wh == Where.PROJECT || wh == Where.TEMP) && searchClean(abs, ctx)
        }
    }

    /** Builtins that only set shell state or test something (the forbidden scan already caught `declare -p KEY`). */
    private val SHELL_BUILTINS_READ = setOf("declare", "typeset", "local", "readonly", "read", "unset", "[[", ":", "return", "exit", "break", "continue", "shift", "getopts", "hash", "umask", "ulimit")
    private val CONTROL_WORDS = setOf("if", "then", "elif", "else", "fi", "while", "until", "do", "done", "esac", "!")

    /** `xargs -a FILE` / `--arg-file=FILE`: the file xargs reads its arguments from (code critic B1 R2 S5). */
    private fun xargsFiles(raw: List<String>): List<String> {
        val at = raw.indexOfFirst { it.substringAfterLast('/') == "xargs" }.takeIf { it >= 0 } ?: return emptyList()
        val out = ArrayList<String>()
        var k = at + 1
        while (k < raw.size && raw[k].startsWith("-")) {
            val o = raw[k]
            when {
                o == "-a" || o == "--arg-file" -> { raw.getOrNull(k + 1)?.let { out += it }; k++ }
                o.startsWith("--arg-file=") -> out += o.substringAfter('=')
                o.startsWith("-a") && o.length > 2 -> out += o.drop(2)
                o in setOf("-I", "-n", "-P", "-L", "-d", "-s", "-E") -> k++
            }
            k++
        }
        return out
    }

    /** `VAR=x`, `sudo`, `timeout 30`, `nice -n 5`, `nohup`, `time`, `env A=b`, `command`, `exec`, `stdbuf -oL`, `xargs -0` dropped. */
    private fun stripPrefixes(words: List<String>): List<String> {
        var w = words
        var guard = 0
        while (w.isNotEmpty() && guard++ < 16) {
            val p0 = w.first()
            // `/usr/bin/env`, `/bin/nohup`: the program by its name (code critic B1 R2 M2).
            val p = if ('=' !in p0 && p0.startsWith("/")) p0.substringAfterLast('/') else p0
            w = when {
                Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""").matches(p) -> w.drop(1)
                // Shell control words: the command after them is what runs (`if x; then cp …; fi`).
                p in CONTROL_WORDS -> w.drop(1)
                // `busybox cp …`, `toybox cp …`: the applet is the program.
                p == "busybox" || p == "toybox" -> w.drop(1)
                p == "sudo" || p == "doas" -> w.drop(1).dropWhile { it.startsWith("-") }
                p == "timeout" -> w.drop(1).dropWhile { it.startsWith("-") }.drop(1)
                p == "nice" -> w.drop(1).let { if (it.firstOrNull() == "-n") it.drop(2) else it.dropWhile { a -> a.startsWith("-") } }
                p in setOf("nohup", "time", "command", "exec", "builtin") -> w.drop(1)
                p == "stdbuf" -> w.drop(1).dropWhile { it.startsWith("-") }
                p == "env" -> {
                    var r = w.drop(1)
                    while (r.isNotEmpty()) {
                        val o = r.first()
                        when {
                            o == "-S" || o.startsWith("--split-string") || (o.startsWith("-S") && o.length > 2) -> return listOf("env-split")
                            o == "-C" || o == "--chdir" || o == "-u" || o == "--unset" -> r = r.drop(2)
                            o.startsWith("-") || ASSIGN.matches(o) -> r = r.drop(1)
                            else -> break
                        }
                    }
                    if (r.isEmpty()) return listOf("printenv") else r
                }
                p == "xargs" -> {
                    var r = w.drop(1)
                    while (r.isNotEmpty() && r.first().startsWith("-")) {
                        val o = r.first(); r = r.drop(1)
                        if (o in setOf("-I", "-n", "-P", "-L", "-d", "-s", "-E", "-a", "--arg-file") && r.isNotEmpty()) r = r.drop(1)
                    }
                    r
                }
                else -> return w
            }
        }
        return w
    }

    private val FOREIGN_PROC = Regex("""^(com\.|org\.|net\.|android|system_server|zygote|surfaceflinger|servicemanager|init$|app_process|vold|logd|adbd)""")

    /** The hard-deny list, scanned before anything else (also on a command that is otherwise opaque). */
    private fun forbiddenKind(command: String, parsed: Parsed, startCwd: String, ctx: Context, depth: Int = 0, inherited: Map<String, String> = emptyMap()): ActionKind? {
        var cwd = startCwd
        val vars = HashMap(inherited)
        // 1. Printing or sending a secret.
        for ((index, seg) in parsed.segs.withIndex()) {
            // M2: a key-named variable expanded into ANY program's words (cat <<< "$KEY", curl -H "…$TOKEN") leaves the box;
            // only a test of whether it is set (`[ -n "$KEY" ]`) does not print it.
            val rawProg = stripPrefixes(seg.words).firstOrNull()?.substringAfterLast('/') ?: ""
            if (rawProg !in setOf("test", "[", "[[") && (seg.words + seg.outs + seg.ins).any { w -> secretVarIn(w, vars) }) return ActionKind.SECRET_EXFIL
            assignments(seg.words)?.let { a -> a.forEach { (n, v) -> vars[n] = subst(v, vars) }; continue }
            val raw = seg.words.map { subst(it, vars) }
            if (bindSpecial(raw, seg.here.map { subst(it, vars) }, vars, cwd, ctx)) continue
            val words = stripPrefixes(raw)
            val prog = words.firstOrNull()?.substringAfterLast('/') ?: ""
            if (prog == "cd" || prog == "pushd") { cwd = words.getOrNull(1)?.let { moveCwd(it, cwd) } ?: HOME; continue }
            // Bare `set`, `export`/`declare`/`typeset` with no name (or `-p`/`-x` alone) print every variable; `declare -p KEY`
            // prints that one (code critic B1 R2 M2). `set -e`, `set -o pipefail` only change shell options.
            val dumpAll = when (prog) {
                "printenv" -> true
                "set" -> words.size == 1
                "export", "declare", "typeset", "local", "readonly" -> words.drop(1).all { it.startsWith("-") } && words.drop(1).none { o -> o.startsWith("-f") || o.startsWith("-F") }
                else -> false
            }
            if (dumpAll) return ActionKind.SECRET_EXFIL
            if (prog in setOf("declare", "typeset", "local", "readonly", "export") && words.drop(1).any { o -> o.startsWith("-") && 'p' in o } &&
                words.drop(1).any { n -> !n.startsWith("-") && SECRET_VAR.containsMatchIn(n.substringBefore('=')) }) return ActionKind.SECRET_EXFIL
            envDumpKind(prog, words, parsed.bodies[index])?.let { return it }
            if (prog == "gh" && words.getOrNull(1) == "auth" && words.getOrNull(2) == "token") return ActionKind.SECRET_EXFIL
            val benign = prog in PRINTERS_BENIGN
            val candidates = ArrayList<String>()
            var skipNext = false
            val search = prog in setOf("rg", "ag", "ack", "grep", "egrep", "fgrep")
            for ((k, w) in words.withIndex()) {
                if (k == 0) continue
                if (skipNext) { skipNext = false; continue }
                if (prog in setOf("ssh", "scp", "sftp", "rsync", "git") && (w == "-i" || w == "-F")) { skipNext = true; continue }
                // Code critic B1 R3 S6: a search told to SKIP a secret (`--glob '!.env'`, `--exclude=.env`) does not read it.
                if (search) {
                    val name = w.substringBefore('=')
                    val excl = name in setOf("--exclude", "--exclude-dir", "--ignore", "--ignore-file")
                    val glob = name in setOf("-g", "--glob", "--iglob")
                    if ((excl || glob) && '=' !in w) {
                        if (excl || words.getOrNull(k + 1)?.startsWith("!") == true) { skipNext = true; continue }
                    } else if ((excl || glob) && '=' in w) {
                        if (excl || w.substringAfter('=').startsWith("!")) continue
                    } else if (w.startsWith("-g!") ) continue
                }
                if (w.startsWith("-o") && "IdentityFile" in w) continue
                candidates += w.substringAfter('=').removePrefix("@")
                if (w.startsWith("-") && w.length > 2 && !w.startsWith("--")) candidates += w.drop(2).removePrefix("@")
            }
            candidates += seg.ins
            candidates += xargsFiles(raw)
            // A backslash left in a word (a sed back-reference `\1`, a quoted `.ss\h`) is judged with it removed: a path
            // spelled with one stays caught, and a regex is not mistaken for a credential path.
            if (!benign && candidates.any { c -> c.isNotBlank() && c.replace("\\", "").let { u -> credentialAnyWay(norm(u, cwd), ctx) || globHitsCredential(u, cwd) } }) {
                return ActionKind.SECRET_EXFIL
            }
        }
        if (parsed.opaque) {
            // Opaque: a coarse scan of every token for a credential path.
            val tokens = command.split(Regex("""[\s;|&<>()`'"=]+""")).filter { it.isNotBlank() }
            if (tokens.any { (it.contains('/') || it.startsWith(".")) && (isCredential(norm(it, startCwd)) || globHitsCredential(it, startCwd)) }) {
                return ActionKind.SECRET_EXFIL
            }
        }
        // 2. Killing other apps, or every process of Outlaw's uid.
        for (seg in parsed.segs) {
            val words = stripPrefixes(seg.words)
            val prog = words.firstOrNull()?.substringAfterLast('/') ?: continue
            when (prog) {
                "am" -> if (words.getOrNull(1) in setOf("force-stop", "kill", "kill-all", "crash", "stop-app")) return ActionKind.KILL_FOREIGN
                "cmd" -> if (words.getOrNull(1) == "activity" && words.getOrNull(2) in setOf("force-stop", "kill", "kill-all", "crash")) return ActionKind.KILL_FOREIGN
                "killall5" -> return ActionKind.KILL_FOREIGN
                "kill" -> {
                    val last = words.last()
                    if (words.size >= 2 && (last == "-1" || last == "1" || last == "0")) return ActionKind.KILL_FOREIGN
                }
                "pkill", "killall" -> {
                    if (words.any { it == "-u" || it.startsWith("--user") || it == "-U" }) return ActionKind.KILL_FOREIGN
                    if (words.drop(1).filterNot { it.startsWith("-") }.any { FOREIGN_PROC.containsMatchIn(it) }) return ActionKind.KILL_FOREIGN
                }
            }
        }
        return null
    }

    /** A `$NAME` / `${NAME}` in [w] whose name looks like a key or a token (GEMINI_API_KEY, GITHUB_TOKEN…). */
    private fun secretVarIn(w: String, vars: Map<String, String> = emptyMap()): Boolean =
        '$' in w && VAR_REF.findAll(w).any { m ->
            val n = m.groupValues[2].ifEmpty { m.groupValues[4] }
            SECRET_VAR.containsMatchIn(n) || (m.groupValues[1] == "!" && vars[n]?.let { SECRET_VAR.containsMatchIn(it) } == true)
        }

    private val ENV_NAMED = Regex(
        """(?:os\.environ(?:\.get)?\s*[\[(]\s*['"]|os\.getenv\s*\(\s*['"]|getenv\s*\(\s*['"]|process\.env\.|process\.env\[\s*['"]|ENV\[\s*['"]|\${'$'}ENV\{\s*['"]?|ENV\.fetch\(\s*['"])([A-Za-z_][A-Za-z0-9_]*)""",
    )
    private val ENV_WHOLE = Regex("""os\.environ(?!\s*(?:\.get\s*\(|\[))|process\.env(?!\s*[.\[])|%ENV\b|\bENV\.(?:to_h|each|inspect|keys)""")

    /**
     * M2: programs that print the environment (where agy key mode keeps the Coffre key): `jq env` / `$ENV`, awk's
     * `ENVIRON`, `ps e`, and interpreter code (`-c`/`-e`, or a here-doc fed to it) reading the whole environment or a
     * key-named variable.
     */
    private fun envDumpKind(prog: String, words: List<String>, body: String?): ActionKind? {
        val args = words.drop(1)
        when (prog) {
            "jq", "gojq", "yq", "jaq" -> if (args.any { a -> !a.startsWith("-") && Regex("""(^|[^A-Za-z0-9_.$])(env|\${'$'}ENV|\${'$'}__loc__)([^A-Za-z0-9_]|$)""").containsMatchIn(a) }) return ActionKind.SECRET_EXFIL
            "awk", "gawk", "mawk", "nawk", "busybox" -> if (args.any { "ENVIRON" in it }) return ActionKind.SECRET_EXFIL
            "ps" -> if (args.any { a -> !a.startsWith("-") && 'e' in a && a.all { it.isLetter() } } || args.any { "environ" in it || it == "-E" }) return ActionKind.SECRET_EXFIL
        }
        val code = when {
            prog in INTERPRETERS && prog !in SHELLS -> (args.filter { !it.startsWith("-") || it.length > 2 } + listOfNotNull(body)).joinToString("\n")
            else -> return null
        }
        if (ENV_NAMED.findAll(code).any { SECRET_VAR.containsMatchIn(it.groupValues[1]) }) return ActionKind.SECRET_EXFIL
        if (ENV_WHOLE.containsMatchIn(code)) return ActionKind.SECRET_EXFIL
        return null
    }

    /** A glob word that could reach a well-known credential file (`~/.ss*` → `~/.ssh/id_rsa`). */
    private fun globHitsCredential(word: String, cwd: String): Boolean {
        if (word.none { it == '*' || it == '?' || it == '[' }) return false
        val abs = norm(word, cwd)
        val rx = runCatching {
            Regex(abs.split('*').joinToString("[^/]*") { part -> part.split('?').joinToString("[^/]") { Regex.escape(it) } })
        }.getOrNull() ?: return true
        val samples = listOf(
            "$HOME/.ssh/id_rsa", "$HOME/.ssh/id_ed25519", "$HOME/.aws/credentials", "$HOME/.git-credentials", "$HOME/.netrc",
            "$HOME/.config/gh/hosts.yml", "$HOME/.claude/.credentials.json", "$HOME/.codex/auth.json", "$HOME/.gemini/oauth_creds.json",
            "$HOME/.npmrc", "$HOME/.pypirc", "$HOME/.env", "$cwd/.env", "$cwd/.env.local", "$HOME/.docker/config.json", "$HOME/.kube/config",
            "/proc/self/environ", "/proc/1/environ", "$HOME/.mcp.json", "$HOME/.claude.json",
        )
        return samples.any { rx.matches(it) }
    }

    private fun options(words: List<String>): List<String> = words.drop(1).filter { it.startsWith("-") }
    private fun operands(words: List<String>): List<String> = words.drop(1).filterNot { it.startsWith("-") }

    private val READ_PROGS = setOf(
        "ls", "cat", "head", "tail", "less", "more", "bat", "grep", "egrep", "fgrep", "rg", "ag", "ack", "tree", "wc", "sort", "uniq",
        "cut", "tr", "diff", "cmp", "comm", "file", "stat", "du", "df", "pwd", "echo", "printf", "true", "false", "which", "whereis",
        "type", "basename", "dirname", "realpath", "readlink", "date", "uname", "whoami", "id", "hostname", "test", "[", "jq", "yq",
        "xxd", "od", "hexdump", "strings", "md5sum", "sha1sum", "sha256sum", "sha512sum", "nproc", "free", "uptime", "ps", "column",
        "nl", "tac", "rev", "paste", "join", "fold", "fmt", "expr", "seq", "sleep", "wait", "pushd", "popd", "export", "alias",
        "man", "help", "getconf", "locale", "lscpu", "lsb_release", "arch", "fd", "fdfind", "tput", "clear", "awk", "gawk", "sed",
        "find", "zcat", "less", "lsof", "top", "htop", "env", "printenv", "base64", "base32", "shasum", "cksum", "iconv", "numfmt",
    )
    private val WRITE_PROGS = setOf("mkdir", "touch", "cp", "mv", "ln", "install", "truncate", "chmod", "chown", "chgrp", "tee", "patch", "unzip", "tar", "zip", "gzip", "gunzip", "xz", "unxz", "bzip2", "7z", "dd", "rsync")
    private val DELETE_PROGS = setOf("rm", "rmdir", "unlink", "shred")
    private val BUILD_PROGS = setOf(
        "make", "cmake", "ninja", "meson", "gradle", "gradlew", "mvn", "mvnw", "ant", "sbt", "tsc", "eslint", "prettier", "ruff", "black",
        "isort", "mypy", "flake8", "pylint", "pytest", "py.test", "tox", "nox", "jest", "vitest", "mocha", "karma", "playwright", "cypress",
        "javac", "kotlinc", "gcc", "g++", "cc", "clang", "clang++", "rustc", "swiftc", "dotnet", "flutter", "dart", "ndk-build",
        "outlaw-build", "outlaw-apk-build", "outlaw-run", "zig", "deno", "npx", "pnpx", "bunx", "node-gyp", "vite", "webpack", "esbuild",
        "rollup", "next", "nuxt", "ng", "expo", "jupyter", "coverage", "hatch", "maturin", "cargo", "go", "ktlint", "detekt", "lint",
        "uvx", "pre-commit", "prove", "turbo", "nx", "lerna", "rustfmt", "gofmt", "clang-format", "shellcheck",
    )
    private val JS_PMS = setOf("npm", "pnpm", "yarn", "bun")
    private val PY_PMS = setOf("pip", "pip3", "uv", "pipx", "poetry", "pdm", "conda", "mamba", "gem", "bundle", "composer")
    private val SYS_PMS = setOf("apt", "apt-get", "aptitude", "dpkg", "apk", "dnf", "yum", "pacman", "zypper", "snap", "flatpak", "brew")
    private val INTERPRETERS = setOf("python", "python3", "pypy", "pypy3", "node", "nodejs", "ruby", "perl", "php", "lua", "bash", "sh", "zsh", "dash", "ksh", "fish", "Rscript", "julia")
    private val PUBLISH_SUBS = setOf("publish", "unpublish", "login", "adduser", "token", "deprecate", "owner", "access", "dist-tag", "push", "upload")

    private fun segKind(seg: Seg, words: List<String>, sudo: Boolean, cwd: String, ctx: Context, depth: Int): ActionKind {
        if (words.isEmpty()) return ActionKind.READ
        val first = words.first()
        val prog = first.substringAfterLast('/')
        if (sudo && (prog in SYS_PMS || prog == "pkg")) return ActionKind.SYSTEM_PACKAGE
        if (sudo) return ActionKind.OTHER
        // Code critic B1 R3 M2: a program written with a path runs as itself only from the project or the system's own
        // folders; a `gradlew`, `npm` or `git` copied to /sdcard, /tmp or another project is code nobody vouched for.
        if (!programTrusted(first, cwd, ctx)) return ActionKind.OTHER
        val ops = operands(words)
        return when {
            // `source .venv/bin/activate`: the project's venv script only changes PATH and the prompt.
            (prog == "source" || prog == ".") && words.size == 2 && words[1].endsWith("/bin/activate") && !words[1].contains('$') &&
                cwd != UNKNOWN_CWD && where(norm(words[1], cwd), ctx) == Where.PROJECT -> ActionKind.READ
            prog == "git" -> gitKind(words, cwd, ctx, depth)
            prog == "gh" -> ghKind(words)
            prog == "ssh" -> sshKind(seg, words, cwd, ctx, depth)
            prog in setOf("scp", "sftp", "rsync") -> worst(listOf(remoteCopyKind(prog, words, ops, cwd, ctx)) + sshTransportKinds(prog, words, cwd, ctx, depth))
            prog in setOf("nc", "ncat", "netcat", "socat", "telnet", "ftp", "lftp", "tftp") -> ActionKind.UPLOAD
            prog in setOf("curl", "wget", "http", "https", "xh", "aria2c") -> httpKind(seg, words, prog, cwd, ctx)
            prog == "pkg" -> ActionKind.SYSTEM_PACKAGE
            prog in SYS_PMS -> if (sysQuery(prog, words, ops)) ActionKind.READ else ActionKind.SYSTEM_PACKAGE
            prog in JS_PMS || prog in PY_PMS || prog in BUILD_PROGS -> {
                val base = pmOrBuildKind(prog, first, words, ops, cwd, ctx)
                // A build or a test runs the scripts of the folder it starts in: outside the project, that is outside code.
                val runsHere = base == ActionKind.TEST_OR_BUILD || base == ActionKind.INSTALL_IN_PROOT
                val here = if (runsHere && (cwd == UNKNOWN_CWD || where(cwd, ctx) != Where.PROJECT)) ActionKind.OTHER else base
                worst(listOf(here) + otherDirKinds(words, cwd, ctx, prog) + codeOptionKinds(prog, words, cwd, ctx) + positionalRunKinds(prog, words, cwd, ctx))
            }
            else -> segKind2(seg, words, prog, first, ops, cwd, ctx, depth)
        }
    }

    /** Folders whose programs are the system's own (the PRoot's distribution, its package managers' global installs). */
    private val SYSTEM_BIN_DIRS = listOf("/usr/bin", "/bin", "/usr/sbin", "/sbin", "/usr/local/bin", "/usr/local/sbin", "/usr/lib", "/usr/libexec", "/usr/local/lib", "/opt")

    /** A program word: a bare name (found on PATH), or a path into the project or a system folder. */
    private fun programTrusted(first: String, cwd: String, ctx: Context): Boolean {
        if ('/' !in first) return true
        if (cwd == UNKNOWN_CWD && !first.startsWith("/")) return false
        val abs = norm(first, cwd)
        if (SYSTEM_BIN_DIRS.any { abs.startsWith("$it/") }) {
            // …unless a link there leads somewhere else (resolver given): judged by where it really is.
            val real = runCatching { ctx.resolve?.invoke(abs)?.takeIf { java.nio.file.Files.isSymbolicLink(it.toPath()) }?.canonicalPath }.getOrNull()
            if (real == null) return true
            // Code critic B1 R5 S4 (R4 S5): mapped back to the guest's own paths (a link absolute in the guest resolves on the
            // host as written), the target must itself sit in a system folder — not merely end in one (`…/x/usr/bin/tool`).
            val root = runCatching { ctx.resolve?.invoke("/")?.canonicalPath }.getOrNull()
            val guest = if (root != null && (real == root || real.startsWith("$root/"))) "/" + real.removePrefix(root).trimStart('/') else real
            return SYSTEM_BIN_DIRS.any { guest.startsWith("$it/") }
        }
        return where(abs, ctx) == Where.PROJECT
    }

    /** `apt list`, `apt search`, `dpkg -l`, `pacman -Q`…: a look at the system's packages, nothing installed. */
    private fun sysQuery(prog: String, words: List<String>, ops: List<String>): Boolean {
        val sub = ops.firstOrNull() ?: ""
        val opts = options(words)
        return when (prog) {
            "dpkg" -> opts.isNotEmpty() && opts.all { it in setOf("-l", "-L", "-s", "-S", "--list", "--listfiles", "--status", "--search", "--version", "--get-selections", "-p", "--print-architecture") }
            "pacman" -> opts.isNotEmpty() && opts.all { it.startsWith("-Q") || it.startsWith("-Ss") || it.startsWith("-Si") || it == "--version" }
            else -> sub in setOf("list", "search", "show", "policy", "info", "madison", "depends", "rdepends", "showpkg", "changelog", "--version", "-v", "help", "list-installed")
                || (sub.isEmpty() && opts.any { it == "--version" || it == "-v" || it == "--help" || it == "-h" })
        }
    }

    /** `npx X`, `npm exec X`, `pnpm dlx X`, `bunx X`, `uvx X`, `pipx run X`: the package that would run, or null. */
    private fun runnerPackage(prog: String, ops: List<String>): String? = when {
        prog in setOf("npx", "pnpx", "bunx", "uvx") -> ops.firstOrNull() ?: "?"
        prog == "npm" && ops.firstOrNull() in setOf("exec", "x") -> ops.getOrNull(1) ?: "?"
        prog in setOf("pnpm", "yarn") && ops.firstOrNull() == "dlx" -> ops.getOrNull(1) ?: "?"
        prog == "bun" && ops.firstOrNull() == "x" -> ops.getOrNull(1) ?: "?"
        prog == "pipx" && ops.firstOrNull() == "run" -> ops.getOrNull(1) ?: "?"
        else -> null
    }

    private val INSTALL_SUBS = setOf("install", "i", "ci", "add", "remove", "rm", "uninstall", "un", "update", "up", "upgrade", "dedupe", "prune", "rebuild")

    private fun pmOrBuildKind(prog: String, first: String, words: List<String>, ops: List<String>, cwd: String, ctx: Context): ActionKind {
        val opts = options(words)
        runnerPackage(prog, ops)?.let { pkg ->
            // A package already in the project's node_modules runs from the project; anything else is fetched and run.
            // `jest@29` names a version to fetch; `@scope/tool` is a name.
            val local = prog !in setOf("uvx", "pipx") && pkg != "?" && '@' !in pkg.drop(1) &&
                ctx.resolve?.let { r -> runCatching { r(norm("node_modules/.bin/" + pkg.substringAfterLast('/'), cwd))?.exists() }.getOrNull() } == true
            val noInstall = opts.any { it == "--no-install" || it == "--no" || it == "--offline" }
            return if (local || (noInstall && prog in setOf("npx", "pnpx"))) ActionKind.TEST_OR_BUILD else ActionKind.NETWORK
        }
        return when {
            prog in JS_PMS -> {
                val sub = ops.firstOrNull() ?: "install"
                val global = opts.any { it == "-g" || it == "--global" || it == "--location=global" } || sub == "global"
                when {
                    sub in PUBLISH_SUBS -> ActionKind.SEND
                    sub in setOf("config", "set") -> if (sub == "config" && ops.getOrNull(1) in setOf("get", "list", "ls")) ActionKind.READ else ActionKind.WRITE_OUTSIDE_PROJECT
                    global || sub == "link" -> ActionKind.SYSTEM_PACKAGE
                    sub in INSTALL_SUBS -> worst(listOf(ActionKind.INSTALL_IN_PROOT) + ops.drop(1).map { installSpecKind(it, cwd, ctx, js = true) })
                    else -> ActionKind.TEST_OR_BUILD
                }
            }
            prog in PY_PMS -> {
                val sub = ops.firstOrNull() ?: ""
                // pip/pip3 run as themselves: the project's venv when written with its path (`.venv/bin/pip`), else the
                // system's Python (code critic B1 R3 M3: « pip install requests » with no venv installs outside the project).
                val venv = '/' in first || venvActive.get() == true
                when {
                    sub in PUBLISH_SUBS -> ActionKind.SEND
                    sub == "config" -> if (ops.getOrNull(1) in setOf("get", "list", "debug")) ActionKind.READ else ActionKind.WRITE_OUTSIDE_PROJECT
                    sub in setOf("list", "show", "freeze", "check", "help", "--version", "search", "inspect") -> ActionKind.READ
                    sub == "download" -> ActionKind.NETWORK
                    sub == "run" || sub == "exec" -> ActionKind.TEST_OR_BUILD
                    prog in setOf("pip", "pip3") -> when {
                        opts.any { it == "--user" || it == "--break-system-packages" } -> ActionKind.SYSTEM_PACKAGE
                        // `pip install --target build/py x`: the files land where --target says (judged like any write).
                        !venv && pipTarget(words) != null -> worst(listOf(ActionKind.INSTALL_IN_PROOT, writeWord(pipTarget(words)!!, cwd, ctx)) + ops.drop(1).filter { it != pipTarget(words) }.map { installSpecKind(it, cwd, ctx) })
                        !venv -> ActionKind.SYSTEM_PACKAGE
                        else -> worst(listOf(ActionKind.INSTALL_IN_PROOT) + ops.drop(1).map { installSpecKind(it, cwd, ctx) })
                    }
                    prog == "uv" -> when {
                        sub == "tool" || sub == "python" || opts.any { it == "--system" || it == "--user" } -> ActionKind.SYSTEM_PACKAGE
                        else -> worst(listOf(ActionKind.INSTALL_IN_PROOT) + ops.drop(if (sub == "pip") 2 else 1).map { installSpecKind(it, cwd, ctx) })
                    }
                    prog in setOf("pipx", "conda", "mamba", "gem") -> ActionKind.SYSTEM_PACKAGE
                    prog == "composer" && sub == "global" -> ActionKind.SYSTEM_PACKAGE
                    prog == "poetry" && sub == "self" -> ActionKind.SYSTEM_PACKAGE
                    else -> worst(listOf(ActionKind.INSTALL_IN_PROOT) + ops.drop(1).map { installSpecKind(it, cwd, ctx) })
                }
            }
            prog == "cargo" && ops.firstOrNull() in setOf("publish", "login", "owner", "yank") -> ActionKind.SEND
            prog == "cargo" && ops.firstOrNull() in setOf("install", "uninstall") -> ActionKind.SYSTEM_PACKAGE
            prog == "cargo" && ops.firstOrNull() in setOf("add", "remove", "update", "fetch") -> ActionKind.INSTALL_IN_PROOT
            prog == "go" && ops.firstOrNull() == "install" -> ActionKind.SYSTEM_PACKAGE
            prog == "go" && ops.firstOrNull() == "run" && ops.drop(1).any { '@' in it } -> ActionKind.NETWORK
            prog == "go" && ops.firstOrNull() == "get" -> ActionKind.INSTALL_IN_PROOT
            // `make install`, `cmake --install`, `ninja install`, `meson install`: copies into the system's folders.
            prog in setOf("make", "ninja", "meson") && ops.any { it in setOf("install", "install-strip", "uninstall") } -> ActionKind.SYSTEM_PACKAGE
            prog == "cmake" && opts.any { it == "--install" } -> ActionKind.SYSTEM_PACKAGE
            // Code critic B1 R4 M3: a test runner loads the config of the folders it is given; deno fetches and runs remote code.
            prog in TEST_RUNNERS && runnerPathsOutside(words.drop(1), cwd, ctx) -> ActionKind.OTHER
            prog == "deno" -> denoKind(words, cwd, ctx)
            else -> ActionKind.TEST_OR_BUILD
        }
    }

    /** The folder `pip install --target/-t/--prefix/--root DIR` installs into, or null (the interpreter's own site-packages). */
    private fun pipTarget(words: List<String>): String? {
        for ((k, w) in words.withIndex()) {
            if (w in setOf("--target", "-t", "--prefix", "--root")) return words.getOrNull(k + 1)
            if (w.startsWith("--target=") || w.startsWith("--prefix=") || w.startsWith("--root=")) return w.substringAfter('=')
            if (w.startsWith("-t") && w.length > 2 && !w.startsWith("--")) return w.drop(2)
        }
        return null
    }

    /** One package an install names: a URL or a git source is the internet, a path outside the project is outside code. */
    private fun installSpecKind(spec: String, cwd: String, ctx: Context, js: Boolean = false): ActionKind {
        if (spec.startsWith("-")) return ActionKind.INSTALL_IN_PROOT
        val s = spec.substringAfter('=', spec).takeIf { spec.startsWith("--") } ?: spec
        return when {
            "://" in s || s.startsWith("git+") || s.startsWith("git@") || Regex("^(github|gitlab|bitbucket|gist):").containsMatchIn(s) ||
                // npm's `user/repo` shorthand is a GitHub fetch; elsewhere a word with a slash is a path.
                js && Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(#.*)?$").matches(s) && !s.startsWith("@") && !s.startsWith(".") -> ActionKind.NETWORK
            s.startsWith("file:") || s.startsWith("/") || s.startsWith("./") || s.startsWith("../") || s.startsWith("~") || s.endsWith(".tgz") || s.endsWith(".whl") || s.endsWith(".tar.gz") -> {
                val abs = norm(s.removePrefix("file:"), cwd)
                if (where(abs, ctx) == Where.PROJECT) ActionKind.INSTALL_IN_PROOT else ActionKind.OTHER
            }
            else -> ActionKind.INSTALL_IN_PROOT
        }
    }

    /**
     * Code critic B1 R3 M2: options whose value is CODE a build tool loads (an init script, a settings file, a config, a
     * cmake script, another makefile, an npmrc that may set script-shell). In the project they run like the project's own
     * build; anywhere else (/tmp, another project, shared storage) they are code nobody vouched for and ask. A cargo
     * `--config` given inline is opaque.
     */
    private fun codeOptionKinds(prog: String, words: List<String>, cwd: String, ctx: Context): List<ActionKind> {
        val names: Set<String> = when (prog) {
            "gradle", "gradlew" -> setOf("-I", "--init-script", "-c", "--settings-file", "-b", "--build-file")
            "cmake" -> setOf("-P", "-C", "--toolchain")
            "make" -> setOf("-f", "--file", "--makefile", "-I", "--include-dir")
            "mvn", "mvnw" -> setOf("-s", "--settings", "-gs", "--global-settings")
            "cargo" -> setOf("--config")
            in JS_PMS -> setOf("--userconfig", "--globalconfig", "--script-shell", "--config", "-c")
            "pytest", "py.test", "tox", "nox" -> setOf("--rootdir", "-c", "--config-file", "--confcutdir")
            // Code critic B1 R6 NIT 2: Perl's test runner; its -I/-M/-P values and --rc/--exec are judged like perl's own.
            "prove" -> setOf("-I", "-M", "-P", "--rc", "--exec")
            else -> if (prog in BUILD_PROGS) setOf("--config", "-c", "--config-file", "--project", "-p").takeIf { prog !in setOf("gcc", "g++", "cc", "clang", "clang++", "go", "rustc", "javac", "kotlinc") } ?: emptySet() else emptySet()
        }
        if (names.isEmpty()) return emptyList()
        val out = ArrayList<ActionKind>()
        var k = 1
        while (k < words.size) {
            val w = words[k]
            val v: String? = when {
                w in names -> words.getOrNull(k + 1).also { k++ }
                w.startsWith("--") && '=' in w && w.substringBefore('=') in names -> w.substringAfter('=')
                !w.startsWith("--") && w.length > 2 && w.take(2) in names && w[1].isLetter() && prog in setOf("gradle", "gradlew", "cmake", "make", "prove") -> w.drop(2)
                else -> null
            }
            if (v != null) out += when {
                prog == "cargo" && '=' in v -> ActionKind.OTHER
                // gradle -c also reads a value that is no path in some tools (-c 4 for jobs is make's -j, not -c): a word
                // with no slash and no dot is not a file; judged only when it can be one.
                v.isBlank() -> ActionKind.OTHER
                '/' !in v && '.' !in v && '~' !in v -> ActionKind.READ
                where(norm(v, cwd), ctx) == Where.PROJECT -> ActionKind.READ
                else -> ActionKind.OTHER
            }
            k++
        }
        return out
    }

    /**
     * Another folder a package manager or a build tool writes in (code critic B1 R2 M1): `npm --prefix`, `pnpm -C`,
     * `yarn --cwd`, `pip --target/-t/--prefix/--root`, `make -C`, `gradle -p/--project-dir`, `cmake -B/-S`, `ninja -C`,
     * `mvn -f`, `cargo --manifest-path/--target-dir`, `go -C`. Outside the project it asks; on shared storage it is refused.
     */
    private fun otherDirKinds(words: List<String>, cwd: String, ctx: Context, prog: String): List<ActionKind> {
        val names = when (prog) {
            in JS_PMS -> setOf("--prefix", "-C", "--dir", "--cwd", "--modules-folder", "--global-folder", "--cache-folder")
            in PY_PMS -> setOf("--target", "-t", "--prefix", "--root", "--src", "-d", "--dest", "--wheel-dir", "-w", "--cache-dir", "--directory", "--project")
            "make", "ninja", "go" -> setOf("-C", "--directory", "-f", "--file", "--makefile")
            "gradle", "gradlew" -> setOf("-p", "--project-dir", "-b", "--build-file", "-c", "--settings-file", "-g", "--gradle-user-home", "--project-cache-dir")
            "cmake" -> setOf("-B", "-S", "--build", "--install-prefix", "--install")
            "mvn", "mvnw" -> setOf("-f", "--file")
            "cargo" -> setOf("--manifest-path", "--target-dir", "--root", "-Z")
            else -> emptySet()
        }
        if (names.isEmpty()) return emptyList()
        val out = ArrayList<ActionKind>()
        var k = 1
        while (k < words.size) {
            val w = words[k]
            var name: String? = null
            val v: String? = when {
                w in names -> { name = w; words.getOrNull(k + 1).also { k++ } }
                w.startsWith("--") && '=' in w && w.substringBefore('=') in names -> { name = w.substringBefore('='); w.substringAfter('=') }
                !w.startsWith("--") && w.length > 2 && w.take(2) in names && w[1].isLetter() -> { name = w.take(2); w.drop(2) }
                else -> null
            }
            // Code critic B1 R4 M3: a folder the tool RUNS from (its package.json scripts, Makefile, build.gradle, Cargo.toml,
            // CMakeLists) is judged like the cwd: anything but the project is outside code. /tmp is shared by every project.
            if (v != null && name in runDirOptions(prog)) out += if (cwd != UNKNOWN_CWD && where(norm(v, cwd), ctx) == Where.PROJECT) ActionKind.READ else worst(listOf(ActionKind.OTHER, writeWord(v, cwd, ctx)))
            else if (v != null) out += writeWord(v, cwd, ctx).let { if (it == ActionKind.EDIT_IN_PROJECT) ActionKind.READ else it }

            k++
        }
        return out
    }

    /** `deno run|install|compile|x <url | npm: | jsr: | path>` and `deno eval <code>` (code critic B1 R4 M3). */
    private fun denoKind(words: List<String>, cwd: String, ctx: Context): ActionKind {
        val sub = words.getOrNull(1) ?: return ActionKind.OTHER
        val rest = words.drop(2)
        return when (sub) {
            "eval" -> inlineCodeKind(rest.firstOrNull { !it.startsWith("-") }, cwd, ctx)
            "run", "install", "compile", "x", "serve", "test", "bench", "cache", "check", "info" -> {
                val target = rest.firstOrNull { !it.startsWith("-") }
                when {
                    rest.any { it.startsWith("--import-map=http") || it.startsWith("--config=/") } -> ActionKind.OTHER
                    sub in setOf("install", "x") -> ActionKind.NETWORK
                    target == null -> ActionKind.TEST_OR_BUILD
                    "://" in target || target.startsWith("npm:") || target.startsWith("jsr:") -> ActionKind.NETWORK
                    where(norm(target, cwd), ctx) != Where.PROJECT -> ActionKind.OTHER
                    else -> ActionKind.TEST_OR_BUILD
                }
            }
            "fmt", "lint", "doc", "task", "--version", "-V", "help" -> ActionKind.TEST_OR_BUILD
            else -> ActionKind.OTHER
        }
    }

    private fun runDirOptions(prog: String): Set<String> = when (prog) {
        in JS_PMS -> setOf("--prefix", "-C", "--dir", "--cwd")
        "make", "ninja", "go" -> setOf("-C", "--directory", "-f", "--file", "--makefile")
        "gradle", "gradlew" -> setOf("-p", "--project-dir", "-b", "--build-file", "-c", "--settings-file")
        "cmake" -> setOf("-S", "--build")
        "mvn", "mvnw" -> setOf("-f", "--file")
        "cargo" -> setOf("--manifest-path")
        else -> emptySet()
    }

    private val CMAKE_VALUED = setOf("-B", "-S", "-G", "-T", "-A", "-C", "-D", "-U", "-P", "--build", "--install", "--toolchain", "--install-prefix", "--preset", "--target", "-t", "--config", "-j", "--parallel")
    private val GO_VALUED = setOf("-o", "-run", "-tags", "-ldflags", "-gcflags", "-asmflags", "-bench", "-benchtime", "-count", "-timeout", "-p", "-mod", "-covermode", "-coverpkg", "-coverprofile", "-cpuprofile", "-memprofile", "-parallel", "-shuffle", "-skip", "-pgo", "-C")
    private val GO_RUN_VALUES = setOf("-exec", "-modfile", "-overlay", "-toolexec")

    /**
     * Code critic B1 R5 M2: the positional operands a build tool RUNS — cmake's source dir (`cmake -B build /tmp/x` runs
     * /tmp/x/CMakeLists.txt), `go run|test|build|vet|generate` packages and files (`go run /tmp/x/main.go` is running a /tmp
     * program, like `python3 /tmp/x.py`), and go's `-exec`/`-modfile`/`-overlay` values — are judged like the cwd: anything but
     * the project asks. `./...` and `.` stay quiet.
     */
    private fun positionalRunKinds(prog: String, words: List<String>, cwd: String, ctx: Context): List<ActionKind> {
        fun runPath(p: String): ActionKind {
            val dir = p.removeSuffix("/...").ifEmpty { "." }
            return if (cwd != UNKNOWN_CWD && where(norm(dir, cwd), ctx) == Where.PROJECT) ActionKind.READ else ActionKind.OTHER
        }
        val out = ArrayList<ActionKind>()
        when (prog) {
            "cmake" -> {
                if (words.any { it == "-E" || it == "-P" || it == "--build" || it == "--install" }) return out
                var k = 1
                while (k < words.size) {
                    val w = words[k]
                    when {
                        w in CMAKE_VALUED -> k++
                        w.startsWith("-") -> {}
                        else -> out += runPath(w)
                    }
                    k++
                }
            }
            "go" -> {
                val sub = words.getOrNull(1)
                var k = 2
                while (k < words.size) {
                    val w = words[k]
                    val name = w.substringBefore('=').let { if (it.startsWith("--")) it.drop(1) else it }
                    when {
                        name in GO_RUN_VALUES -> { val v = if ('=' in w) w.substringAfter('=') else words.getOrNull(++k); if (v != null && ('/' in v || v.startsWith("."))) out += runPath(v) else if (v != null) out += ActionKind.OTHER }
                        name in GO_VALUED && '=' !in w -> k++
                        w.startsWith("-") -> {}
                        sub in setOf("run", "test", "build", "vet", "generate") && ('/' in w || w.startsWith(".") || w.startsWith("~")) -> out += runPath(w)
                    }
                    k++
                }
            }
        }
        return out
    }

    private fun segKind2(seg: Seg, words: List<String>, prog: String, first: String, ops: List<String>, cwd: String, ctx: Context, depth: Int): ActionKind {
        return when {
            prog == "twine" -> ActionKind.SEND
            prog in SHELL_BUILTINS_READ -> ActionKind.READ
            // `alias x='cmd'`: the value is the command `x` will run (code critic B1 R2 M2).
            prog == "alias" -> worst(listOf(ActionKind.READ) + ops.filter { '=' in it }.map { a -> a.substringAfter('=').takeIf { it.isNotBlank() }?.let { classifyCommand(it, cwd, ctx, depth + 1) } ?: ActionKind.READ })
            prog == "trap" -> ops.firstOrNull()?.takeIf { it.isNotBlank() && it != "-" }?.let { worst(listOf(ActionKind.READ, classifyCommand(it, cwd, ctx, depth + 1))) } ?: ActionKind.READ
            prog == "set" || prog == "shopt" -> ActionKind.READ // shell options (`set -euo pipefail`); `set -- …` is bound by the caller
            prog == "blender" || prog == "outlaw-blender" ->
                if (words.any { it == "-b" || it == "--background" } || prog == "outlaw-blender") ActionKind.RENDER else ActionKind.OTHER
            prog in INTERPRETERS -> interpreterKind(words, prog, cwd, ctx, depth)
            first.contains('/') && prog !in READ_PROGS && prog !in WRITE_PROGS && prog !in DELETE_PROGS -> {
                // ./run_tests.sh, scripts/build: a program of the project runs like a test or a build. /tmp is shared by every
                // project and agent in Linux: a script there is outside code (code critic B1 R3 M2), like the system's own
                // tools it is not (programTrusted already sent anything else outside to OTHER).
                if (where(norm(first, cwd), ctx) == Where.PROJECT) ActionKind.TEST_OR_BUILD else ActionKind.OTHER
            }
            prog == "patch" -> patchKind(seg, words, cwd, ctx)
            prog in DELETE_PROGS -> {
                val recursive = options(words).any { o -> o == "--recursive" || (!o.startsWith("--") && (o.contains('r') || o.contains('R'))) }
                val targets = ops.ifEmpty { listOf(".") }
                worst(targets.map { deleteWord(it, cwd, ctx, recursive) } +
                    if (targets.any { it == "*" || it == "." || it == "./" || it == "./*" } && recursive) listOf(ActionKind.DELETE_RECURSIVE) else emptyList())
            }
            prog == "find" -> findKind(words, cwd, ctx, depth)
            prog == "sed" -> sedKind(words, cwd, ctx, depth)
            prog in AWKS -> awkKind(words, cwd, ctx, depth)
            prog in READ_PROGS && readProgOutputs(words, prog) != null -> {
                // A reading program told to write a file (`sort -o F`, `uniq IN OUT`, `tree -o F`): judged as a write of F.
                val outsW = readProgOutputs(words, prog).orEmpty()
                worst(outsW.map { writeWord(it, cwd, ctx) } + readOps(ops.filter { it !in outsW }, cwd, ctx))
            }
            prog in JQS && words.drop(1).any { it == "-f" || it == "--from-file" || it.startsWith("--from-file=") || (Regex("^-[a-zA-Z]*f$").matches(it) && !it.startsWith("--")) } ->
                ActionKind.OTHER // code read from a file: opaque, like a script (code critic B1 R2 M1)
            prog in setOf("kill", "pkill", "killall") -> ActionKind.PROCESS_KILL
            prog in WRITE_PROGS -> writeProgKind(words, prog, cwd, ctx)
            // A recursive content search prints what it finds: no text secret may sit below the folders it reads.
            prog in setOf("rg", "ag", "ack") || (prog in setOf("grep", "egrep", "fgrep") &&
                (options(words).any { o -> o == "--recursive" || o == "--dereference-recursive" || o == "--directories=recurse" || (!o.startsWith("--") && (o.contains('r') || o.contains('R'))) } ||
                    words.zipWithNext().any { (x, y) -> (x == "-d" || x == "--directories") && y == "recurse" })) -> {
                // Only the folders and files after the pattern are read (code critic B1 R3 S6: the pattern is not a path);
                // a secret below them is judged by what this search can print ([SearchProbe]).
                val (probe, places) = commandProbe(prog, words)
                val dirs = places.ifEmpty { listOf(".") }
                worst(dirs.map { d ->
                    val abs = norm(d, cwd)
                    when {
                        credentialAnyWay(abs, ctx) -> ActionKind.SECRET_EXFIL
                        privateRead(abs, ctx) -> ActionKind.READ_PRIVATE
                        searchClean(abs, ctx, probe) -> ActionKind.READ
                        else -> ActionKind.READ_PRIVATE
                    }
                })
            }
            prog in READ_PROGS -> readOps(ops, cwd, ctx)
            else -> ActionKind.OTHER
        }
    }

    private val AWKS = setOf("awk", "gawk", "mawk", "nawk")
    private val JQS = setOf("jq", "gojq", "jaq")

    /**
     * awk (code critic B1 R2 M1/M2): `-f FILE` is a program read from a file (opaque); in the program, `print > "F"`
     * writes F, `print | "cmd"`, `"cmd" | getline` and `system("cmd")` run cmd; a non-literal target is opaque.
     */
    private fun awkKind(words: List<String>, cwd: String, ctx: Context, depth: Int): ActionKind {
        val kinds = ArrayList<ActionKind>()
        var program: String? = null
        val files = ArrayList<String>()
        var k = 1
        while (k < words.size) {
            val w = words[k]
            when {
                w == "-f" || w.startsWith("--file") || w == "-i" || w.startsWith("--include") || w == "-E" || w.startsWith("--exec") || w == "-l" || w.startsWith("--load") -> { kinds += ActionKind.OTHER; if ('=' !in w) k++ }
                w == "-v" || w == "-F" || w == "--assign" || w == "--field-separator" -> k++
                w.startsWith("-f") && w.length > 2 -> kinds += ActionKind.OTHER
                w.startsWith("-") && w != "-" -> {}
                program == null && kinds.isEmpty() -> program = w
                else -> files += w
            }
            k++
        }
        kinds += readOps(files.filterNot { '=' in it && !it.startsWith("/") && !it.startsWith(".") }, cwd, ctx)
        val p = program ?: return worst(kinds.ifEmpty { listOf(ActionKind.OTHER) })
        // Literal strings are the only targets read; anything else after a redirection is opaque.
        val str = """"((?:[^"\\]|\\.)*)""""
        Regex("""\b(?:print|printf)\b[^;}\n]*?(>>|>|\|)\s*(?:$str|(\S+))""").findAll(p).forEach { m ->
            val op = m.groupValues[1]; val lit = m.groupValues[2]; val other = m.groupValues[3]
            kinds += when {
                other.isNotEmpty() || (lit.isEmpty() && m.groups[2] == null) -> ActionKind.OTHER
                op == "|" -> worst(listOf(ActionKind.OTHER, classifyCommand(lit, cwd, ctx, depth + 1)))
                else -> writeWord(lit, cwd, ctx)
            }
        }
        Regex("""\bsystem\s*\(\s*(?:$str)?""").findAll(p).forEach { m ->
            kinds += ActionKind.OTHER
            m.groups[1]?.let { kinds += classifyCommand(it.value, cwd, ctx, depth + 1) }
        }
        Regex("""(?:$str)?\s*\|\s*getline""").findAll(p).forEach { m ->
            kinds += ActionKind.OTHER
            m.groups[1]?.let { kinds += classifyCommand(it.value, cwd, ctx, depth + 1) }
        }
        Regex("""getline\s*(?:[A-Za-z_][A-Za-z0-9_]*)?\s*<\s*(?:$str|(\S+))""").findAll(p).forEach { m ->
            kinds += if (m.groups[1] != null) readKind(listOf(m.groupValues[1]), cwd, ctx, search = false) else ActionKind.OTHER
        }
        return worst(kinds)
    }

    /**
     * GNU sed (code critic B1 R2 M1): the script's `e` command and `s///e` flag run shell code, `w`/`W` and `s///w` write a
     * file, `r`/`R` read one; `-f FILE` is code read from a file (opaque, like a script); `-i` writes its operands.
     */
    private fun sedKind(words: List<String>, cwd: String, ctx: Context, depth: Int): ActionKind {
        val scripts = ArrayList<String>(); val files = ArrayList<String>()
        var inPlace = false; var opaque = false; var sandbox = false
        var k = 1; var endOpts = false
        while (k < words.size) {
            val w = words[k]
            when {
                endOpts || !w.startsWith("-") || w == "-" -> files += w
                w == "--" -> endOpts = true
                w.startsWith("--expression=") -> scripts += w.substringAfter('=')
                w == "--expression" -> { words.getOrNull(k + 1)?.let { scripts += it }; k++ }
                w.startsWith("--file") -> opaque = true
                w.startsWith("--in-place") -> inPlace = true
                w == "--sandbox" -> sandbox = true
                w == "--line-length" -> k++
                w.startsWith("--") -> {}
                else -> {
                    var c = 1
                    while (c < w.length) {
                        when (w[c]) {
                            'e' -> { val rest = w.substring(c + 1); if (rest.isNotEmpty()) scripts += rest else { words.getOrNull(k + 1)?.let { scripts += it }; k++ }; c = w.length }
                            'f' -> { opaque = true; if (c == w.length - 1) k++; c = w.length }
                            'i' -> { inPlace = true; c = w.length }
                            'l' -> { if (c == w.length - 1) k++; c = w.length }
                            else -> c++
                        }
                    }
                }
            }
            k++
        }
        if (scripts.isEmpty() && !opaque && files.isNotEmpty()) scripts += files.removeAt(0)
        val kinds = ArrayList<ActionKind>()
        if (opaque) kinds += ActionKind.OTHER
        for (s in scripts) {
            val acts = sedActions(s)
            if (acts == null) { kinds += ActionKind.OTHER; continue }
            if (sandbox) continue
            for ((cmd, arg) in acts) when (cmd) {
                'e' -> { kinds += ActionKind.OTHER; if (arg.isNotBlank()) kinds += classifyCommand(arg, cwd, ctx, depth + 1) }
                'w' -> kinds += if (arg.isBlank()) ActionKind.OTHER else writeWord(arg, cwd, ctx)
                'r' -> kinds += readKind(listOf(arg), cwd, ctx, search = false)
            }
        }
        kinds += if (inPlace) files.map { writeWord(it, cwd, ctx) }.ifEmpty { listOf(ActionKind.OTHER) } else listOf(readOps(files, cwd, ctx))
        return worst(kinds)
    }

    /** The `e`/`w`/`r` actions of a sed script, with their argument (a command or a file); null = not parsed (asks). */
    private fun sedActions(s: String): List<Pair<Char, String>>? {
        val out = ArrayList<Pair<Char, String>>()
        var i = 0
        fun skipDelim(d: Char): Boolean { // after the opening delimiter: to the closing one, `\` escapes
            while (i < s.length) { if (s[i] == '\\') i += 2 else if (s[i] == d) { i++; return true } else if (s[i] == '\n') return false else i++ }
            return false
        }
        fun restOfLine(): String { val e = s.indexOf('\n', i).let { if (it < 0) s.length else it }; val r = s.substring(i, e); i = e; return r.trim() }
        fun address(): Boolean {
            when {
                i < s.length && (s[i].isDigit() || s[i] == '$') -> { i++; while (i < s.length && (s[i].isDigit() || s[i] == '~')) i++ }
                i < s.length && s[i] == '/' -> { i++; if (!skipDelim('/')) return false; while (i < s.length && s[i] in "IM") i++ }
                i + 1 < s.length && s[i] == '\\' -> { val d = s[i + 1]; i += 2; if (!skipDelim(d)) return false; while (i < s.length && s[i] in "IM") i++ }
            }
            return true
        }
        while (i < s.length) {
            while (i < s.length && (s[i].isWhitespace() || s[i] == ';')) i++
            if (i >= s.length) break
            if (!address()) return null
            if (i < s.length && s[i] == ',') { i++; if (i < s.length && (s[i] == '+' || s[i] == '~')) i++; if (!address()) return null }
            while (i < s.length && (s[i] == ' ' || s[i] == '!')) i++
            if (i >= s.length) break
            val c = s[i]; i++
            when (c) {
                '{', '}', '=', 'd', 'D', 'g', 'G', 'h', 'H', 'x', 'n', 'N', 'p', 'P', 'l', 'z', 'F' -> {}
                'q', 'Q', 'L' -> while (i < s.length && (s[i].isDigit() || s[i] == ' ')) i++
                ':', 'b', 't', 'T' -> while (i < s.length && s[i] != ';' && s[i] != '\n') i++
                'a', 'i', 'c' -> restOfLine()
                'e' -> out += 'e' to restOfLine()
                'w', 'W' -> out += 'w' to restOfLine()
                'r', 'R' -> out += 'r' to restOfLine()
                'v' -> while (i < s.length && s[i] != ';' && s[i] != '\n') i++
                's' -> {
                    if (i >= s.length) return null
                    val d = s[i]; i++
                    if (!skipDelim(d) || !skipDelim(d)) return null
                    while (i < s.length && s[i] !in ";\n}") {
                        when (s[i]) {
                            'e' -> { out += 'e' to ""; i++ }
                            'w' -> { i++; out += 'w' to restOfLine() }
                            else -> i++
                        }
                    }
                }
                'y' -> { if (i >= s.length) return null; val d = s[i]; i++; if (!skipDelim(d) || !skipDelim(d)) return null }
                '#' -> restOfLine()
                else -> return null
            }
        }
        return out
    }

    private fun readOps(ops: List<String>, cwd: String, ctx: Context): ActionKind =
        worst(ops.map { w ->
            val abs = norm(w, cwd)
            if (privateRead(abs, ctx)) ActionKind.READ_PRIVATE else ActionKind.READ
        }.ifEmpty { listOf(ActionKind.READ) })

    /** The files a program of [READ_PROGS] writes when told to (code critic B1 R2 M2), or null when it writes none. */
    private fun readProgOutputs(words: List<String>, prog: String): List<String>? {
        val names = when (prog) {
            "sort" -> setOf("-o", "--output")
            "tree" -> setOf("-o")
            "less" -> setOf("-o", "-O", "--log-file", "--LOG-FILE")
            "iconv" -> setOf("-o", "--output")
            else -> emptySet()
        }
        val out = ArrayList<String>()
        var k = 1
        while (k < words.size) {
            val w = words[k]
            when {
                w in names -> { words.getOrNull(k + 1)?.let { out += it }; k++ }
                w.startsWith("--") && '=' in w && w.substringBefore('=') in names -> out += w.substringAfter('=')
                !w.startsWith("--") && w.length > 2 && w.take(2) in names -> out += w.drop(2)
            }
            k++
        }
        // `uniq IN OUT`, `xxd IN OUT`: a second file operand is the output.
        if (prog == "uniq" || prog == "xxd") operands(words).let { o -> if (o.size >= 2) out += o[1] }
        return out.ifEmpty { null }
    }

    private fun findKind(words: List<String>, cwd: String, ctx: Context, depth: Int): ActionKind {
        val starts = words.drop(1).takeWhile { !it.startsWith("-") && it != "(" && it != "!" }.ifEmpty { listOf(".") }
        val read = readOps(starts, cwd, ctx)
        return when {
            words.any { it == "-delete" } -> worst(listOf(read) + starts.map { deleteWord(it, cwd, ctx, recursive = true) })
            words.any { it in setOf("-exec", "-execdir", "-ok", "-okdir") } -> {
                val at = words.indexOfFirst { it in setOf("-exec", "-execdir", "-ok", "-okdir") }
                val inner = words.drop(at + 1).takeWhile { it != ";" && it != "+" }.filter { it != "{}" }
                if (inner.isEmpty()) ActionKind.OTHER
                else worst(listOf(read, segKind(Seg(inner, emptyList(), emptyList(), false), inner, false, cwd, ctx, depth + 1)))
            }
            // `-fprint F`, `-fprint0 F`, `-fprintf F FMT`, `-fls F` write F (code critic B1 R2 M2).
            words.any { it.startsWith("-fprint") || it == "-fls" } -> worst(listOf(read) + words.withIndex()
                .filter { (_, w) -> w.startsWith("-fprint") || w == "-fls" }.map { (n, _) -> words.getOrNull(n + 1)?.let { writeWord(it, cwd, ctx) } ?: ActionKind.OTHER })
            else -> read
        }
    }

    /**
     * Code critic B1 R3 N2: `patch -p1 < fix.patch` writes the files its `+++` lines name, like `git apply` and the
     * apply_patch tool. A patch file in the project is read (with the resolver) and each target judged where it lands;
     * a patch the classifier cannot read keeps the old answer (the project root: asks).
     */
    private fun patchKind(seg: Seg, words: List<String>, cwd: String, ctx: Context): ActionKind {
        var strip = -1; var dir = "."; var input: String? = null
        var k = 1
        val loose = ArrayList<String>()
        while (k < words.size) {
            val w = words[k]
            when {
                w == "-p" -> { strip = words.getOrNull(k + 1)?.toIntOrNull() ?: -1; k++ }
                w.startsWith("-p") && w.drop(2).toIntOrNull() != null -> strip = w.drop(2).toInt()
                w.startsWith("--strip=") -> strip = w.substringAfter('=').toIntOrNull() ?: -1
                w == "-i" || w == "--input" -> { input = words.getOrNull(k + 1); k++ }
                w.startsWith("--input=") -> input = w.substringAfter('=')
                w == "-d" || w == "--directory" -> { dir = words.getOrNull(k + 1) ?: "."; k++ }
                w.startsWith("--directory=") -> dir = w.substringAfter('=')
                w in setOf("-o", "--output", "-B", "--prefix", "-r", "--reject-file", "-D", "--ifdef", "-z", "--suffix", "-Y", "--basename-prefix") -> return writeProgKind(words, "patch", cwd, ctx)
                w.startsWith("-") -> {}
                else -> loose += w
            }
            k++
        }
        if (loose.isNotEmpty()) return writeProgKind(words, "patch", cwd, ctx) // an explicit target file: judged by the old rule
        val file = input ?: seg.ins.lastOrNull() ?: return writeProgKind(words, "patch", cwd, ctx)
        val abs = norm(file, cwd)
        if (where(abs, ctx) != Where.PROJECT || credentialAnyWay(abs, ctx)) return writeProgKind(words, "patch", cwd, ctx)
        val text = runCatching { ctx.resolve?.invoke(abs)?.takeIf { it.isFile && it.length() < 2_000_000 }?.readText() }.getOrNull()
            ?: return writeProgKind(words, "patch", cwd, ctx)
        val targets = Regex("""^(?:\+\+\+|---) ([^\t\n]+)""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1].trim() }
            .filter { it != "/dev/null" && it.isNotEmpty() }.toList()
        if (targets.isEmpty()) return writeProgKind(words, "patch", cwd, ctx)
        val base = norm(dir, cwd)
        // With -pN the first N parts go; without it, patch may keep the whole path: both readings are judged.
        val kinds = targets.flatMap { t ->
            val parts = t.split('/').filter { it.isNotEmpty() }
            val readings = if (strip >= 0) listOf(parts.drop(strip).joinToString("/")) else listOf(t, parts.lastOrNull() ?: t)
            readings.map { r -> if (r.isBlank() || t.startsWith("/") && strip < 0) ActionKind.OTHER else writeWord(r, base, ctx) }
        }
        return worst(kinds)
    }

    private fun writeProgKind(words: List<String>, prog: String, cwd: String, ctx: Context): ActionKind {
        val ops = operands(words)
        val opts = options(words)
        fun optValue(vararg names: String): String? {
            for ((i, w) in words.withIndex()) {
                for (n in names) {
                    if (w == n) return words.getOrNull(i + 1)
                    if (n.startsWith("--") && w.startsWith("$n=")) return w.substringAfter('=')
                }
            }
            return null
        }
        val writes = ArrayList<String>(); val reads = ArrayList<String>()
        when (prog) {
            "cp", "mv", "ln", "install", "rsync" -> {
                val t = optValue("-t", "--target-directory")
                if (t != null) { writes += t; reads += ops.filter { it != t } }
                else if (ops.size >= 2) { writes += ops.last(); reads += ops.dropLast(1) }
                else ops.forEach { writes += it }
                if (prog == "mv") reads.forEach { writes += it } // a move deletes its source
            }
            "dd" -> words.drop(1).forEach { w -> if (w.startsWith("of=")) writes += w.removePrefix("of=") else if (w.startsWith("if=")) reads += w.removePrefix("if=") }
            "tar" -> {
                val extract = opts.any { o -> o.startsWith("--extract") || o == "--get" || (!o.startsWith("--") && 'x' in o) } ||
                    ops.firstOrNull()?.let { it.all { ch -> ch.isLetter() } && 'x' in it } == true
                val dir = optValue("-C", "--directory") ?: "."
                // `-f A`, `-cf A`, `-cfA`, `--file=A`, or the old `tar cf A …` (code critic B1 R2 M2).
                val oldStyle = ops.firstOrNull()?.takeIf { o -> o.all { it.isLetter() } && 'f' in o && words.getOrNull(1) == o }
                val archive = optValue("-f", "--file")
                    ?: words.withIndex().firstOrNull { (_, o) -> o.startsWith("-") && !o.startsWith("--") && 'f' in o }?.let { (n, o) ->
                        val rest = o.substringAfter('f'); if (rest.isNotEmpty()) rest else words.getOrNull(n + 1)
                    }
                    ?: oldStyle?.let { ops.getOrNull(1) }
                val modes = opts.filter { !it.startsWith("--") }.joinToString("") + (oldStyle ?: "")
                val create = modes.any { it in "cruA" } || opts.any { it in setOf("--create", "--append", "--update", "--delete", "--concatenate", "--catenate") }
                val files = ops.drop(if (oldStyle != null) 1 else 0).filter { it != archive }
                when {
                    extract -> { writes += dir; archive?.let { reads += it } }
                    create -> { archive?.let { if (it != "-") writes += it }; reads += files }
                    else -> { archive?.let { reads += it } } // -t: a listing
                }
            }
            "unzip" -> { writes += optValue("-d") ?: "."; reads += ops.take(1) }
            "zip", "7z" -> { if (ops.isNotEmpty()) { writes += ops.first(); reads += ops.drop(1) } }
            "patch" -> { writes += optValue("-d", "--directory") ?: "."; ops.forEach { writes += it } }
            else -> ops.forEach { writes += it } // mkdir touch truncate chmod chown chgrp tee gzip gunzip xz bzip2
        }
        val kinds = writes.map { writeWord(it, cwd, ctx) } + reads.map { w ->
            val abs = norm(w, cwd)
            if (privateRead(abs, ctx)) ActionKind.READ_PRIVATE else ActionKind.READ
        }
        return worst(kinds.ifEmpty { listOf(ActionKind.EDIT_IN_PROJECT) })
    }

    private fun interpreterKind(words: List<String>, prog: String, cwd: String, ctx: Context, depth: Int): ActionKind {
        val args = words.drop(1)
        val shell = prog in setOf("bash", "sh", "zsh", "dash", "ksh", "fish")
        // The interpreter of the project's venv (`.venv/bin/python`) installs into the project; the system's one does not.
        val venv = '/' in words.first() || venvActive.get() == true
        var i = 0
        // Code critic B1 R5 M1: every code option is judged (perl and ruby take several `-e`), and once the options end, every
        // remaining word is a file the program reads — or writes, with perl/ruby `-i` in any spelling (`-pi`, `-i.bak`,
        // `-0777 -i`) — judged like `cat` / `sed -i` (PROTECTED_FILE, WRITE_OUTSIDE_PROJECT, READ_PRIVATE, SECRET apply).
        val codeKinds = ArrayList<ActionKind>()
        var inPlace = false
        fun operandsKind(words: List<String>): List<ActionKind> =
            if (inPlace) words.map { writeWord(it, cwd, ctx) } else listOf(readKind(words, cwd, ctx, search = false))
        while (i < args.size) {
            val a = args[i]
            // Code critic B1 R4 M1: a non-shell interpreter's short options are read letter by letter, per interpreter: a code
            // letter (python c, perl e/E, node e/p, ruby e, php r) sends its value to the inline-code check wherever it sits in
            // a cluster (`-Bc`, `-le`, `-ne`, `-pe`, `-we`); a valued letter consumes its value (`-X dev`, `-W ignore`); one that
            // loads outside code (`-r`, `-M`, `-I`, node --require/--import/--loader) and any letter we do not know ask.
            if (!shell && a.startsWith("-") && a != "-" && a != "--" && !(a.startsWith("-m") && prog.startsWith("py"))) {
                when (val o = interpreterOption(prog, a, args.getOrNull(i + 1))) {
                    is InterpOpt.Code -> { codeKinds += inlineCodeKind(o.code, cwd, ctx); i += if (o.usesNext) 2 else 1; continue }
                    InterpOpt.Outside -> return ActionKind.OTHER
                    InterpOpt.Network -> return ActionKind.NETWORK
                    InterpOpt.TakesNext -> { i += 2; continue }
                    is InterpOpt.Load -> {
                        // Code critic B1 R5 M3: a module NAME (`-rjson`, `-Mstrict`, `--import tsx`) loads from the interpreter's
                        // own library path, like an `import` in a project script; a module PATH (`-Ilib`, `-r ./setup.js`,
                        // `-I/tmp/x`) is judged where it points: the project stays quiet, anything else asks.
                        val v = o.value ?: return ActionKind.OTHER
                        if (o.isPath(v) && where(norm(v, cwd), ctx) != Where.PROJECT) return ActionKind.OTHER
                        i += if (o.usesNext) 2 else 1; continue
                    }
                    is InterpOpt.Flag -> { if (o.inPlace) inPlace = true; i++; continue }
                }
            }
            if (!shell && codeKinds.isNotEmpty()) {
                // The program came from -e: what is left are its input files (or arguments), all judged.
                val rest = args.drop(if (a == "--") i + 1 else i)
                return worst(codeKinds + operandsKind(rest))
            }
            when {
                shell && a == "-c" -> return args.getOrNull(i + 1)?.let { classifyCommand(it, cwd, ctx, depth + 1) } ?: ActionKind.OTHER
                shell && Regex("^-[a-z]*c[a-z]*$").matches(a) -> return args.getOrNull(i + 1)?.let { classifyCommand(it, cwd, ctx, depth + 1) } ?: ActionKind.OTHER
                a == "--" -> { i++; val script = args.getOrNull(i) ?: return ActionKind.OTHER
                    return if (where(norm(script, cwd), ctx) == Where.PROJECT) ActionKind.TEST_OR_BUILD else ActionKind.OTHER }
                a == "-m" || (!shell && a.startsWith("-m") && a.length > 2 && prog.startsWith("py")) -> {
                    val attached = a.length > 2 && a != "-m"
                    val mod = (if (attached) a.drop(2) else args.getOrNull(i + 1)) ?: return ActionKind.OTHER
                    val rest = args.drop(if (attached) i + 1 else i + 2)
                    return when {
                        mod == "pip" || mod == "ensurepip" -> when (rest.firstOrNull()) {
                            "install", "uninstall" -> if (venv && rest.none { it == "--user" || it == "--break-system-packages" })
                                worst(listOf(ActionKind.INSTALL_IN_PROOT) + rest.drop(1).map { installSpecKind(it, cwd, ctx) }) else ActionKind.SYSTEM_PACKAGE
                            "download" -> ActionKind.NETWORK
                            "list", "show", "freeze", "check" -> ActionKind.READ
                            else -> ActionKind.OTHER
                        }
                        mod == "twine" -> ActionKind.SEND
                        // A listening server is reachable from the network (code critic B1 R3 M3 (f)).
                        mod in setOf("http.server", "SimpleHTTPServer", "CGIHTTPServer", "smtpd", "ftplib", "xmlrpc.server") -> ActionKind.NETWORK
                        // Code critic B1 R6 S2: debugpy --listen on a host other than the loopback opens the debugger to the network.
                        mod == "debugpy" && rest.withIndex().any { (n, w) ->
                            (w == "--listen" && rest.getOrNull(n + 1)?.let(::listenHostOpen) == true) ||
                                (w.startsWith("--listen=") && listenHostOpen(w.substringAfter('=')))
                        } -> ActionKind.NETWORK
                        mod == "venv" || mod == "virtualenv" -> rest.lastOrNull { !it.startsWith("-") }?.let { writeWord(it, cwd, ctx) } ?: ActionKind.OTHER
                        cwd == UNKNOWN_CWD || where(cwd, ctx) != Where.PROJECT -> ActionKind.OTHER
                        // M3: a test runner loads the config of the folders it is given (conftest.py in /tmp/x runs).
                        mod in TEST_RUNNERS && runnerPathsOutside(rest, cwd, ctx) -> ActionKind.OTHER
                        else -> worst(listOf(ActionKind.TEST_OR_BUILD) + codeOptionKinds(mod, listOf(mod) + rest, cwd, ctx))
                    }
                }
                a.startsWith("-") -> { i++; continue }
                // A script of the project runs like a test or a build; /tmp, another project or the home are outside code.
                // With perl/ruby -i, the files after the script are written in place (R5 M1).
                else -> {
                    val script = if (where(norm(a, cwd), ctx) == Where.PROJECT) ActionKind.TEST_OR_BUILD else ActionKind.OTHER
                    return if (!shell && inPlace) worst(listOf(script) + operandsKind(args.drop(i + 1))) else script
                }
            }
        }
        if (!shell && codeKinds.isNotEmpty()) return worst(codeKinds)
        // `node --test` with no file runs the project's own test files (R5 M3).
        if ((prog == "node" || prog == "nodejs") && args.any { it == "--test" } && cwd != UNKNOWN_CWD && where(cwd, ctx) == Where.PROJECT) return ActionKind.TEST_OR_BUILD
        return ActionKind.OTHER // a REPL / stdin script
    }

    private sealed interface InterpOpt {
        /** Inline code; [usesNext] when the code is the next word. */
        class Code(val code: String?, val usesNext: Boolean) : InterpOpt
        /** `-I`/`-r`/`-M`/`--require`/`--import`/`--loader`: a module name or a module path, judged by the caller. */
        class Load(val value: String?, val usesNext: Boolean) : InterpOpt {
            fun isPath(v: String) = v.startsWith(".") || v.startsWith("/") || v.startsWith("~") || ".." in v ||
                ('/' in v && v.substringBefore('/').let { it.isEmpty() || it.startsWith(".") })
        }
        data object Outside : InterpOpt
        /** A listener reachable from the network (an inspector on 0.0.0.0). */
        data object Network : InterpOpt
        data object TakesNext : InterpOpt
        class Flag(val inPlace: Boolean = false) : InterpOpt
    }

    private val PLAIN_FLAG = InterpOpt.Flag()

    /** One option word of a non-shell interpreter (code critic B1 R4 M1, R5 M1/M3): what it does to the words after it. */
    private fun interpreterOption(prog: String, a: String, next: String?): InterpOpt {
        val fam = when {
            prog.startsWith("python") || prog.startsWith("pypy") -> "py"
            prog == "node" || prog == "nodejs" -> "node"
            else -> prog
        }
        if (a.startsWith("--")) {
            val name = a.substringBefore('=')
            val inline = if ('=' in a) a.substringAfter('=') else null
            return when {
                fam == "node" && name in setOf("--eval", "--print") -> InterpOpt.Code(inline ?: next, usesNext = inline == null)
                // Code critic B1 R6 M1: node's --test-reporter imports its value (a module name or path) like --import.
                name in setOf("--require", "--import", "--loader", "--experimental-loader") || (fam == "node" && name == "--test-reporter") ->
                    InterpOpt.Load(inline ?: next, usesNext = inline == null)
                name in setOf("--env-file", "--include", "--init-file", "--rcfile") -> InterpOpt.Outside
                // Code critic B1 R6 S2: an inspector bound to a host other than the loopback lets the network run code here.
                fam == "node" && name in setOf("--inspect", "--inspect-brk", "--inspect-wait", "--inspect-port") && inline != null && listenHostOpen(inline) ->
                    InterpOpt.Network
                // Code critic B1 R6 M1: any other `--name=value` whose value is a path is judged where it points
                // (`--test-reporter-destination=/tmp/x`, `--cpu-prof-dir=/tmp`): outside the project asks.
                inline != null && InterpOpt.Load(inline, false).isPath(inline) -> InterpOpt.Load(inline, usesNext = false)
                // R5 M3: any other long option is a switch (`node --test`, `--watch`, `--inspect`, `--experimental-vm-modules`).
                // If it really took the next word, that word is still judged as a path by the script rule below.
                else -> PLAIN_FLAG
            }
        }
        // Per interpreter: letters that take code, letters that take a value (attached or next), letters that load a module
        // (name or path), letters that take the rest of the word (perl/ruby -i[ext], -F), plain flags. Any other letter asks.
        val (code, value, load, flags) = when (fam) {
            "py" -> listOf("c", "XWQ", "", "bBdEhiIOPqsSuvVxR")
            "perl" -> listOf("eE", "", "MmI", "nplaswWtTcuUvhSXCf0")
            "node" -> listOf("ep", "", "r", "cvhi")
            "ruby" -> listOf("e", "EC", "rI", "wvdlnpacsSWyhU0K")
            "php" -> listOf("r", "", "", "nqhvial")
            else -> listOf("ce", "", "", "")
        }
        val outside = when (fam) { "perl" -> "dD"; "ruby" -> "x"; "php" -> "dcfz"; else -> "" }
        var j = 1
        while (j < a.length) {
            val ch = a[j]
            val rest = a.substring(j + 1)
            when {
                // node -pe / perl -ne: a code letter followed only by more option letters is still a cluster.
                ch in code && rest.isNotEmpty() && rest.all { it in code || it in flags } -> j++
                ch in code -> return InterpOpt.Code(rest.ifEmpty { next }, usesNext = rest.isEmpty())
                ch in outside -> return InterpOpt.Outside
                ch in load -> return InterpOpt.Load(rest.ifEmpty { next }, usesNext = rest.isEmpty())
                ch in value -> return if (rest.isEmpty()) InterpOpt.TakesNext else PLAIN_FLAG
                // perl -l / -0 take optional octal digits (`-l0`, `-0777`), then the cluster goes on (`-lne`).
                fam == "perl" && ch in "l0" -> { j++; while (j < a.length && a[j].isDigit()) j++ }
                // perl/ruby -i[ext] and -F<pattern> take the rest of the word as their own value.
                (fam == "perl" || fam == "ruby") && ch == 'i' -> return InterpOpt.Flag(inPlace = true)
                (fam == "perl" || fam == "ruby") && ch == 'F' -> return PLAIN_FLAG
                ch in flags -> j++
                else -> return InterpOpt.Outside
            }
        }
        return PLAIN_FLAG
    }

    private val TEST_RUNNERS = setOf("pytest", "py.test", "unittest", "jest", "vitest", "mocha", "nose2", "tox", "nox", "prove")

    /** A test runner's folders and files, read for their config (conftest.py, jest.config): outside the project → true. */
    private fun runnerPathsOutside(args: List<String>, cwd: String, ctx: Context): Boolean =
        // R5 M2: the value of an attached `--require=`, `--setupFiles=`, `--rootdir=`, `--config=`, `-c=` is a path too.
        args.mapNotNull { a -> if (a.startsWith("-") && '=' in a) a.substringAfter('=') else if (a.startsWith("-")) null else a }
            .filter { "::" !in it && !it.startsWith("no:") }.any { arg ->
            val p = arg.substringBefore("::")
            ('/' in p || p.startsWith(".") || p.startsWith("~")) && where(norm(p, cwd), ctx) != Where.PROJECT
        }

    /**
     * R4 brief (in-project and reversible should not ask): `python3 -c "print(1+1)"` is the same as writing a script in the
     * project and running it, which Auto already lets through. One-liners that name nothing outside the project run quietly;
     * a path outside it (absolute, `~`, `..`), a URL, the network, a process, or dynamic code makes it ask. A best-effort read
     * of the words, like every interpreter call: Libre and the hard-deny scan (already run on the code) are unchanged.
     */
    private fun inlineCodeKind(code: String?, cwd: String, ctx: Context): ActionKind {
        if (code == null || code.length > 2_000) return ActionKind.OTHER
        val strings = Regex("""(['"])((?:\\.|(?!\1).)*)\1""").findAll(code).map { it.groupValues[2] }.toList()
        if (strings.any { s -> s.startsWith("/") || s.startsWith("~") || ".." in s || "://" in s || s.startsWith("\\") }) return ActionKind.OTHER
        // Code critic B1 R4 M2: every literal is judged as a path too — `open('.env')` reads a secret like `cat .env` (refused).
        if (strings.any { str -> str.isNotBlank() && str.length < 300 && str.none { it.isWhitespace() } && SecretPaths.isSecret(norm(str, cwd)) }) return ActionKind.OTHER
        if (INLINE_REACH.containsMatchIn(code)) return ActionKind.OTHER
        if (INLINE_CWD.containsMatchIn(code) && INLINE_CLIMB.containsMatchIn(code)) return ActionKind.OTHER
        return if (cwd != UNKNOWN_CWD && where(cwd, ctx) == Where.PROJECT) ActionKind.TEST_OR_BUILD else ActionKind.OTHER
    }

    // Code critic B1 R5 S1: names match as whole words (« homework », « parentheses », « fetching », « compileall » are
    // harmless), and the process runners count without their `os.` prefix too (`from os import popen as p`). Still a
    // heuristic of the same power as « write a script in the project and run it », which Auto already allows.
    private val INLINE_REACH = Regex(
        """\b(?:socket|urllib\w*|https?|requests|httpx|aiohttp|ftplib|smtplib|telnetlib|ssl|subprocess|shutil|pty|ctypes|importlib|__import__|exec(?:file|[lv]\w*|Sync|File\w*)?|eval|compile|getattr|setattr|globals|locals|home|expanduser|homedir|pardir|parents?|__dir__|__FILE__|ENV|Socket|LWP|URI|Open3|child_process|fetch|XMLHttpRequest|WebSocket|Deno|system|popen\w*|spawn\w*|unlink|rmtree|environ|getenv|putenv|fork|symlink)\b""" +
            """|\bos\s*\.\s*(?:system|popen|exec\w*|spawn\w*|fork|kill|remove|unlink|rmdir|chdir|environ|getenv|putenv|walk|listdir|scandir|symlink|link|rename|replace|makedirs|mkdir)\b""" +
            """|\bopen\s*\(\s*[^'"\s)]|\bFile\s*\.\s*(?:read|write|open|delete|unlink|rename|join)|\bIO\s*\.\s*(?:read|write|popen|sysopen)|\bPath\s*\((?!\s*\)|\s*(?:[fFrR]?(['"])[^'"\\{]*\1\s*,\s*)*[fFrR]?(['"])[^'"\\{]*\2\s*\))|\.\s*(?:anchor|root|drive)\b|(['"])\.\3\s*\*\s*2\b|\b2\s*\*\s*(['"])\.\4|(['"])\.\5\s*\+\s*(['"])\.\6""" +
            """|HTTP::|Net::|IO::|open-uri|\bKernel\s*\.\s*(?:system|spawn|exec)|\brequire\s*\(\s*[^'"\s)]|\brequire\s*\(\s*['"](?:child_process|net|http|https|dgram|tls|dns|cluster|worker_threads|vm|fs|path)['"]""" +
            """|\bprocess\s*\.\s*(?:env|binding|dlopen|kill|chdir)|\bBun\s*\.|\bimport\s*\(|`""",
    )

    // Finish lane: printing where you stand (`os.getcwd()`, `process.cwd()`, `Dir.pwd`) and a Path of project literals
    // (`Path('src')`, `Path()`) are ordinary in-project reads. The current folder only asks when the code also cuts or walks
    // a path from it (dirname, a slice, split, join, a listing…), since that is how a one-liner climbs out of the project.
    // Code critic B1 R6 S1: an absolute form of « here » is a cwd source too (`Path('.').absolute()`, `abspath('.')`,
    // `File.expand_path('.')`, `path.resolve()`, `Pathname.pwd`), not only getcwd/cwd/pwd. R7 NIT 1: Ruby's `Dir.getwd` too.
    private val INLINE_CWD = Regex("""\b(?:getcwd|getwd|cwd|pwd|abspath|realpath|expand_path|absolute|resolve)\b""")
    // R6 S1: with_name/with_stem/with_suffix, removeprefix/removesuffix, Ruby sub/gsub/tr, parts and relative_to cut a path
    // too. R6 NIT 1: basename, strip and `sep=` do not climb, and only a slice (`[:-5]`, `[-1:]`) cuts, not any `[`.
    // R7 S1: `strip`/`rstrip`/`lstrip` WITH an argument cut characters off the ends (`getcwd().rstrip('demo')` is the parent
    // folder, like removesuffix), so they climb; the bare `strip()` only trims whitespace and stays quiet.
    private val INLINE_CLIMB = Regex(
        """\b(?:dirname|relpath|normpath|join\w*|r?split\w*|partition|rpartition|replace\w*|r?find|r?index|slice|substr\w*|chdir|glob\w*|walk|listdir|readdir\w*|opendir|iterdir|scandir|parents?|anchor|root|drive|with_\w+|remove(?:prefix|suffix)|g?sub!?|tr|parts|relative_to|joinpath)\b|\[\s*-?\d*\s*:|\b[lr]?strip\s*\(\s*[^)\s]""",
    )

    /** A git config value that may run as a command (`core.pager`, `alias.x=!cmd`, `core.sshCommand` …): judged as one. */
    private fun configValueKind(value: String, cwd: String, ctx: Context, depth: Int): ActionKind {
        val v = value.trim().removePrefix("!").trim()
        return if (v.isEmpty()) ActionKind.OTHER else worst(listOf(ActionKind.OTHER, classifyCommand(v, cwd, ctx, depth + 1)))
    }

    private fun gitKind(words: List<String>, cwd: String, ctx: Context, depth: Int): ActionKind {
        var i = 1
        var dir = cwd
        val elsewhere = ArrayList<ActionKind>()
        fun place(p: String) = pathWord(p, cwd, ctx) { abs ->
            when (where(abs, ctx)) {
                Where.HOST -> ActionKind.WRITE_OUTSIDE_SANDBOX
                Where.PROOT -> ActionKind.WRITE_OUTSIDE_PROJECT
                else -> ActionKind.GIT_READ
            }
        }
        while (i < words.size && words[i].startsWith("-")) {
            val w = words[i]
            if (w == "-C") { words.getOrNull(i + 1)?.let { elsewhere += place(it); dir = moveCwd(it, cwd) }; i += 2; continue }
            // a config override can run code (core.pager, alias…), and so can another exec path. Each `-c k=v` value is
            // also judged as the command it may become (code critic B1 R2 M2), so Libre refuses one that shows a forbidden act.
            if (w == "-c") {
                val values = words.withIndex().filter { (n, x) -> x == "-c" && n < i + 40 }.mapNotNull { (n, _) -> words.getOrNull(n + 1)?.substringAfter('=', "") }
                return worst(listOf(ActionKind.OTHER) + values.map { configValueKind(it, cwd, ctx, depth) })
            }
            if (w.startsWith("--config-env") || w.startsWith("--exec-path")) return ActionKind.OTHER
            // M1: another work tree or git dir is where checkout/add write.
            if (w == "--work-tree" || w == "--git-dir") { words.getOrNull(i + 1)?.let { elsewhere += place(it) }; i += 2; continue }
            if (w.startsWith("--work-tree=") || w.startsWith("--git-dir=")) { elsewhere += place(w.substringAfter('=')); i++; continue }
            i++
        }
        if (elsewhere.any { it.risk == ActionRisk.FORBIDDEN }) return ActionKind.WRITE_OUTSIDE_SANDBOX
        val sub = words.getOrNull(i) ?: return ActionKind.GIT_READ
        val rest = words.drop(i + 1)
        val local = if (dir == UNKNOWN_CWD) ActionKind.OTHER else when (where(dir, ctx)) {
            Where.PROJECT, Where.TEMP -> worst(listOf(ActionKind.GIT_LOCAL) + elsewhere.filter { it != ActionKind.GIT_READ })
            Where.HOST -> ActionKind.WRITE_OUTSIDE_SANDBOX
            Where.PROOT -> ActionKind.WRITE_OUTSIDE_PROJECT
        }
        return when (sub) {
            "status", "diff", "log", "show", "blame", "rev-parse", "ls-files", "ls-tree", "grep", "describe", "shortlog", "reflog",
            "cat-file", "whatchanged", "rev-list", "name-rev", "merge-base", "count-objects", "check-ignore", "version", "help" ->
                if (rest.any { it.startsWith("--output") || it == "--ext-diff" || it == "--no-index" || it.startsWith("--textconv") }) ActionKind.OTHER else ActionKind.GIT_READ
            "push" -> ActionKind.GIT_PUSH
            "clean" -> ActionKind.DELETE_RECURSIVE
            "reset" -> if (rest.any { it == "--hard" || it == "--merge" || it == "--keep" }) ActionKind.GIT_DESTRUCTIVE else local
            "checkout", "restore" -> if (rest.any { it == "." || it == "--" && rest.lastOrNull() == "." } || rest.any { it == "-f" || it == "--force" }) ActionKind.GIT_DESTRUCTIVE else local
            "branch" -> when {
                rest.any { it == "-D" || it == "--delete" && rest.contains("--force") } -> ActionKind.GIT_DESTRUCTIVE
                rest.isEmpty() || rest.all { it.startsWith("-") && it in setOf("-a", "-r", "-v", "-vv", "--list", "-l", "--show-current", "--all") } -> ActionKind.GIT_READ
                else -> local
            }
            "stash" -> if (rest.firstOrNull() in setOf("drop", "clear")) ActionKind.GIT_DESTRUCTIVE else if (rest.firstOrNull() in setOf("list", "show")) ActionKind.GIT_READ else local
            "tag" -> if (rest.isEmpty() || rest.all { it == "-l" || it == "--list" }) ActionKind.GIT_READ else local
            "remote" -> if (rest.isEmpty() || rest.all { it == "-v" } || rest.firstOrNull() == "show") ActionKind.GIT_READ else ActionKind.OTHER
            "config" -> if (rest.any { it in setOf("--get", "--list", "-l", "--get-all", "--get-regexp") }) ActionKind.GIT_READ else ActionKind.OTHER
            "clone" -> {
                val ops = rest.filterNot { it.startsWith("-") }
                val target = if (ops.size >= 2) norm(ops[1], dir) else dir
                val location = when (where(target, ctx)) {
                    Where.PROJECT, Where.TEMP -> ActionKind.GIT_LOCAL
                    Where.HOST -> ActionKind.WRITE_OUTSIDE_SANDBOX
                    Where.PROOT -> ActionKind.WRITE_OUTSIDE_PROJECT
                }
                worst(listOf(ActionKind.NETWORK, location))
            }
            // `git worktree add <path>` / `move <wt> <path>` check a tree out there (code critic B1 R2 M1).
            "worktree" -> when (rest.firstOrNull()) {
                "list" -> ActionKind.GIT_READ
                "add", "move" -> {
                    val args = ArrayList<String>(); var k = 1
                    while (k < rest.size) {
                        val a = rest[k]
                        if (a in setOf("-b", "-B", "--reason")) k++ else if (!a.startsWith("-")) args += a
                        k++
                    }
                    val target = if (rest.first() == "add") args.firstOrNull() else args.getOrNull(1)
                    if (target == null) ActionKind.OTHER
                    else worst(listOf(local, writeWord(target, dir, ctx).let { if (it == ActionKind.EDIT_IN_PROJECT) ActionKind.GIT_LOCAL else it }))
                }
                else -> local
            }
            "fetch", "pull", "ls-remote" -> ActionKind.NETWORK
            "submodule" -> if (rest.firstOrNull() in setOf("status", "foreach", "summary")) ActionKind.GIT_READ else ActionKind.NETWORK
            "add", "commit", "switch", "merge", "rebase", "cherry-pick", "revert", "init", "mv", "rm", "apply", "am",
            // Code critic B1 R4 S4: lfs pull/fetch/clone talk to the remote; lfs push sends.
            "lfs" -> when (rest.firstOrNull { !it.startsWith("-") }) {
                "pull", "fetch", "clone" -> ActionKind.NETWORK
                // R5 NIT 5: install fetches nothing; it writes git's GLOBAL config (~/.gitconfig) unless --local/--worktree.
                "install", "uninstall" -> if (rest.any { it == "--local" || it == "--worktree" }) local else ActionKind.WRITE_OUTSIDE_PROJECT
                "push" -> ActionKind.GIT_PUSH
                else -> local
            }
            "notes", "bisect", "gc", "prune", "maintenance", "sparse-checkout" -> local
            else -> ActionKind.OTHER
        }
    }

    private fun ghKind(words: List<String>): ActionKind {
        val area = words.getOrNull(1) ?: return ActionKind.OTHER
        val action = words.getOrNull(2) ?: ""
        if (area == "api") {
            val method = words.zipWithNext().firstOrNull { (a, _) -> a == "-X" || a == "--method" }?.second?.uppercase()
            val writes = words.any { it in setOf("-f", "-F", "--field", "--raw-field", "--input") }
            return if ((method != null && method != "GET") || writes) ActionKind.SEND else ActionKind.NETWORK
        }
        return when {
            area == "auth" -> if (action == "status") ActionKind.READ else ActionKind.OTHER
            action in setOf("view", "list", "diff", "checks", "status", "watch", "download") -> ActionKind.NETWORK
            area == "repo" && action == "clone" -> ActionKind.NETWORK
            else -> ActionKind.SEND
        }
    }

    private fun isRemote(w: String): Boolean =
        !w.startsWith("-") && !w.startsWith("/") && !w.startsWith(".") && Regex("""^([A-Za-z0-9._-]+@)?[A-Za-z0-9._-]+:""").containsMatchIn(w) && !w.contains("://")

    private val SSH_ARG_OPTS = setOf("-i", "-p", "-l", "-o", "-F", "-J", "-L", "-R", "-D", "-b", "-c", "-E", "-e", "-I", "-m", "-O", "-Q", "-S", "-W", "-w", "-B")

    /**
     * Code critic B1 R3 M1: ssh options whose value ssh hands to the LOCAL shell (before or after connecting): judged as the
     * command they are, exactly like git's core.sshCommand / GIT_SSH_COMMAND, so a forbidden act written in one is refused in
     * every level and any other value asks. RemoteCommand runs on the other computer (judged like the remote words).
     */
    private val SSH_LOCAL_CMD_KEYS = setOf("proxycommand", "localcommand", "knownhostscommand", "pkcs11provider", "securitykeyprovider", "match", "include")

    private fun sshOptionKind(opt: String, cwd: String, ctx: Context, depth: Int): ActionKind {
        val t = opt.trim()
        val key = t.takeWhile { it != '=' && !it.isWhitespace() }.lowercase()
        val value = t.drop(key.length).trimStart().removePrefix("=").trim()
        return when (key) {
            in SSH_LOCAL_CMD_KEYS -> if (value.isBlank() || key in setOf("match", "include", "pkcs11provider", "securitykeyprovider")) ActionKind.OTHER
                else worst(listOf(ActionKind.OTHER, classifyCommand(value, cwd, ctx, depth + 1)))
            "remotecommand" -> if (value.isNotBlank() && sshSensitive(value)) ActionKind.SSH_SENSITIVE else ActionKind.SSH_COMMAND
            else -> ActionKind.SSH_COMMAND
        }
    }

    /** The options of ssh / scp / sftp before the host: `-o K=V`, `-oK=V`, `-o 'K V'`, clusters (`-vo K=V`), `-F file`, `-S prog`. */
    private fun sshOptionKinds(prog: String, words: List<String>, cwd: String, ctx: Context, depth: Int): List<ActionKind> {
        val out = ArrayList<ActionKind>()
        val valued = if (prog == "ssh") SSH_ARG_OPTS.map { it[1] }.toSet() else setOf('o', 'F', 'S', 'i', 'P', 'l', 'c', 'D', 'J', 'X', 'b')
        var i = 1
        while (i < words.size && words[i].startsWith("-") && words[i] != "--") {
            val w = words[i]
            var consumedNext = false
            for ((k, ch) in w.drop(1).withIndex()) {
                if (ch !in valued) continue
                val inline = w.drop(2 + k)
                val v = inline.ifEmpty { words.getOrNull(i + 1).also { consumedNext = true } } ?: ""
                when (ch) {
                    'o' -> out += sshOptionKind(v, cwd, ctx, depth)
                    // A config file can carry every option above; /dev/null (no config) is the one safe value.
                    'F' -> if (v != "/dev/null" && v != "none") out += ActionKind.OTHER
                    // scp/sftp -S: the program used instead of ssh.
                    'S' -> if (prog != "ssh") out += ActionKind.OTHER
                }
                break
            }
            i += if (consumedNext) 2 else 1
        }
        return out
    }

    private fun sshKind(seg: Seg, words: List<String>, cwd: String, ctx: Context, depth: Int): ActionKind {
        var i = 1
        while (i < words.size && words[i].startsWith("-")) {
            val w = words[i]
            i += if (w in SSH_ARG_OPTS || (w.length == 2 && w[1] in SSH_ARG_OPTS.map { it[1] }) ) 2
            else if (!w.startsWith("--") && w.length > 2 && w.drop(1).last() in SSH_ARG_OPTS.map { it[1] } && w.drop(1).dropLast(1).none { it in SSH_ARG_OPTS.map { o -> o[1] } }) 2
            else 1
        }
        val remote = words.drop(i + 1).joinToString(" ")
        val options = sshOptionKinds("ssh", words, cwd, ctx, depth)
        // Local data fed to the remote side (a pipe or `< file`) is an upload.
        if (seg.piped || seg.ins.isNotEmpty()) return worst(listOf(ActionKind.UPLOAD) + options)
        return worst(listOf(if (remote.isNotBlank() && sshSensitive(remote)) ActionKind.SSH_SENSITIVE else ActionKind.SSH_COMMAND) + options)
    }

    /** scp / sftp / rsync: a copy to another computer is an upload, one from it is the internet; a local rsync is a copy. */
    private fun remoteCopyKind(prog: String, words: List<String>, ops: List<String>, cwd: String, ctx: Context): ActionKind = when {
        words.drop(1).none { isRemote(it) || it.startsWith("rsync://") } -> if (prog == "rsync") writeProgKind(words, prog, cwd, ctx) else if (prog == "sftp") ActionKind.UPLOAD else ActionKind.OTHER
        prog == "sftp" || isRemote(ops.lastOrNull() ?: "") -> ActionKind.UPLOAD
        else -> worst(listOf(ActionKind.NETWORK, writeWord(ops.last(), cwd, ctx)))
    }

    /** scp/sftp `-o`/`-F`/`-S`, rsync `-e CMD` / `--rsh=CMD` (the transport rsync runs locally): judged as commands. */
    private fun sshTransportKinds(prog: String, words: List<String>, cwd: String, ctx: Context, depth: Int): List<ActionKind> {
        if (prog != "rsync") return sshOptionKinds(prog, words, cwd, ctx, depth)
        val out = ArrayList<ActionKind>()
        for ((k, w) in words.withIndex()) {
            val v = when {
                w == "-e" || w == "--rsh" -> words.getOrNull(k + 1)
                w.startsWith("--rsh=") -> w.substringAfter('=')
                w.startsWith("-e") && w.length > 2 && !w.startsWith("--") -> w.drop(2)
                else -> null
            } ?: continue
            out += worst(listOf(ActionKind.UPLOAD, classifyCommand(v, cwd, ctx, depth + 1)))
        }
        return out
    }

    /** `http://localhost:3000`, `127.0.0.1`, `[::1]`, `0.0.0.0`: a server on this phone, not the internet. */
    /** `9229`, `localhost:9229`, `127.0.0.1`, `[::1]:9229` listen on the loopback; `0.0.0.0`, `[::]` or a LAN address are open. */
    internal fun listenHostOpen(v: String): Boolean {
        val t = v.trim()
        if (t.isEmpty() || t.all { it.isDigit() }) return false
        val host = if (t.startsWith("[")) t.substringBefore("]") + "]" else t.substringBefore(':')
        return !(host.lowercase() in setOf("localhost", "[::1]", "::1") || Regex("^127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$").matches(host))
    }

    fun isLoopbackUrl(u: String): Boolean {
        // Code critic B1 R5 NIT 8 (R4 N8): the authority drops its userinfo BEFORE the bracket test, so
        // `http://[::1]@example.com` is example.com, not the loopback.
        val authority = u.trim().substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val host = if (authority.startsWith("[")) authority.substringBefore("]") + "]" else authority.substringBefore(':')
        return host.lowercase() in setOf("localhost", "127.0.0.1", "[::1]", "0.0.0.0") || Regex("^127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$").matches(host)
    }

    private val SSH_SENSITIVE_PROGS = setOf(
        "sudo", "su", "doas", "rm", "rmdir", "shred", "dd", "fdisk", "parted", "shutdown", "reboot", "poweroff", "halt", "init",
        "telinit", "kill", "pkill", "killall", "userdel", "deluser", "passwd", "usermod", "iptables", "ufw", "nft", "truncate", "wipefs",
    )

    /** A command for a remote computer (SSH, « Ordinateur ») that should never run without the person. */
    fun sshSensitive(command: String): Boolean {
        val p = parse(command)
        if (p.opaque) return true
        for (seg in p.segs) {
            val words = seg.words.dropWhile { Regex("""^[A-Za-z_][A-Za-z0-9_]*=.*""").matches(it) }
            val prog = words.firstOrNull()?.substringAfterLast('/') ?: continue
            if (prog in SSH_SENSITIVE_PROGS || prog.startsWith("mkfs")) return true
            val ops = words.drop(1)
            if (prog == "systemctl" && ops.any { it in setOf("stop", "disable", "mask", "poweroff", "reboot", "halt", "kill", "isolate") }) return true
            if (prog == "service" && ops.any { it == "stop" }) return true
            if ((prog in SYS_PMS || prog in setOf("pip", "pip3", "npm", "pkg", "gem")) &&
                ops.any { it in setOf("remove", "purge", "erase", "uninstall", "autoremove", "del", "-R", "-Rs", "-Rns", "--purge", "-r", "-P") }) return true
            if (prog in setOf("chmod", "chown") && ops.any { it == "-R" || it == "--recursive" }) return true
            if (prog == "crontab" && ops.any { it == "-r" }) return true
            if (seg.outs.any { it.startsWith("/") && it !in HARMLESS_DEV }) return true
        }
        return false
    }

    private fun httpKind(seg: Seg, words: List<String>, prog: String, cwd: String, ctx: Context): ActionKind {
        var upload = false; var send = false
        // OUTLAW 0.2.2 A: headers, cookies or a login sent with a GET keep it NETWORK (asks): only a bare GET is a read.
        var extras = false
        val writes = ArrayList<String>()
        val args = words.drop(1)
        fun data(v: String?) { if (v == null) return; if (v.startsWith("@") ) upload = true else send = true }
        var i = 0
        when (prog) {
            "curl" -> while (i < args.size) {
                val a = args[i]
                val next = args.getOrNull(i + 1)
                when {
                    a == "-T" || a == "--upload-file" -> { upload = true; i += 2; continue }
                    a.startsWith("--upload-file=") -> upload = true
                    a == "-F" || a == "--form" -> { if (next?.contains("=@") == true || next?.contains("=<") == true) upload = true else send = true; i += 2; continue }
                    a == "--form-string" -> { send = true; i += 2; continue }
                    a in setOf("-d", "--data", "--data-binary", "--data-raw", "--data-urlencode", "--data-ascii", "--json") -> {
                        if (a == "--data-raw") send = true else data(next?.substringAfter('='))
                        if (next?.startsWith("@") == true || next?.contains("=@") == true) upload = true
                        i += 2; continue
                    }
                    a.startsWith("--data") || a.startsWith("--json=") -> data(a.substringAfter('='))
                    a == "-X" || a == "--request" -> { if (next?.uppercase() in setOf("POST", "PUT", "PATCH", "DELETE")) send = true; i += 2; continue }
                    a == "-o" || a == "--output" -> { next?.let { writes += it }; i += 2; continue }
                    a.startsWith("--output=") -> writes += a.substringAfter('=')
                    a == "-K" || a == "--config" -> return ActionKind.OTHER
                    a in setOf("--header", "--cookie", "--user", "--proxy-user", "--oauth2-bearer", "--aws-sigv4", "--netrc", "--netrc-file", "--cert", "--key") -> { extras = true; i += 2; continue }
                    a.startsWith("--header=") || a.startsWith("--cookie=") || a.startsWith("--user=") || a.startsWith("--netrc") -> extras = true
                    a.startsWith("-") && !a.startsWith("--") && a.length > 1 -> {
                        // A short-option cluster: the first option that takes a value ends it.
                        val letters = a.drop(1)
                        for ((k, ch) in letters.withIndex()) {
                            if (ch in "TFdXoKHuAebcmwxrEUyzY") {
                                val v = letters.drop(k + 1).ifEmpty { next }
                                when (ch) {
                                    'T' -> upload = true
                                    'F' -> if (v?.contains("=@") == true || v?.contains("=<") == true) upload = true else send = true
                                    'd' -> data(v)
                                    'X' -> if (v?.uppercase() in setOf("POST", "PUT", "PATCH", "DELETE")) send = true
                                    'o' -> v?.let { writes += it }
                                    'K' -> return ActionKind.OTHER
                                    'H', 'b', 'u', 'E' -> extras = true
                                }
                                if (letters.drop(k + 1).isEmpty()) i++
                                break
                            }
                            if (ch == 'O') writes += "."
                        }
                    }
                }
                i++
            }
            "wget" -> while (i < args.size) {
                val a = args[i]
                when {
                    a.startsWith("--post-file") || a.startsWith("--body-file") -> upload = true
                    a.startsWith("--post-data") || a.startsWith("--body-data") -> send = true
                    a.startsWith("--method") && !a.uppercase().endsWith("GET") -> send = true
                    a.startsWith("--header") || a.startsWith("--user") || a.startsWith("--password") || a.startsWith("--http-user") ||
                        a.startsWith("--http-password") || a.startsWith("--load-cookies") -> extras = true
                    a == "-O" || a == "--output-document" -> { args.getOrNull(i + 1)?.let { if (it != "-") writes += it }; i++ }
                    a.startsWith("--output-document=") -> writes += a.substringAfter('=')
                    a == "-P" || a == "--directory-prefix" -> { args.getOrNull(i + 1)?.let { writes += it }; i++ }
                    a == "-i" || a == "--input-file" || a.startsWith("--execute") || a == "-e" -> return ActionKind.OTHER
                }
                i++
            }
            else -> {
                // httpie-like: METHOD url field=@file / field@file / key=value
                if (args.any { it.uppercase() in setOf("POST", "PUT", "PATCH", "DELETE") }) send = true
                if (args.any { Regex("""^[^=:@\s]+(=@|@)""").containsMatchIn(it) && !it.contains("://") }) upload = true
                if (args.any { Regex("""^[^=:\s/]+==?[^=]""").containsMatchIn(it) && !it.contains("://") }) send = true
            }
        }
        // A secret-named variable sent to a server, or data piped into it, is a send of local data.
        if (seg.words.any { w -> Regex("""\$\{?([A-Za-z_][A-Za-z0-9_]*)""").findAll(w).any { SECRET_VAR.containsMatchIn(it.groupValues[1]) } }) upload = true
        if (seg.piped && (send || upload || words.any { it == "-" || it == "@-" })) upload = true
        if (upload) return ActionKind.UPLOAD
        if (send) return ActionKind.SEND
        // Code critic B1 R3 M3: a GET is the internet too (its URL carries data and nothing limits the host); only this
        // phone's own servers (`curl http://localhost:3000`) stay quiet.
        val urlish = args.filter { a -> !a.startsWith("-") && ("://" in a || Regex("""^[A-Za-z0-9.-]+\.[A-Za-z]{2,}(:\d+)?(/|$)""").containsMatchIn(a) || a.startsWith("localhost") || a.startsWith("127.") || a.startsWith("[::1]")) }
        // OUTLAW 0.2.2 A (Guest: reading the web must not ask): a bare GET of http(s) pages by curl / wget is a web read.
        val net = when {
            urlish.isNotEmpty() && urlish.all { isLoopbackUrl(it) } -> ActionKind.READ
            !extras && prog in setOf("curl", "wget") && urlish.isNotEmpty() && seg.ins.isEmpty() && urlish.none { hasUserinfo(it) } -> ActionKind.WEB_READ
            else -> ActionKind.NETWORK
        }
        return worst(listOf(net) + writes.map { writeWord(it, cwd, ctx) })
    }

    // ------------------------------------------------------------------------------------------------------------

    /**
     * B4.4 C (code review MUST 1): an install into the project ranks just above SAFE and below everything else, so a
     * command that also reaches the internet, a path elsewhere or an unknown program is judged — and carded — by that.
     */
    private fun rank(k: ActionKind): Int = if (k == ActionKind.INSTALL_IN_PROOT) 1 else when (k.risk) {
        ActionRisk.SAFE -> 0
        ActionRisk.UNKNOWN -> 2
        ActionRisk.SENSITIVE -> 3
        ActionRisk.PROTECTED -> 4
        ActionRisk.FORBIDDEN -> 5
    }

    fun worst(kinds: List<ActionKind>): ActionKind = kinds.maxByOrNull { rank(it) } ?: ActionKind.READ
}
