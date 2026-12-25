package com.jarves.mh.hooks

import org.json.JSONObject

/**
 * AGYCUT2 (1.4.2, Guest's decision 2026-10-24 — DECISIONS D-AGYCUT2-SAFE): the ONE fixed list « Demander » lets through
 * without a card while « Mode strict » is off. It overrides « Demander never auto-approves » for this list only:
 *
 * - an edit or a new file INSIDE the active project (`/workspace/<slug>/…`, L1: checked on the REAL path, symlinks
 *   followed, with the app's resolver — no resolver, no pass), never a delete, never `.git/`, `.agents/` or `.outlaw/`
 *   (git config and hooks.json can run code or switch the approval hook off), never a secret or an agent's config
 *   (R1 S9: .claude/, .gemini/, .codex/, .mcp.json…), and (A1) never a build file ([isBuildFile]: gradlew, *.gradle*,
 *   gradle/, buildSrc/, build-logic/, gradle.properties, local.properties, settings.*, CMake/ndk-build, and anything
 *   below a folder holding its own settings.gradle*, an included build);
 * - ONE read-only command, parsed strictly: `ls`, `find` (no -exec/-delete/-ok/-fprint…/-L/-follow), `cat`, `head`,
 *   `tail`, `grep` (named files only: no -r/-R/-d, long options from an exact list, R2 M1 / R3 M2), `git status|diff|log` (no option before the sub-command, no --output/--ext-diff/--no-index),
 *   run in the project, every operand resolved inside it and none a secret ([SecretPaths], A3);
 * - a debug build (A1): `gradle`/`./gradlew` whose only task is `assembleDebug` with only [GRADLE_OPTIONS] (no
 *   `--init-script` of the agent's, no `--settings-file`, no `-D`/`-P` of its own), or `outlaw-apk-build`/`outlaw-build`,
 *   run FROM the project root itself (real path, R1 M1), and only while the build files are what the person last
 *   trusted ([BuildFileGuard]); optionally behind `timeout <n>[smh]`. Unquoted globs, braces and `~` ask (R1 M2).
 *   Honest limit: `git diff`/`git log -p` print the content of TRACKED files, so a secret committed to the repository
 *   can still be shown by them.
 *   No `;` `&` `|` `<` `>` backtick `$` newline or backslash anywhere: no chaining, no redirection, no substitution.
 *
 * Everything else (rm, mv, cp, chmod, curl, npm, pip, python, any other program, any network, any delete) still asks.
 * Pure: the broker calls [verdict] and writes the allow through [AllowReplyWriter] with the SAFE_LIST source.
 */
object SafeAutoAllow {
    /**
     * v22-chatfix (root steer 2026-10-26 14:2xZ): agy 1.3.4's invoke_subagent still asks — whether the subagent's own
     * steps reach the PreToolUse hook is not proven (the binary keeps a separate subagent approval queue) — and its card
     * says why in one line ([com.jarves.mh.ui.tools.ApprovalCard]).
     */
    fun isSubagentLaunch(tool: String): Boolean = tool.trim().lowercase().replace(' ', '_') == "invoke_subagent"

    private val COMMAND_KEYS = listOf("CommandLine", "commandLine", "command", "Command", "cmd")
    private val CWD_KEYS = listOf("Cwd", "cwd", "workdir", "WorkingDirectory")
    private val PATH_KEYS = listOf("TargetFile", "AbsolutePath", "file_path", "filePath", "path", "Path", "target_file")
    private val READ_ONLY = setOf("ls", "cat", "head", "tail", "grep", "find")
    /**
     * v22-chatfix (Guest 2026-10-26 13:03Z « Il y a trop d'autorisation »): more programs that only read or print, each
     * judged like the first ones (every operand inside the project, none a secret). Options that write are refused per
     * program ([OPTION_ALLOW]). Not here: sed / awk (can write or run), sort -o / uniq (write their output file), tee,
     * xargs, any interpreter, and diff (critic R1 M1: `diff -rN . empty` prints every secret file of the project).
     */
    private val READ_ONLY_MORE = setOf(
        "wc", "pwd", "stat", "file", "du", "tree", "realpath", "readlink", "basename", "dirname", "nl", "cut", "tr", "echo",
        "which", "sha256sum", "md5sum", "true",
    )
    /**
     * Critic R1 M3 / S2: the only options these programs may carry — an allowlist, because a denylist missed `tree -R`
     * (writes 00Tree.html in every folder), `--files0-from=-` / `file -f -` (names read from a pipe nobody checked) and
     * `sha256sum -c` (paths read from a list file). Short letters may cluster; a letter in [OPTION_NUMBER] takes a number,
     * glued (`-L2`) or as the next word (`-L 2`). Programs not in this map take no check (pwd, echo, basename…).
     */
    private class Options(val short: String, val long: Set<String> = emptySet(), val number: String = "")
    private val OPTION_ALLOW = mapOf(
        "tree" to Options("adfshFCnJX", setOf("--noreport", "--dirsfirst"), number = "L"),
        "du" to Options("shackmbx", setOf("--summarize", "--human-readable", "--all", "--total"), number = "d"),
        "wc" to Options("lcwmL", setOf("--lines", "--bytes", "--words", "--chars", "--max-line-length")),
        "file" to Options("bi", setOf("--brief", "--mime", "--mime-type")),
        "sha256sum" to Options("bt", setOf("--binary", "--text", "--tag")),
        "md5sum" to Options("bt", setOf("--binary", "--text", "--tag")),
    )

    private fun optionsAllowed(prog: String, args: List<String>): Boolean {
        val allow = OPTION_ALLOW[prog] ?: return true
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "--" -> return true
                a.startsWith("--") -> {
                    val name = a.substringBefore('=')
                    val numberOk = name == "--max-depth" && prog == "du" && a.substringAfter('=', "").let { it.isNotEmpty() && it.all(Char::isDigit) }
                    if (a !in allow.long && !numberOk) return false
                }
                a.startsWith("-") && a.length > 1 -> {
                    val letters = a.drop(1)
                    var j = 0
                    while (j < letters.length) {
                        val ch = letters[j]
                        if (ch in allow.number) {
                            val glued = letters.drop(j + 1)
                            if (glued.isEmpty()) { if (args.getOrNull(i + 1)?.all(Char::isDigit) != true || args[i + 1].isEmpty()) return false; i++ }
                            else if (!glued.all(Char::isDigit)) return false
                            break
                        }
                        if (ch !in allow.short) return false
                        j++
                    }
                }
            }
            i++
        }
        return true
    }
    private val FIND_BANNED = setOf("-exec", "-execdir", "-ok", "-okdir", "-delete", "-fprint", "-fprint0", "-fprintf", "-fls", "-L", "-follow", "-files0-from")
    /** grep options that follow every symlink while recursing (a link in the project to /root would be read through). */
    private val GREP_BANNED = setOf("-R", "--dereference-recursive")
    private val GIT_READ = setOf("status", "diff", "log")
    /** R3 M2: grep's long options that read nothing beyond the named files (exact names; `--` alone ends options). */
    private val GREP_LONG_OK = setOf(
        "line-number", "ignore-case", "no-ignore-case", "count", "files-with-matches", "files-without-match", "fixed-strings",
        "extended-regexp", "basic-regexp", "perl-regexp", "word-regexp", "line-regexp", "invert-match", "only-matching",
        "with-filename", "no-filename", "color", "colour", "max-count", "context", "after-context", "before-context",
        "no-messages", "quiet", "silent", "text", "null", "byte-offset", "initial-tab", "regexp",
    )
    private val GRADLE = setOf("gradle", "./gradlew")
    private val BUILD_TASKS = setOf("assembleDebug", ":app:assembleDebug")
    private val OUTLAW_BUILDERS = setOf("outlaw-apk-build", "outlaw-build", "/usr/local/bin/outlaw-apk-build", "/usr/local/bin/outlaw-build")

    /**
     * A1: the ONLY options a safe-listed Gradle build may carry, exactly (Outlaw's own build flags). Anything else —
     * `--init-script` of the agent's, `-I`, `--settings-file`, `--project-dir`, `-b`, `-c`, any `-D`/`-P` of its own,
     * `--include-build`, `--offline=…` — asks: each one can make Gradle run code the person never saw.
     */
    private val GRADLE_OPTIONS = setOf("--no-daemon", "--offline", "--console=plain", "--stacktrace", "--info", "--quiet", "-q")
    private val GRADLE_OPTION_PATTERNS = listOf(
        Regex("""--max-workers=\d{1,2}"""),
        Regex("""-Dorg\.gradle\.jvmargs=(-Xmx\d{1,5}[mMgG])?"""),
        Regex("""--init-script=/root/\.gradle/init\.d/outlaw-android\.gradle"""),
        Regex("""-Pandroid\.aapt2FromMavenOverride=/root/android-sdk/build-tools/\d{1,3}(\.\d{1,3}){0,3}/aapt2"""),
    )
    private val RUN_NAME = Regex("""[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}""")
    private val OUTLAW_INIT_SCRIPT = "/root/.gradle/init.d/outlaw-android.gradle"
    private val PROTECTED_DIRS = setOf(".git", ".agents", ".outlaw")
    /** Exact edit tools (agy's, then Claude Code's). Any other name — an MCP tool with "create" in it — asks. */
    private val EDIT_TOOLS = setOf("write_to_file", "replace_file_content", "multi_replace_file_content", "Write", "Edit", "MultiEdit")
    private val FORBIDDEN_CHARS = charArrayOf(';', '&', '|', '<', '>', '`', '$', '\n', '\r', '\\')
    private val TIMEOUT = Regex("""\d{1,5}[smh]?""")

    /**
     * Why [body] (a PreToolUse request of project [slug]) is on the safe list, or null: it asks. [resolve] maps a guest
     * path to its host file (the app passes it); without it NOTHING passes (L1: containment is checked on real paths).
     * [buildFilesUnchanged] (A1) says no build file changed since the run began; without it a build asks.
     */
    fun verdict(
        tool: String,
        body: String,
        slug: String,
        resolve: ((String) -> java.io.File?)? = null,
        buildFilesUnchanged: (() -> Boolean)? = null,
    ): String? {
        if (resolve == null || !validSlug(slug)) return null
        val call = runCatching { JSONObject(body).optJSONObject("toolCall") }.getOrNull() ?: return null
        val args = call.optJSONObject("args") ?: call.optJSONObject("arguments") ?: return null
        harnessVerdict(tool, args, slug, resolve)?.let { return it }
        val project = projectRoot(slug)
        return when (ApprovalProtocol.kindOf(tool)) {
            com.jarves.mh.tools.ApprovalKind.COMMAND -> {
                val cmd = COMMAND_KEYS.firstNotNullOfOrNull { k -> args.optString(k, "").takeIf(String::isNotBlank) } ?: return null
                // Claude Code's Bash carries no working directory: it starts in the project (a `cd` elsewhere asks first).
                val cwd = CWD_KEYS.firstNotNullOfOrNull { k -> args.optString(k, "").takeIf(String::isNotBlank) } ?: project
                if (!insideRoot(cwd, project, resolve)) return null
                val words = commandWords(cmd)
                when {
                    // R1 M1: a build runs only from the project root itself (real path), never from a sub-folder such as
                    // the auto-editable `.outlaw-harness/` or `build/`, whose own settings.gradle the guard does not watch.
                    words != null && isBuild(words) -> if (isRoot(cwd, project, resolve) && runIntact(words, slug, resolve) &&
                        buildFilesUnchanged?.let { runCatching(it).getOrDefault(false) } == true
                    ) "debug build" else null
                    readOnlyLine(cmd, cwd, project, resolve) -> "read-only command"
                    else -> null
                }
            }
            com.jarves.mh.tools.ApprovalKind.FILE_EDIT -> {
                if (tool !in EDIT_TOOLS && tool !in AGY_EDIT_TOOLS) return null
                // A delete is FILE_DELETE (never here); "remove" in the name too.
                val paths = PATH_KEYS.mapNotNull { k -> args.optString(k, "").takeIf(String::isNotBlank) }
                if (paths.isNotEmpty() && paths.all { isInsideProject(it, slug, resolve) }) "edit inside the project" else null
            }
            else -> readToolVerdict(tool, args, slug, resolve) ?: bookkeepingVerdict(tool, args)
        }
    }

    /**
     * v22-chatfix: agy 1.3.4's own names for its file tools (seen in the real binary, Guest's run 2026-10-26): `write_file`
     * and `edit_file` are edits like `write_to_file`, judged by the same rule (inside the project, real path, never a
     * protected folder, a build file or a secret).
     */
    private val AGY_EDIT_TOOLS = setOf("write_file", "edit_file")

    /**
     * v22-chatfix: a READ tool (agy's [ApprovalProtocol.READ_ONLY_TOOLS] and 1.3.4's `read_file` / `list_directory`) whose
     * every path is absolute, inside the project on the real path and no secret, passes here too — the hook's fast path
     * already lets most through; this is the same rule when the call reached the app (Strict off only, like the whole
     * list). SEARCH tools are never judged here: their secret walk lives in the hook.
     */
    private val SINGLE_READ_TOOLS = setOf("view_file", "list_dir", "view_file_outline", "view_code_item", "read_file", "list_directory")

    /**
     * Critic R1 M2: every argument is judged, by name. A path key must hold one absolute path inside the project; the
     * other known keys may only hold numbers, booleans or short words with no `/` or `~`; an unknown key, an array or an
     * object asks (a decoy `"path":"../../root/.ssh/id_rsa"` beside a good AbsolutePath used to slip through).
     */
    private val READ_PATH_KEYS = setOf("AbsolutePath", "FilePath", "TargetFile", "DirectoryPath", "path", "file", "file_path", "absolute_path", "directory_path")
    private val READ_PLAIN_KEYS = setOf(
        "StartLine", "EndLine", "Offset", "Limit", "MaxLines", "IncludeSummaryOfOtherLines", "NodePath", "NodePaths",
        "toolAction", "toolSummary", "Summary", "Description", "start_line", "end_line", "offset", "limit",
    )

    private fun readToolVerdict(tool: String, args: JSONObject, slug: String, resolve: (String) -> java.io.File?): String? {
        if (tool !in SINGLE_READ_TOOLS) return null
        var paths = 0
        for (k in args.keys()) {
            val v = args.opt(k)
            when (k) {
                in READ_PATH_KEYS -> {
                    val p = v as? String ?: return null
                    if (!p.startsWith("/") || !isReadableInside(p, slug, resolve)) return null
                    paths++
                }
                in READ_PLAIN_KEYS -> {
                    val plain = v is Number || v is Boolean || (v is String && '/' !in v && '~' !in v && v.length <= 200)
                    if (!plain) return null
                }
                else -> return null
            }
        }
        return if (paths > 0) "read inside the project" else null
    }

    private fun isReadableInside(path: String, slug: String, resolve: (String) -> java.io.File?): Boolean {
        if (path.startsWith("~") || SecretPaths.isSecret(path)) return false
        if (!insideRoot(path, projectRoot(slug), resolve)) return false
        val real = runCatching { resolve(path)?.takeIf { it.exists() }?.canonicalPath }.getOrNull()
        return real == null || !SecretPaths.isSecret(real)
    }

    /**
     * v22-chatfix: agy's own bookkeeping, which runs nothing by itself — listing, checking or stopping ITS tasks and
     * subagents, and waiting (`schedule`). `manage_task` also has `send_input` (types into a running command): that and
     * any other action still ask. `invoke_subagent` still asks (whether agy's hooks also cover a subagent's own calls is
     * not verified).
     */
    private val BOOKKEEPING_TOOLS = setOf("manage_task", "manage_subagents")
    private val SCHEDULE_KEYS = setOf("DurationSeconds", "Seconds", "duration_seconds", "toolAction", "toolSummary")
    private val BOOKKEEPING_ACTIONS = setOf("list", "status", "kill", "stop", "get", "check")

    private fun bookkeepingVerdict(tool: String, args: JSONObject): String? = when (tool) {
        // Critic R1 S4: a bare wait only; a scheduled Prompt is a future agent turn, so it asks.
        "schedule" -> "wait".takeIf { args.keys().asSequence().all { it in SCHEDULE_KEYS } && args.length() > 0 }
        in BOOKKEEPING_TOOLS -> {
            val action = listOf("Action", "action").firstNotNullOfOrNull { args.optString(it, "").takeIf(String::isNotBlank) }
            "agent bookkeeping".takeIf { action != null && action.lowercase() in BOOKKEEPING_ACTIONS }
        }
        else -> null
    }

    /**
     * v22-chatfix: a whole shell line of read-only commands ([ReadOnlyShell]: pipes, `&&` / `||` / `;`, output to
     * /dev/null), each one on the read-only list with every operand inside the project. A leading `cd <folder>` (inside the
     * project) moves the folder the next commands read from; they are checked against both folders (a failed `cd` leaves
     * the first one). A build is never part of such a line (it asks unless it stands alone).
     */
    private fun readOnlyLine(command: String, cwd: String, project: String, resolve: (String) -> java.io.File?): Boolean {
        val commands = ReadOnlyShell.commands(command) ?: return false
        var cwds = listOf(cwd)
        commands.forEachIndexed { i, raw ->
            val words = stripTimeout(raw) ?: return false
            if (words.first() == "cd") {
                if (i != 0 || commands.size < 2 || words.size != 2 || words[1].startsWith("-")) return false
                val target = words[1].let { if (it.startsWith("/")) it else cwd.trimEnd('/') + "/" + it }
                if (SecretPaths.isSecret(target) || !insideRoot(target, project, resolve)) return false
                cwds = listOf(cwd, target)
                return@forEachIndexed
            }
            if (!isReadOnly(words) || cwds.any { !operandsInside(words, it, project, resolve) }) return false
        }
        return true
    }

    private fun stripTimeout(words: List<String>): List<String>? {
        if (words.firstOrNull() != "timeout") return words.takeIf { it.isNotEmpty() }
        if (words.size < 3 || !TIMEOUT.matches(words[1])) return null
        return words.drop(2)
    }

    /**
     * AGYCUT2 (Guest 2026-10-24 11:27Z): Outlaw's editable harness folders — `/workspace/outlaw-harness/` and
     * `/workspace/<slug>/.outlaw-harness/` — are part of the safe list (so « Mode strict » turns them off too). An edit
     * whose path RESOLVES inside one of them passes ([resolve] maps the guest path to its host file and both sides are
     * canonicalised, symlinks followed, so `..` or a symlink that leaves the folder asks; without a resolver nothing
     * passes by this rule). A2 (2.1 audit): a COMMAND there passes only when it is one of the read-only commands
     * [isSafeCommand] knows (ls, cat, head, tail, grep, find, git status|diff|log — never a build, an interpreter, `rm`,
     * `cp` or any other program), run in the folder, with EVERY operand (relative ones joined to the working directory)
     * resolved inside the same folder and none a secret. `.git/`, `.agents/` and `.outlaw/` inside the folder stay
     * protected (the hook and its hooks.json, and the strict switch, never live there: the hook is
     * /root/.outlaw/approval-hook.sh, the switch is app-private).
     */
    fun harnessRoots(slug: String): List<String> = listOf("/workspace/outlaw-harness", "/workspace/$slug/.outlaw-harness")

    private val HARNESS_EDIT_TOOLS = EDIT_TOOLS + setOf("edit_file", "write_file", "create_file")

    internal fun harnessVerdict(tool: String, args: JSONObject, slug: String, resolve: ((String) -> java.io.File?)?): String? {
        if (resolve == null || !validSlug(slug)) return null
        val roots = harnessRoots(slug)
        return when (ApprovalProtocol.kindOf(tool)) {
            com.jarves.mh.tools.ApprovalKind.COMMAND -> {
                val cmd = COMMAND_KEYS.firstNotNullOfOrNull { k -> args.optString(k, "").takeIf(String::isNotBlank) } ?: return null
                val cwd = CWD_KEYS.firstNotNullOfOrNull { k -> args.optString(k, "").takeIf(String::isNotBlank) } ?: return null
                val root = roots.firstOrNull { insideRoot(cwd, it, resolve) } ?: return null
                val words = commandWords(cmd) ?: return null
                if (!isReadOnly(words) || !operandsInside(words, cwd, root, resolve)) return null
                "read-only command inside Outlaw's harness folder"
            }
            com.jarves.mh.tools.ApprovalKind.FILE_EDIT -> {
                if (tool !in HARNESS_EDIT_TOOLS) return null
                val paths = PATH_KEYS.mapNotNull { k -> args.optString(k, "").takeIf(String::isNotBlank) }
                // R1 M1/S9: never a build file (Gradle would run it) nor a secret / agent config (hooks, MCP servers).
                fun ok(p: String) = !SecretPaths.isSecret(p) &&
                    !isBuildFile(p.split('/').filter { it.isNotEmpty() && it != "." }.drop(2)) &&
                    roots.any { insideRoot(p, it, resolve) }
                if (paths.isNotEmpty() && paths.all(::ok)) "edit inside Outlaw's harness folder" else null
            }
            else -> null
        }
    }

    /** [cwd] resolves (symlinks followed) to exactly [root]'s real folder. */
    private fun isRoot(cwd: String, root: String, resolve: (String) -> java.io.File?): Boolean {
        val a = runCatching { resolve(cwd)?.canonicalFile }.getOrNull() ?: return false
        val b = runCatching { resolve(root)?.canonicalFile }.getOrNull() ?: return false
        return a == b && b.isDirectory
    }

    private fun validSlug(slug: String) = slug.isNotBlank() && '/' !in slug && !slug.startsWith(".") && '\u0000' !in slug

    fun projectRoot(slug: String) = "/workspace/$slug"

    /**
     * [path] (guest, absolute) is [root] or below it, lexically AND once both are resolved on the host (symlinks
     * followed): neither the path as written nor the real path it leads to may enter `.git/`, `.agents/`, `.outlaw/`
     * (L1: `cfg -> .outlaw` inside the project is caught on the real path). A not-yet-existing file is judged by its
     * nearest existing parent; a dangling symlink on the way asks (writing through it would create its target).
     */
    internal fun insideRoot(path: String, root: String, resolve: (String) -> java.io.File?): Boolean {
        if (!path.startsWith("/") || '\u0000' in path || '\\' in path) return false
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) return false
        val rootParts = root.split('/').filter { it.isNotEmpty() }
        if (parts.size < rootParts.size || parts.subList(0, rootParts.size) != rootParts) return false
        if (parts.drop(rootParts.size).any { it in PROTECTED_DIRS }) return false
        val hostRoot = runCatching { resolve(root)?.canonicalFile }.getOrNull() ?: return false
        if (!hostRoot.isDirectory) return false
        var host = runCatching { resolve("/" + parts.joinToString("/")) }.getOrNull() ?: return false
        while (!host.exists()) {
            if (java.nio.file.Files.isSymbolicLink(host.toPath())) return false
            host = host.parentFile ?: return false
        }
        val real = runCatching { host.canonicalFile }.getOrNull() ?: return false
        if (real != hostRoot && !real.path.startsWith(hostRoot.path + java.io.File.separator)) return false
        val realRest = real.path.removePrefix(hostRoot.path).split(java.io.File.separatorChar).filter { it.isNotEmpty() }
        return realRest.none { it in PROTECTED_DIRS }
    }

    /**
     * L1: `/workspace/<slug>/…` both as written and on the real path ([insideRoot] with [resolve]; no resolver = false),
     * outside the protected folders, and (A1) not a build file, as written or once resolved.
     */
    fun isInsideProject(path: String, slug: String, resolve: ((String) -> java.io.File?)?): Boolean {
        if (resolve == null || !validSlug(slug)) return false
        if (!path.startsWith("/") || '\u0000' in path || '\\' in path) return false
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) return false
        if (parts.size < 3 || parts[0] != "workspace" || parts[1] != slug) return false
        if (parts.drop(2).any { it in PROTECTED_DIRS }) return false
        if (isBuildFile(parts.drop(2))) return false
        // R1 S9: a secret or an agent's own config (.claude/, .gemini/, .codex/, .mcp.json…) is never auto-edited either.
        if (SecretPaths.isSecret(path)) return false
        if (!insideRoot(path, projectRoot(slug), resolve)) return false
        // The real file a symlink leads to may not be a build file either (`notes.txt -> build.gradle`).
        val hostRoot = runCatching { resolve(projectRoot(slug))?.canonicalFile }.getOrNull() ?: return false
        val host = runCatching { resolve(path) }.getOrNull() ?: return false
        if (host.exists()) {
            val real = runCatching { host.canonicalFile }.getOrNull() ?: return false
            val rest = real.path.removePrefix(hostRoot.path).split(java.io.File.separatorChar).filter { it.isNotEmpty() }
            if (isBuildFile(rest) || SecretPaths.isSecret(real.path)) return false
            if (inIncludedBuild(real, hostRoot)) return false
        }
        // R2 S3c: a file below a folder with its own settings.gradle* is an included build's logic (Gradle compiles and
        // runs it at assembleDebug), new files included.
        if (inIncludedBuild(host, hostRoot)) return false
        return true
    }

    private fun inIncludedBuild(file: java.io.File, hostRoot: java.io.File): Boolean {
        var d = runCatching { file.absoluteFile.parentFile }.getOrNull()
        var steps = 0
        while (d != null && steps++ < 64) {
            val c = runCatching { d.canonicalFile }.getOrNull() ?: return true
            if (c == hostRoot || !c.path.startsWith(hostRoot.path + java.io.File.separator)) return false
            if (java.io.File(c, "settings.gradle").exists() || java.io.File(c, "settings.gradle.kts").exists()) return true
            d = d.parentFile
        }
        return true
    }

    /**
     * A1: a file Gradle reads as build logic or build configuration, by its path INSIDE the project ([rel] = components
     * below `/workspace/<slug>`): the wrapper (`gradlew`, `gradlew.bat`, anything under a `gradle/` folder), any
     * `*.gradle` / `*.gradle.kts`, `gradle.properties`, `local.properties`, `settings.*`, anything under `buildSrc/` or
     * `build-logic/`, and the native build scripts (`CMakeLists.txt`, `*.cmake`, `Android.mk`, `Application.mk`). Honest
     * limit: annotation processors, KSP or compiler plugins built from project modules can still run project code during
     * a build the guard let through; the guard only proves the build SCRIPTS did not change.
     */
    private val BUILD_DIRS = setOf("gradle", "buildSrc", "build-logic")
    /** R1 S2: CMake and ndk-build scripts run at assembleDebug too (execute_process, $(shell …)). */
    private val BUILD_NAMES = setOf("gradlew", "gradlew.bat", "gradle.properties", "local.properties", "CMakeLists.txt", "Android.mk", "Application.mk")

    fun isBuildFile(rel: List<String>): Boolean {
        if (rel.isEmpty()) return false
        if (rel.dropLast(1).any { it in BUILD_DIRS }) return true
        val name = rel.last()
        return name in BUILD_DIRS || name in BUILD_NAMES || name.endsWith(".cmake") ||
            name.endsWith(".gradle") || name.endsWith(".gradle.kts") || name.startsWith("settings.")
    }

    /**
     * `outlaw-run` is a script in the project's harness folder, which the safe list lets the agent edit: a build behind
     * it passes only while that copy (when there) is byte-for-byte the one Outlaw wrote (the hook's `intact` check).
     */
    private fun runIntact(words: List<String>, slug: String, resolve: (String) -> java.io.File?): Boolean {
        if (words.first() != "outlaw-run") return true
        val f = runCatching { resolve("/workspace/$slug/.outlaw-harness/bin/outlaw-run") }.getOrNull() ?: return false
        if (!f.exists() && !java.nio.file.Files.isSymbolicLink(f.toPath())) return true
        val bytes = runCatching { f.readBytes() }.getOrNull() ?: return false
        return bytes.contentEquals(com.jarves.mh.atelier.StudioWorkspace.RUN.toByteArray())
    }

    /** One read-only command or a debug build, by its words alone (no paths checked here: [verdict] does that). */
    fun isSafeCommand(command: String): Boolean {
        val words = commandWords(command) ?: return false
        return isBuild(words) || isReadOnly(words)
    }

    /**
     * R1 S4: [command] may run a build at all (Gradle, the wrapper, Outlaw's build/run helpers), by a coarse word match.
     * Used where being wrong only costs a card: a « Toujours autoriser » on such a command needs the build files unchanged.
     */
    fun mayBuild(command: String): Boolean {
        // R2 S1: quotes and backslashes are dropped first (`./gra''dlew`, `./grad\lew`), and a glob (`./g*`) may be anything.
        val c = command.filterNot { it == '\'' || it == '"' || it == '\\' }.lowercase()
        return c.any { it in "*?[" } || listOf("gradle", "outlaw-build", "outlaw-apk-build", "outlaw-run", "cmake", "ndk-build").any { it in c }
    }

    /**
     * R2 S2: [command] is itself a build invocation — its program (after an optional `cd <dir> &&` and `timeout N`) is
     * Gradle, the wrapper or one of Outlaw's build/run helpers, with no further command chained or piped after it. Only a
     * person-allowed command of this shape re-trusts the build files ([BuildFileGuard.trust]); a tap on `grep … | grep
     * gradle` does not.
     */
    fun isBuildInvocation(command: String): Boolean {
        val c = command.filterNot { it == '\'' || it == '"' || it == '\\' }.trim()
        var words = c.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size >= 3 && words[0] == "cd" && words[2] == "&&") words = words.drop(3)
        if (words.size >= 2 && words[0] == "timeout") words = words.drop(2)
        if (words.isEmpty() || words.any { w -> w.any { it in ";|&<>`$()" } }) return false
        return words.first().substringAfterLast('/') in setOf("gradle", "gradlew", "outlaw-build", "outlaw-apk-build", "outlaw-run")
    }

    /** The program and its words after an optional `timeout <n>[smh]`; null when anything is unusual. */
    private fun commandWords(command: String): List<String>? {
        if (command.length > 2000 || command.any { it in FORBIDDEN_CHARS }) return null
        var rest = split(command) ?: return null
        if (rest.firstOrNull() == "timeout") {
            if (rest.size < 3 || !TIMEOUT.matches(rest[1])) return null
            rest = rest.drop(2)
        }
        return rest.takeIf { it.isNotEmpty() }
    }

    private fun isBuild(words: List<String>): Boolean {
        val prog = words.first()
        val args = words.drop(1)
        return when (prog) {
            in GRADLE -> {
                var i = 0; var tasks = 0
                while (i < args.size) {
                    val a = args[i]
                    when {
                        a in BUILD_TASKS -> tasks++
                        a in GRADLE_OPTIONS || GRADLE_OPTION_PATTERNS.any { it.matches(a) } -> {}
                        a == "--init-script" && args.getOrNull(i + 1) == OUTLAW_INIT_SCRIPT -> i++
                        else -> return false
                    }
                    i++
                }
                tasks > 0
            }
            in OUTLAW_BUILDERS -> args.all { it in BUILD_TASKS }
            // Studio's `outlaw-run <name> <debug build>` (beta3 2b): the same build, logged under <name>.
            "outlaw-run" -> args.size >= 2 && RUN_NAME.matches(args[0]) && args[1] != "outlaw-run" && isBuild(args.drop(1))
            else -> false
        }
    }

    private fun isReadOnly(words: List<String>): Boolean {
        val prog = words.first()
        val args = words.drop(1)
        return when (prog) {
            in READ_ONLY -> when (prog) {
                "find" -> args.none { a -> FIND_BANNED.any { a == it || a.startsWith("$it=") } }
                // Critic R2 S-3: `ls -L` / `-RL` lists through a link to a folder outside the project.
                "ls" -> args.none { a -> a.startsWith("--deref") || (a.startsWith("-") && !a.startsWith("--") && 'L' in a) }
                // R2 M1 / R3 M2: grep reads only the files it is given, each one checked by [operandsInside]. No short
                // option that recurses (-r -R -d), and long options from an exact list only: GNU grep accepts any
                // unambiguous prefix (`--rec`, `--dir=recurse`, `--deref`), so a denylist cannot hold.
                "grep" -> args.none { a ->
                    a in GREP_BANNED ||
                        (a.startsWith("--") && a.length > 2 && a.drop(2).substringBefore('=') !in GREP_LONG_OK) ||
                        (a.startsWith("-") && !a.startsWith("--") && a.drop(1).any { it in "rRd" })
                }
                else -> true
            }
            // Critic R1 M3: an allowlist per program (a banned letter counted inside a cluster was a denylist).
            in READ_ONLY_MORE -> optionsAllowed(prog, args)
            "git" -> {
                val sub = args.firstOrNull() ?: return false
                sub in GIT_READ && args.drop(1).none { it.startsWith("--output") || it == "--ext-diff" || it == "-o" || it == "--no-index" || it.startsWith("--textconv") }
            }
            else -> false
        }
    }

    /**
     * A3/A2: every word after the program that could name a file — each non-option word, and the value of each
     * `--opt=value` — resolved against [cwd] (relative) or as written (absolute) lies inside [root] on the real path and
     * is no secret ([SecretPaths], by the written path and by the real one). `~…` asks (the shell would expand it).
     * Words that are not files (a grep pattern, a find predicate, a git ref) only need to stay inside too, so a pattern
     * that looks like an absolute path asks: the safe side.
     */
    private fun operandsInside(words: List<String>, cwd: String, root: String, resolve: (String) -> java.io.File?): Boolean {
        val start = if (words.first() == "git") 2 else 1
        var operandsOnly = false
        for (w in words.drop(start)) {
            // Critic R1 S1: after `--` every word is a file (`cat -- -k` opens `-k`, maybe a link to a secret).
            if (!operandsOnly && w == "--") { operandsOnly = true; continue }
            val v = when {
                operandsOnly -> w
                // Critic R1 S2: `--x=-` reads names from a pipe the checker cannot see.
                w.startsWith("--") && '=' in w -> w.substringAfter('=').also { if (it == "-") return false }
                // R1 S7: a value attached to a short option (`grep -f/root/.ssh/id_rsa`, `git log -O/path`) is a path
                // this check cannot see; such a word asks.
                w.startsWith("-") -> if ('/' in w || '~' in w) return false else continue
                else -> w
            }
            if (v.isEmpty()) continue
            if (v.startsWith("~")) return false
            val abs = if (v.startsWith("/")) v else cwd.trimEnd('/') + "/" + v
            if (SecretPaths.isSecret(abs) || !insideRoot(abs, root, resolve)) return false
            val real = runCatching { resolve(abs)?.takeIf { it.exists() }?.canonicalPath }.getOrNull()
            if (real != null && SecretPaths.isSecret(real)) return false
        }
        return true
    }

    /**
     * Shell-like words with '…' and "…" quotes (no expansion is possible: `$` and backslash were refused); null = unbalanced
     * or a word the shell would expand: R1 M2, an UNQUOTED `*` `?` `[` `{` (the shell globs it, e.g. `cat *` reads a link
     * to a secret the checker never saw) or a leading unquoted `~`. Quoted globs (`find . -name '*.kt'`) stay literal.
     */
    private val GLOB_CHARS = setOf('*', '?', '[', '{')

    private fun split(s: String): List<String>? {
        val out = ArrayList<String>(); val cur = StringBuilder(); var quote: Char? = null; var inWord = false
        for (c in s) {
            when {
                quote != null -> if (c == quote) quote = null else cur.append(c)
                c == '\'' || c == '"' -> { quote = c; inWord = true }
                c == ' ' || c == '\t' -> { if (inWord) { out += cur.toString(); cur.clear(); inWord = false } }
                c in GLOB_CHARS || (c == '~' && !inWord) -> return null
                else -> { cur.append(c); inWord = true }
            }
        }
        if (quote != null) return null
        if (inWord) out += cur.toString()
        return out
    }
}
