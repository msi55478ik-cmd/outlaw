package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.fs.Args
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.5 item 10a (Omarchy pick: confinement). Each project is the agent's scope: its folder, plus the web hosts the
 * person allowed. A call that reaches outside — a file path out of the project, a URL to another host, a shell line that
 * names either — is ALWAYS asked, even in Auto and even for a read ([ToolGate] `scope`); inside, nothing changes.
 * Shown on the agent page (« Périmètre »). Pure; [ScopeStore] keeps the hosts per project.
 */
data class AgentScope(
    val confined: Boolean = true,
    val hosts: List<String> = emptyList(),
    /**
     * 0.2.6 item 1: the run's folder inside the project when the agent works in its own copy (`.outlaw/copies/<nom>`,
     * [com.jarves.mh.outlaw.agents.AgentCopies]); a path elsewhere in the project is outside too. Never saved: per run.
     */
    val root: String? = null,
) {
    /** github.com allows github.com and api.github.com; « *.npmjs.org » the same. */
    fun hostAllowed(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return hosts.any { raw ->
            val a = raw.lowercase().trim().removePrefix("*.").removePrefix("https://").removePrefix("http://").trimEnd('/')
            a.isNotEmpty() && (h == a || h.endsWith(".$a"))
        }
    }

    /** A project-relative path inside [root] (always true without a copy). */
    private fun inRoot(rel: String): Boolean {
        val r = root?.trim('/') ?: return true
        val p = rel.trim('/')
        return p == r || p.startsWith("$r/")
    }

    /** Why [call] reaches outside this scope (the first thing found), or null when it stays inside. */
    fun outside(call: ToolCall, context: ToolContext): String? {
        if (!confined) return null
        val args = Args.parse(call.argumentsJson) ?: return null
        val paths = listOfNotNull(args.str("file_path"), args.str("path")) + args.strList("paths").orEmpty()
        paths.firstOrNull { p -> PermissionRules.canonicalRel(p, context.hostWorkspace, context.guestWorkspace).let { rel -> rel == null || !inRoot(rel) } }?.let { return it.trim() }
        args.str("url")?.let { u -> PermissionRules.hostOf(u)?.let { h -> if (!hostAllowed(h)) return h } }
        args.str("command")?.let { c -> shellOutside(c, context.guestWorkspace)?.let { return it } }
        return null
    }

    /**
     * 0.2.5 ROOT STEER 6: the same scope for a command-line engine's hook call ([args] as the engine sent them, [guestRoot]
     * the project's folder in the Linux space): a path out of the project into the person's data, the phone's storage or
     * another project, a URL to a host not allowed, or a shell line naming either. The system's folders (/usr, /tmp…) stay
     * free, as for the shell. Null when inside or not confined.
     */
    fun cliOutside(args: JSONObject, guestRoot: String): String? {
        if (!confined) return null
        val root = guestRoot.trimEnd('/')
        val cwd = CLI_CWD_KEYS.firstNotNullOfOrNull { k -> args.optString(k, "").takeIf { it.isNotBlank() } } ?: root
        val raw = CLI_PATH_KEYS.mapNotNull { k -> args.optString(k, "").takeIf { it.isNotBlank() } } +
            (args.optJSONArray("paths")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } } }.orEmpty())
        raw.forEach { p ->
            val abs = com.jarves.mh.hooks.ApprovalPolicy.norm(p, cwd)
            val inside = abs == root || abs.startsWith("$root/")
            if (!inside && CLI_PRIVATE_ROOTS.any { r -> abs == r || abs.startsWith("$r/") }) return abs
        }
        CLI_URL_KEYS.forEach { k -> args.optString(k, "").takeIf { it.isNotBlank() }?.let { u -> PermissionRules.hostOf(u)?.let { h -> if (!hostAllowed(h)) return h } } }
        CLI_COMMAND_KEYS.forEach { k -> args.optString(k, "").takeIf { it.isNotBlank() }?.let { c -> shellOutside(c, root)?.let { return it } } }
        return null
    }

    /** A URL to a host not allowed, or a path into the person's own data outside the project, in a shell line. */
    fun shellOutside(command: String, guestWorkspace: String): String? {
        URL.findAll(command).forEach { m -> val h = m.groupValues[1].lowercase(); if (!hostAllowed(h)) return h }
        val ws = guestWorkspace.trimEnd('/')
        PRIVATE_PATH.findAll(command).forEach { m ->
            val p = m.groupValues[1]
            if (ws.isEmpty() || !(p == ws || p.startsWith("$ws/"))) return p
        }
        return null
    }

    companion object {
        private val URL = Regex("""\b(?:https?|wss?|ftp)://(?:[^@/\s'"]*@)?([A-Za-z0-9.-]+)""")
        /** Where the person's own data lives outside a project (the system's /usr, /bin, /tmp stay free to read and run). */
        private val PRIVATE_PATH = Regex("""(?<![\w./-])((?:/sdcard|/storage|/data|/root|/home|~)(?:/[^\s'";|&><)]*)?)""")

        private val CLI_PATH_KEYS = listOf(
            "file_path", "filePath", "path", "Path", "notebook_path", "absolute_path", "AbsolutePath", "TargetFile", "target_file",
            "DirectoryPath", "SearchPath", "dir_path", "directory",
        )
        private val CLI_CWD_KEYS = listOf("cwd", "Cwd", "workdir", "WorkingDirectory")
        private val CLI_URL_KEYS = listOf("url", "Url", "URL", "uri")
        private val CLI_COMMAND_KEYS = listOf("command", "Command", "CommandLine", "commandLine", "cmd")
        /** Where a command-line engine's path is outside: other projects, the person's homes, the phone's storage. */
        private val CLI_PRIVATE_ROOTS = listOf("/workspace", "/root", "/home", "/sdcard", "/storage", "/data", "/mnt")

        fun toJson(s: AgentScope): JSONObject = JSONObject().put("confined", s.confined).put("hosts", JSONArray(s.hosts))
        fun fromJson(o: JSONObject?): AgentScope = if (o == null) AgentScope() else AgentScope(
            o.optBoolean("confined", true),
            o.optJSONArray("hosts")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty(),
        )
    }
}

/** The scope of each project, in one JSON file; a project never set is confined with no host. */
class ScopeStore(private val file: File) {
    @Volatile private var all: Map<String, AgentScope> = load()

    fun get(projectId: String): AgentScope = all[projectId] ?: AgentScope()

    @Synchronized fun set(projectId: String, scope: AgentScope) {
        all = all + (projectId to scope)
        runCatching {
            file.parentFile?.mkdirs()
            val o = JSONObject(); all.forEach { (k, v) -> o.put(k, AgentScope.toJson(v)) }
            val tmp = File(file.parentFile, file.name + ".tmp"); tmp.writeText(o.toString()); tmp.renameTo(file)
        }
    }

    private fun load(): Map<String, AgentScope> = runCatching {
        val o = JSONObject(file.readText()); o.keys().asSequence().associateWith { AgentScope.fromJson(o.optJSONObject(it)) }
    }.getOrDefault(emptyMap())
}

/** The app's store (set by the engine wiring), read by each native run's gate. */
object AgentScopes {
    @Volatile var store: ScopeStore? = null
}
