package com.jarves.mh.hooks

/**
 * A3 (2.1 security audit): the ONE secret denylist every read gate shares — agy's hook script ([ApprovalProtocol.script],
 * `is_secret`), Claude Code's hook ([ClaudeApprovalHook.SCRIPT]) and Outlaw's own safe list ([SafeAutoAllow]). A read
 * that names a secret, by its own path OR by the real path its symlinks lead to, never passes without the person.
 *
 * - [DIRS]: a path with one of these components (anywhere): VCS internals, SSH/GPG, Outlaw's own hook folder, and the
 *   engines' and CLIs' credential homes (Claude's `.credentials.json`, Codex's `auth.json`, Gemini's `oauth_creds.json`…).
 * - [DIR_PAIRS]: two consecutive components (`.config/gh` holds GitHub CLI's `hosts.yml`, …).
 * - [NAMES]: base-name globs (`*` only): env files, private keys and keystores, token files.
 * - [PREFIXES]: absolute prefixes: `/proc/` (every process's `environ` and memory), the apps' private storage and
 *   installed packages, and the phone's shared storage (`/sdcard/`, `/storage/`) when PRoot binds it.
 * R1 S8: also Copilot's newer `.copilot/`, adb's `.android/`, opencode's `.config/opencode/`, Gradle's home
 * `.gradle/gradle.properties` (signing passwords), Claude's home `.claude.json`, and `.mcp.json` (MCP server commands and
 * their tokens; R1 S9 keeps it off the edit list too).
 */
object SecretPaths {
    val DIRS: List<String> = listOf(".agents", ".git", ".ssh", ".gnupg", ".outlaw", ".claude", ".codex", ".gemini", ".aws", ".kube", ".docker", ".azure", ".copilot", ".android")
    val DIR_PAIRS: List<String> = listOf(".config/gh", ".config/gcloud", ".config/github-copilot", ".local/share/opencode", ".config/opencode",
        ".gradle/gradle.properties")
    val NAMES: List<String> = listOf(
        ".env", ".env.*", "*.env", "id_rsa*", "id_dsa*", "id_ecdsa*", "id_ed25519*", "*.pem", "*.key", "*.p12", "*.pfx", "*.jks", "*.keystore", "*.bks",
        "keystore.properties", ".netrc", ".git-credentials", "credentials", "credentials.json", ".credentials.json",
        "auth.json", "hosts.yml", "hosts.yaml", "oauth_creds.json", ".npmrc", ".pypirc", "environ", "*.token",
        ".claude.json", ".mcp.json",
    )
    val PREFIXES: List<String> = listOf("/proc/", "/data/data/", "/data/user/", "/data/app/", "/sdcard/", "/storage/")

    /** True when [path] (absolute or relative, already resolved or not) names a secret. A backslash or NUL is treated as one. */
    fun isSecret(path: String): Boolean {
        if ('\\' in path || '\u0000' in path) return true
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it in DIRS }) return true
        val joined = "/" + parts.joinToString("/") + "/"
        if (DIR_PAIRS.any { "/$it/" in joined }) return true
        if (path.startsWith("/") && PREFIXES.any { joined.startsWith(it) || joined == it.trimEnd('/') + "/" }) return true
        val base = parts.lastOrNull() ?: return false
        return NAMES.any { glob(it, base) }
    }

    /** `*`-only glob, the subset `case` patterns in the hook scripts use. */
    internal fun glob(pattern: String, s: String): Boolean {
        val rx = pattern.split('*').joinToString(".*") { Regex.escape(it) }
        return Regex(rx).matches(s)
    }

    /**
     * R2 M1: the `find` predicate that names a secret somewhere below a folder a SEARCH tool is about to read (agy's
     * grep_search / codebase_search) or Claude Code's Grep walk ([WALK_PRUNE] is not entered: the CLIs' searches skip
     * those folders, and nearly every project holds `.git/`, so a search over the project would otherwise always ask).
     */
    /**
     * R2 M1 / R3: the bounded walk below a folder a SEARCH tool is about to read (agy's grep_search / codebase_search,
     * Claude Code's Grep, Gemini's search_file_content / read_many_files — names checked should a Gemini call ever come
     * this way; none does in 2.2). [WALK_PRUNE] folders are not entered (the
     * CLIs' searches skip them; nearly every project holds `.git/`), except when the search STARTS there. [WALK_DESCEND]
     * folders (Outlaw's and the CLIs' project folders: rules, skills, commands) are entered rather than flagged by name,
     * and the secret FILES inside them still count. Any other secret folder name, any secret file name, and any symlink
     * whose target names a secret count; so does anything deeper than [WALK_DEPTH] (cannot tell).
     */
    val WALK_PRUNE: List<String> = listOf(".git", ".agents", "node_modules", "build", ".gradle", ".cxx")
    val WALK_DESCEND: List<String> = listOf(".outlaw", ".claude", ".gemini")
    /** Sec R4 S2: 24, like BuildFileGuard's; a normal multi-module source file sits at 13. Timeouts bound the walk. */
    const val WALK_DEPTH = 24

    private val walkDirs get() = DIRS.filter { it !in WALK_PRUNE && it !in WALK_DESCEND }

    /** The `find` expression (after `find DIR -mindepth 1`): prune, then any hit or any entry past [WALK_DEPTH] prints. */
    fun findArgs(): String {
        val q = { s: String -> "'$s'" }
        val preds = walkDirs.map { "-name ${q(it)}" } + DIR_PAIRS.map { "-path ${q("*/$it")}" } + NAMES.map { "-name ${q(it)}" } +
            NAMES.flatMap { listOf("-lname ${q(it)}", "-lname ${q("*/$it")}") } +
            (DIRS + DIR_PAIRS).flatMap { listOf("-lname ${q("*/$it")}", "-lname ${q("*/$it/*")}", "-lname ${q(it)}", "-lname ${q("$it/*")}") } +
            PREFIXES.map { "-lname ${q("$it*")}" }
        return "\\( " + WALK_PRUNE.joinToString(" -o ") { "-name ${q(it)}" } + " \\) -prune -o \\( " + preds.joinToString(" -o ") +
            " -o -path \"@DEEP@\" \\) -print"
    }

    /** The same walk in JavaScript (Claude Code's hook): `walkClean(dir)` is true only when nothing below counts. */
    fun walkJs(): String {
        fun arr(l: List<String>) = l.joinToString(",", "[", "]") { org.json.JSONObject.quote(it) }
        val names = NAMES.map { "^" + it.split('*').joinToString(".*") { s -> s.replace(".", "[.]") } + "$" }
        return "const WP=" + arr(WALK_PRUNE) + ",WD=" + arr(walkDirs) + ",WN=" + arr(names) + ",WPAIR=" + arr(DIR_PAIRS) + ";" +
            "function walkClean(top){let st;try{st=fs.statSync(top)}catch(e){return true}if(!st.isDirectory())return true;" +
            "let n=0;const q=[[top,0]];while(q.length){const [d,dep]=q.pop();let es;try{es=fs.readdirSync(d,{withFileTypes:true})}catch(e){return false}" +
            "for(const e of es){if(++n>20000)return false;const p=d+\"/\"+e.name;if(WP.includes(e.name))continue;" +
            "if(e.isSymbolicLink()){try{if(isSecret(fs.realpathSync(p)))return false}catch(x){return false}continue}" +
            "if(WN.some(r=>new RegExp(r).test(e.name)))return false;const j=p+\"/\";if(WPAIR.some(x=>j.includes(\"/\"+x+\"/\")))return false;" +
            "if(e.isDirectory()){if(WD.includes(e.name))return false;if(dep+1>=" + WALK_DEPTH + ")return false;q.push([p,dep+1])}}}return true}"
    }

    /** The POSIX sh `is_secret` function, generated from the same lists (agy's hook). */
    fun shellFunction(): String = buildString {
        append("is_secret() {\n")
        append("  case \"/\$1/\" in ")
        append((DIRS.map { "*/$it/*" } + DIR_PAIRS.map { "*/$it/*" }).joinToString("|"))
        append(") return 0;; esac\n")
        append("  case \"\$1/\" in ")
        append(PREFIXES.joinToString("|") { "$it*" })
        append(") return 0;; esac\n")
        append("  b=\"\${1##*/}\"\n")
        append("  case \"\$b\" in ")
        append(NAMES.joinToString("|"))
        append(") return 0;; esac\n")
        append("  return 1\n")
        append("}")
    }

    /** The same check as a JavaScript function `isSecret(p)` (Claude Code's hook runs it under Node). No `'` inside. */
    fun jsFunction(): String {
        fun arr(l: List<String>) = l.joinToString(",", "[", "]") { org.json.JSONObject.quote(it) }
        val names = NAMES.map { "^" + it.split('*').joinToString(".*") { s -> s.replace(".", "[.]") } + "$" }
        return "function isSecret(p){if(p.indexOf(String.fromCharCode(92))>=0||p.indexOf(String.fromCharCode(0))>=0)return true;" +
            "const parts=p.split(\"/\").filter(x=>x&&x!==\".\");const D=" + arr(DIRS) + ";if(parts.some(x=>D.includes(x)))return true;" +
            "const j=\"/\"+parts.join(\"/\")+\"/\";const P=" + arr(DIR_PAIRS) + ";if(P.some(x=>j.includes(\"/\"+x+\"/\")))return true;" +
            "const X=" + arr(PREFIXES) + ";if(p.startsWith(\"/\")&&X.some(x=>j.startsWith(x)))return true;" +
            "const b=parts.length?parts[parts.length-1]:\"\";const N=" + arr(names) + ";return N.some(r=>new RegExp(r).test(b));}"
    }
}
