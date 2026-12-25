package com.jarves.mh.mcp

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * beta2 (Guest 2026-10-24): registers REA (morluto/rea, MIT, `rea-agents` on npm) as an MCP server for every engine
 * whose home exists in the Linux root, in the exact shape `rea doctor` 6.7.0 calls « aligned », so a fresh doctor
 * reports no `config_drift`.
 *
 * What doctor checks (rea src/application/ClientRegistrationStatus.ts `registrationAligned`, ClientRegistrationIdentity.ts):
 *  - the launcher is REA's own entry point AND absolute: `[/abs/path/rea, "mcp"]` (or `[/abs/node, /abs/rea.mjs, "mcp"]`,
 *    or the exact pinned `npx -y rea-agents@<running version> mcp`). A bare `rea mcp` is « owned » but STALE (it depends
 *    on the client's PATH) — the usual drift;
 *  - the server is enabled; DeepSeek Harness: `serverName: rea`, `transport: stdio`, exactly one root insertion of
 *    `@deepseek-ai/dsh-mcp-client` with id `rea-mcp` (docs/client-configuration.md « DeepSeek Harness »).
 *
 * Environment: `REA_MCP_INPUT_SCHEMA_PROFILE=compact` is added only when the entry carries no choice; a stored choice
 * (`full` or `compact`) and every other env key the person set are kept, as `rea setup` does (installation.md). No other
 * value is ever written into the entry: no token, no key, nothing copied from another server.
 *
 * Idempotent: a file whose REA entry is already the planned one is not rewritten ([patchJson] / [patchDsh] return null).
 * Unknown keys, other servers and (for the YAML) other patches and comments are preserved.
 */
object ReaRegistration {
    const val SERVER = "rea"
    const val PROFILE_KEY = "REA_MCP_INPUT_SCHEMA_PROFILE"
    const val PROFILE_COMPACT = "compact"
    const val DSH_ENTRY_ID = "rea-mcp"
    const val DSH_CLIENT_PACKAGE = "@deepseek-ai/dsh-mcp-client"

    /**
     * Where `npm install -g rea-agents` puts the `rea` launcher in Outlaw's root (Node lives in /usr/local/lib/nodejs,
     * so its global bin comes first), as guest paths. The first that exists is registered.
     */
    val LAUNCHER_CANDIDATES = listOf(
        "/usr/local/lib/nodejs/bin/rea",
        "/usr/local/bin/rea",
        "/usr/bin/rea",
        "/root/.npm-global/bin/rea",
    )

    /** ARM64-portable REA commands (pure JS, no Ghidra/IDA/Hopper/JDK) the engines' tool guidance points to first. */
    val PORTABLE_COMMANDS = listOf("analyze-javascript-application", "decode-android-resources", "inspect-android-package")

    enum class Format { JSON_MCP_SERVERS, CLAUDE_JSON, DSH_CORDIS }

    /** One engine registration: [markerDir] (guest path) existing means the engine is there and doctor audits it. */
    data class Target(val client: String, val configPath: String, val markerDir: String, val format: Format)

    /** The four files `rea doctor` flagged on Guest's phone (Antigravity, Claude Code, DeepSeek Harness, Gemini CLI). */
    val TARGETS = listOf(
        Target("antigravity", "/root/.gemini/config/mcp_config.json", "/root/.gemini/config", Format.JSON_MCP_SERVERS),
        Target("claude_code", "/root/.claude.json", "/root/.claude", Format.CLAUDE_JSON),
        Target("dsh", "/root/.dsh/cordis.patch.yml", "/root/.dsh", Format.DSH_CORDIS),
        Target("gemini_cli", "/root/.gemini/settings.json", "/root/.gemini", Format.JSON_MCP_SERVERS),
    )

    enum class Outcome { WRITTEN, ALREADY_ALIGNED, ENGINE_ABSENT, UNREADABLE, MANUAL }

    data class Result(val target: Target, val outcome: Outcome, val detail: String = "")

    /** Guest path of the installed `rea` launcher, or null (REA not installed: nothing is registered). */
    fun launcher(rootfs: File): String? = LAUNCHER_CANDIDATES.firstOrNull { guest ->
        val f = File(rootfs, guest.removePrefix("/"))
        // An absolute guest symlink (/usr/local/bin/rea -> /usr/local/lib/...) does not resolve on the host side.
        f.exists() || java.nio.file.Files.isSymbolicLink(f.toPath())
    }

    /** Registers REA for every engine present. Never throws; one [Result] per target. */
    fun ensure(rootfs: File): List<Result> {
        val launcher = launcher(rootfs) ?: return emptyList()
        return TARGETS.map { t ->
            runCatching { ensureOne(rootfs, t, launcher) }
                .getOrElse { Result(t, Outcome.UNREADABLE, it.javaClass.simpleName) }
        }
    }

    private fun ensureOne(rootfs: File, t: Target, launcher: String): Result {
        if (!File(rootfs, t.markerDir.removePrefix("/")).isDirectory) return Result(t, Outcome.ENGINE_ABSENT)
        val file = File(rootfs, t.configPath.removePrefix("/"))
        val old = if (file.isFile) file.readText() else null
        val next = when (t.format) {
            Format.JSON_MCP_SERVERS -> patchJson(old, launcher, claude = false)
            Format.CLAUDE_JSON -> patchJson(old, launcher, claude = true)
            Format.DSH_CORDIS -> patchDsh(old, launcher)
        }
        return when (next) {
            Patch.Same -> Result(t, Outcome.ALREADY_ALIGNED)
            is Patch.Refused -> Result(t, if (next.unreadable) Outcome.UNREADABLE else Outcome.MANUAL, next.why)
            is Patch.Text -> { writeAtomically(file, next.text); Result(t, Outcome.WRITTEN) }
        }
    }

    sealed interface Patch {
        data object Same : Patch
        data class Text(val text: String) : Patch
        data class Refused(val why: String, val unreadable: Boolean = true) : Patch
    }

    /** The planned env: the person's keys kept as they are, the compact profile added only when no choice is stored. */
    fun plannedEnv(existing: Map<String, String>): LinkedHashMap<String, String> {
        val env = LinkedHashMap(existing)
        if (env[PROFILE_KEY].isNullOrBlank()) env[PROFILE_KEY] = PROFILE_COMPACT
        return env
    }

    /**
     * `mcpServers.rea` in a JSON client file (Antigravity mcp_config.json, Gemini CLI settings.json, Claude ~/.claude.json).
     * Every other key of the file and of the REA entry is kept. A file that is not strict JSON is left alone (Refused).
     */
    fun patchJson(text: String?, launcher: String, claude: Boolean): Patch {
        val root = if (text.isNullOrBlank()) JSONObject() else runCatching { JSONObject(text) }.getOrNull()
            ?: return Patch.Refused("not strict JSON")
        val servers = root.optJSONObject("mcpServers") ?: JSONObject().also {
            if (root.has("mcpServers")) return Patch.Refused("mcpServers is not an object")
        }
        val existing = servers.optJSONObject(SERVER)
        if (servers.has(SERVER) && existing == null) return Patch.Refused("mcpServers.rea is not an object")
        val entry = JSONObject(existing?.toString() ?: "{}")
        val envIn = entry.optJSONObject("env")
        if (entry.has("env") && envIn == null) return Patch.Refused("rea env is not an object", unreadable = false)
        if (claude) entry.put("type", "stdio")
        entry.put("command", launcher)
        entry.put("args", JSONArray(listOf("mcp")))
        // A URL transport left over from a hosted connector would win over command/args in some clients.
        entry.remove("url"); entry.remove("httpUrl"); entry.remove("serverUrl")
        // The person's env keys are kept as they are (values untouched); only a missing/blank profile is filled in.
        val env = JSONObject()
        envIn?.keys()?.forEach { k -> env.put(k, envIn.get(k)) }
        if (env.optString(PROFILE_KEY).isBlank()) env.put(PROFILE_KEY, PROFILE_COMPACT)
        entry.put("env", env)
        if (existing != null && sameJson(existing, entry)) return Patch.Same
        servers.put(SERVER, entry)
        root.put("mcpServers", servers)
        return Patch.Text(root.toString(2) + "\n")
    }

    private fun sameJson(a: JSONObject, b: JSONObject): Boolean = canonical(a) == canonical(b)

    private fun canonical(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { k -> JSONObject.quote(k) + ":" + canonical(v.opt(k)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.opt(it)) }
        is String -> JSONObject.quote(v)
        null, JSONObject.NULL -> "null"
        else -> v.toString()
    }

    // ---- DeepSeek Harness: a Cordis YAML patch sequence (no YAML library: line-level edit of the one REA item). ----

    private val ID_LINE = Regex("""^\s*(?:-\s+)?id:\s*["']?""" + Regex.escape(DSH_ENTRY_ID) + """["']?\s*(#.*)?$""")
    private val ANY_ID_LINE = Regex("""^\s*(?:-\s+)?id:\s*\S""")

    /** The REA root item, as `rea setup --client dsh` writes it (docs/client-configuration.md). */
    fun dshBlock(launcher: String, env: Map<String, String>): String = buildString {
        append("- insert:\n")
        append("    - id: ").append(DSH_ENTRY_ID).append('\n')
        append("      name: \"").append(DSH_CLIENT_PACKAGE).append("\"\n")
        append("      config:\n")
        append("        serverName: rea\n")
        append("        transport: stdio\n")
        append("        command: ").append(yamlScalar(launcher)).append('\n')
        append("        args: [mcp]\n")
        if (env.isNotEmpty()) {
            append("        env:\n")
            env.forEach { (k, v) -> append("          ").append(k).append(": ").append(v).append('\n') }
        }
    }

    /** Plain scalars stay plain (paths); anything YAML could misread is double-quoted. */
    private fun yamlScalar(s: String): String =
        if (Regex("""^[A-Za-z0-9_./@+-]+$""").matches(s)) s else "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /**
     * Appends or replaces the REA root item in `~/.dsh/cordis.patch.yml`, keeping every other patch and comment.
     * The person's env lines inside the old REA item (including `!!js` expressions) are kept verbatim; the compact
     * profile is added only when absent. An item that groups REA with other insertions is not edited (MANUAL).
     */
    fun patchDsh(text: String?, launcher: String): Patch {
        val lines = text?.lines()?.let { if (it.lastOrNull() == "") it.dropLast(1) else it }.orEmpty()
        // Root items start with "- " at column 0; everything before the first one is a header.
        val starts = lines.indices.filter { lines[it].startsWith("- ") || lines[it] == "-" }
        val hasRea = lines.indexOfFirst { ID_LINE.matches(it) }
        if (hasRea >= 0 && starts.none { it <= hasRea }) return Patch.Refused("REA entry outside a root item", unreadable = false)
        if (hasRea < 0) {
            if (lines.isNotEmpty() && starts.isEmpty() && lines.any { it.isNotBlank() && !it.trimStart().startsWith("#") }) {
                return Patch.Refused("cordis.patch.yml is not a patch sequence", unreadable = false)
            }
            val block = dshBlock(launcher, plannedEnv(emptyMap()))
            val head = if (lines.isEmpty()) "" else lines.joinToString("\n") + "\n"
            return Patch.Text(head + block)
        }
        val start = starts.last { it <= hasRea }
        val end = starts.firstOrNull { it > start } ?: lines.size
        var itemEnd = end
        // Trailing comments/blank lines before the next item belong to the gap, not to the REA item.
        while (itemEnd - 1 > hasRea && (lines[itemEnd - 1].isBlank() || lines[itemEnd - 1].trimStart().startsWith("#")) &&
            !lines[itemEnd - 1].startsWith(" ")) itemEnd--
        val item = lines.subList(start, itemEnd)
        if (item.count { ANY_ID_LINE.containsMatchIn(it) } != 1) return Patch.Refused("REA shares its insert with other entries", unreadable = false)
        val env = LinkedHashMap<String, String>()
        val envAt = item.indexOfFirst { it.trimStart() == "env:" }
        if (envAt >= 0) {
            val indent = item[envAt].length - item[envAt].trimStart().length
            for (l in item.drop(envAt + 1)) {
                val li = l.length - l.trimStart().length
                if (l.isBlank()) continue
                if (li <= indent) break
                val k = l.trim().substringBefore(':').trim()
                if (k.isNotEmpty() && !k.startsWith("#") && l.contains(':')) env[k] = l.trim().substringAfter(':').trim()
            }
        }
        if (env[PROFILE_KEY].isNullOrBlank()) env[PROFILE_KEY] = PROFILE_COMPACT
        val block = dshBlock(launcher, env).trimEnd('\n').lines()
        if (block == item) return Patch.Same
        val out = lines.subList(0, start) + block + lines.subList(itemEnd, lines.size)
        return Patch.Text(out.joinToString("\n") + "\n")
    }

    /** Temp file + rename in the same folder; owner-only like the clients' own files. */
    private fun writeAtomically(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "." + file.name + ".outlaw-rea.tmp")
        tmp.writeText(text)
        tmp.setReadable(false, false); tmp.setReadable(true, true); tmp.setWritable(false, false); tmp.setWritable(true, true)
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
    }

    /** One line for the engines' tool guidance (the native engine's system prompt / skills), no paths. */
    fun toolGuidance(): String =
        "REA (MCP server `rea`) on this ARM64 phone: prefer " + PORTABLE_COMMANDS.joinToString(", ") +
            "; Ghidra/IDA/Hopper/JADX-backed tools need engines that are not installed here."
}
