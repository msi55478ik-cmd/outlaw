package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.ApprovalKind
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Scope 27 + 9 / MASTER_SPEC 7.6-7.7 — what a repository brings: skills (`.outlaw/skills/<n>/SKILL.md`,
 * `.claude/skills`), custom agents (`.outlaw/agents/<…>.md`), hooks (`.outlaw/hooks.json`: PreTool/PostTool/Stop may DENY
 * or ADD CONTEXT, never allow) and plugins (`.outlaw/plugins/<n>/plugin.json` or `.claude-plugin/plugin.json`: a bundle
 * of those + MCP servers), installed DISABLED until the person approves that exact manifest (sha-256).
 */
class RepoExtensions(
    private val stateDir: File,
    /** F4: the global skills root (skills in its .outlaw/skills), offered in every project and in a chat with no project. */
    private val globalSkillsRoot: File? = null,
    /**
     * v24 (Codex skill roots): the Linux home on the phone, as a host folder — the person's own `~/.agents/skills` and
     * `~/.codex/skills` (where Codex and its skill installer put skills) are offered in every project.
     */
    private val guestHome: (() -> File?)? = null,
    /** v24: the skills that ship with Outlaw (Codex's bundled samples), offered last: any other skill of the same name wins. */
    private val systemSkillsRoot: (() -> File?)? = null,
) {
    data class Skill(
        val name: String,
        val description: String,
        val file: File,
        val source: String,
        /** Codex `agents/openai.yaml` `policy.allow_implicit_invocation`: false = used only when the person names it. */
        val implicit: Boolean = true,
    ) {
        /** The skill's folder: its SKILL.md's relative paths (references/, scripts/, assets/) resolve from here. */
        val dir: File get() = file.parentFile ?: file
    }
    data class RepoAgent(val name: String, val description: String, val prompt: String, val tools: List<String>, val model: String?)
    data class HookRule(val event: String, val matcher: Regex, val deny: Regex?, val context: String?, val reason: String?)
    data class Plugin(
        val name: String, val version: String, val description: String, val dir: File, val sha256: String, val approved: Boolean, val mcpServers: List<String>,
        /** PB1-2: the approval key — this project's plugin dir + name, so an approval never carries to another project. */
        val approvalKey: String = "",
    )

    private val approvals = File(stateDir, "plugins-approved.json")

    fun plugins(root: File): List<Plugin> {
        val dirs = File(root, ".outlaw/plugins").listFiles { f -> f.isDirectory }?.toList().orEmpty()
        val approved = approvedMap()
        return dirs.mapNotNull { d ->
            val mf = listOf(File(d, "plugin.json"), File(d, ".claude-plugin/plugin.json")).firstOrNull { it.isFile } ?: return@mapNotNull null
            val text = runCatching { mf.readText() }.getOrNull() ?: return@mapNotNull null
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return@mapNotNull null
            // PB1-2 (RV-H8 SHOULD 3): the approval covers the WHOLE plugin tree (skills, agents, hooks, MCP…), not only the
            // manifest, and is keyed by this project's plugin dir: a change anywhere in the plugin, or the same plugin in
            // another project, is disabled until the person approves it there.
            val sha = treeSha256(d) ?: return@mapNotNull null
            val name = o.optString("name").ifBlank { d.name }
            val key = approvalKey(d, name)
            val mcp = o.optJSONObject("mcpServers")?.keys()?.asSequence()?.toList().orEmpty()
            // PB1c (RV-PB1 MUST): the tree hash cannot see through a symlink, so a plugin reached through one or holding one
            // is never approved (shown as needing approval every time), like AgentImport refusing links.
            Plugin(name, o.optString("version", "0"), o.optString("description"), d, sha, !containsSymlink(d) && approved[key] == sha, mcp, key)
        }.sortedBy { it.name }
    }

    /** The person's approval of one plugin manifest; a changed manifest is disabled again until re-approved. */
    fun approve(plugin: Plugin) {
        // PB1c (RV-PB1 MUST): an approval of a plugin reached through or holding a symlink is never persisted.
        if (containsSymlink(plugin.dir)) return
        val key = plugin.approvalKey.ifBlank { approvalKey(plugin.dir, plugin.name) }
        writeApproved(approvedMap() + (key to plugin.sha256))
    }

    /** Revokes this plugin's approval in every project (and any legacy name-only entry): revoking more is the safe side. */
    fun revoke(name: String) = writeApproved(approvedMap().filterKeys { it != name && it.substringAfterLast(KEY_SEP) != name })

    /** Roots whose extensions apply: the project, then every APPROVED plugin. */
    fun roots(root: File): List<Pair<File, String>> = listOf(root to "projet") + plugins(root).filter { it.approved }.map { it.dir to "plugin ${it.name}" }

    fun skills(root: File): List<Skill> {
        val out = LinkedHashMap<String, Skill>()
        fun scan(base: File, src: String, inside: File? = null) {
            // RV-v24 MUST 1: a skills folder linked out of its project is not the project's.
            if (inside != null && !within(base, inside)) return
            val canonicalBase = runCatching { base.canonicalFile }.getOrNull() ?: return
            skillDirs(base).forEach { d ->
            val f = File(d, "SKILL.md")
            // RV-v24 MUST 1: a SKILL.md that is a link, or that resolves out of its skills folder, is never read (Codex's
            // walk leaves file links out too).
            if (!skillFileSafe(f, canonicalBase)) return@forEach
            val parsed = SkillFrontMatter.parse(readSkill(f), d.name) ?: return@forEach
            val name = Commands.slug(parsed.name)
            if (name.isNotEmpty() && name !in out) out[name] = Skill(name, parsed.description, f, src, SkillFrontMatter.allowsImplicit(d))
            }
        }
        for ((r, src) in roots(root)) {
            // v24: `.agents/skills` (the open Agent Skills layout Codex reads in a repository) and `.codex/skills` too.
            val bases = if (r == root) PROJECT_SKILL_DIRS.map { File(r, it) } else listOf(File(r, "skills"), File(r, ".outlaw/skills"))
            bases.forEach { scan(it, src, inside = r) }
        }
        // F4: the global skills come after the project's: a project's own skill of the same name wins.
        globalSkillsRoot?.let { g -> scan(File(g, ".outlaw/skills"), GLOBAL_SOURCE) }
        // v24: the person's own skills in the phone's Linux home, then the ones Outlaw ships (Codex's samples).
        runCatching { guestHome?.invoke() }.getOrNull()?.let { home -> USER_SKILL_DIRS.forEach { scan(File(home, it), USER_SOURCE) } }
        runCatching { systemSkillsRoot?.invoke() }.getOrNull()?.let { scan(it, SYSTEM_SOURCE) }
        return out.values.toList()
    }

    fun agents(root: File): List<RepoAgent> = roots(root).flatMap { (r, _) ->
        listOf(File(r, ".outlaw/agents"), File(r, "agents")).flatMap { d -> d.listFiles { f -> f.isFile && f.name.endsWith(".md") }?.sortedBy { it.name }.orEmpty() }
    }.mapNotNull { f ->
        val (front, body) = Commands.frontMatter(runCatching { f.readText() }.getOrDefault(""))
        if (body.isBlank()) return@mapNotNull null
        RepoAgent(
            Commands.slug(front["name"] ?: f.nameWithoutExtension),
            front["description"].orEmpty(),
            body.trim(),
            front["tools"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            front["model"] ?: front["profile"],
        )
    }.distinctBy { it.name }

    fun hooks(root: File): List<HookRule> = roots(root).flatMap { (r, _) ->
        val f = listOf(File(r, ".outlaw/hooks.json"), File(r, "hooks.json")).firstOrNull { it.isFile } ?: return@flatMap emptyList()
        val o = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return@flatMap emptyList()
        listOf("PreTool", "PostTool", "Stop").flatMap { ev ->
            val arr = o.optJSONArray(ev) ?: return@flatMap emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val h = arr.optJSONObject(i) ?: return@mapNotNull null
                val m = runCatching { Regex(glob(h.optString("matcher", "*"))) }.getOrNull() ?: return@mapNotNull null
                val deny = h.optString("deny").takeIf { it.isNotBlank() }?.let { runCatching { Regex(it) }.getOrNull() }
                HookRule(ev, m, deny, h.optString("context").takeIf { it.isNotBlank() }, h.optString("reason").takeIf { it.isNotBlank() })
            }
        }
    }

    /**
     * Where [f] is for the agent's shell: under the project → the project's Linux path; under the Linux home → `/root/…`;
     * otherwise (global or bundled skills kept in the app's own files) null.
     */
    fun guestPath(f: File, hostWorkspace: File, guestWorkspace: String): String? = runCatching {
        val real = f.canonicalFile
        val ws = hostWorkspace.canonicalFile
        if (real.path.startsWith(ws.path + File.separator)) return guestWorkspace.trimEnd('/') + "/" + real.relativeTo(ws).path.replace(File.separatorChar, '/')
        val home = guestHome?.invoke()?.canonicalFile ?: return null
        if (real.path.startsWith(home.path + File.separator)) "/root/" + real.relativeTo(home).path.replace(File.separatorChar, '/') else null
    }.getOrNull()

    /** The block the first prompt of a run gets: the skills and agents this repo offers (names + one line each). */
    fun catalogue(root: File): String? {
        val s = skills(root).filter { it.implicit }
        val a = agents(root)
        if (s.isEmpty() && a.isEmpty()) return null
        // RV-v24 SHOULD 9: the skill lines stay under Codex's catalogue budget (8 000 bytes); the rest is named, not listed.
        var budget = MAX_CATALOGUE_BYTES
        var dropped = 0
        fun StringBuilder.skillLine(sk: Skill) {
            val line = "- " + sk.name + ": " + sk.description.take(MAX_CATALOGUE_DESC) + "\n"
            if (line.toByteArray().size > budget) { dropped++; return }
            budget -= line.toByteArray().size
            append(line)
        }
        return buildString {
            append("<repo_extensions>\n")
            val own = s.filter { it.source != GLOBAL_SOURCE && it.source != USER_SOURCE && it.source != SYSTEM_SOURCE }
            val global = s.filter { it.source == GLOBAL_SOURCE || it.source == USER_SOURCE }
            val system = s.filter { it.source == SYSTEM_SOURCE }
            if (own.isNotEmpty()) {
                append("Skills of this project (load one with the `skill` tool before following it):\n")
                own.forEach { skillLine(it) }
            }
            if (global.isNotEmpty()) {
                append("Your global skills, for every conversation (load one with the `skill` tool before following it):\n")
                global.forEach { skillLine(it) }
            }
            if (system.isNotEmpty()) {
                append("Skills that ship with Outlaw (load one with the `skill` tool before following it):\n")
                system.forEach { skillLine(it) }
            }
            if (dropped > 0) append("(").append(dropped).append(" more skills are not listed here; load one with the `skill` tool by its name.)\n")
            if (s.isNotEmpty()) append(HOW_TO_USE_SKILLS).append('\n')
            if (a.isNotEmpty()) {
                append("Custom agents of this project (delegate with spawn_agent role=worker and the agent's instructions):\n")
                a.forEach { append("- ").append(it.name).append(": ").append(it.description.take(MAX_CATALOGUE_DESC)).append('\n') }
            }
            append("</repo_extensions>")
        }
    }

    private fun approvedMap(): Map<String, String> = runCatching {
        val o = JSONObject(approvals.readText())
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    private fun writeApproved(m: Map<String, String>) {
        stateDir.mkdirs()
        val tmp = File(stateDir, ".plugins-approved.tmp")
        tmp.writeText(JSONObject(m).toString())
        tmp.renameTo(approvals)
    }

    companion object {
        /** F4: [Skill.source] of a global skill. */
        const val GLOBAL_SOURCE = "global"
        /** v24: [Skill.source] of a skill in the phone's Linux home (`~/.agents/skills`, `~/.codex/skills`). */
        const val USER_SOURCE = "user"
        /** v24: [Skill.source] of a skill that ships with Outlaw. */
        const val SYSTEM_SOURCE = "system"
        /** v24: where a project keeps skills, in precedence order (Outlaw's, Agent Skills/Codex's, Codex's, Claude's). */
        val PROJECT_SKILL_DIRS = listOf(".outlaw/skills", ".agents/skills", ".codex/skills", ".claude/skills")
        /** v24: the person's own skill folders in the Linux home (Codex: `~/.agents/skills`, then `$CODEX_HOME/skills`). */
        val USER_SKILL_DIRS = listOf(".agents/skills", ".codex/skills")
        /** Codex's discovery bounds (codex-rs/ext/skills/src/loader: MAX_SCAN_DEPTH 6, 2 000 folders per root). */
        private const val MAX_SCAN_DEPTH = 6
        private const val MAX_SKILL_DIRS = 2_000

        /**
         * Codex-style discovery under one root: every folder holding a SKILL.md, up to [MAX_SCAN_DEPTH] levels down,
         * hidden folders below the root skipped, a skill's own subfolders not searched (they are its resources), and a
         * symlinked folder never entered. Sorted by path, so the first of two same-named skills is stable.
         */
        /** At most this much of a SKILL.md is read (Codex reads skills whole; a phone reads a bounded head). */
        const val MAX_SKILL_BYTES = 64 * 1024
        /** RV-v24 SHOULD 6: one catalogue line stays short (Codex caps the whole catalogue too). */
        const val MAX_CATALOGUE_DESC = 240
        const val MAX_CATALOGUE_BYTES = 8_000

        /** The head of a skill file, never more than [MAX_SKILL_BYTES]. */
        fun readSkill(f: File): String = runCatching { String(com.jarves.mh.outlaw.context.OutlawMemoryFile.readHead(f, MAX_SKILL_BYTES), Charsets.UTF_8) }.getOrNull().orEmpty()

        /** A real SKILL.md (not a link) whose canonical path stays inside [canonicalBase]. */
        fun skillFileSafe(f: File, canonicalBase: File): Boolean = runCatching {
            f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath()) && f.canonicalFile.path.startsWith(canonicalBase.path + File.separator)
        }.getOrDefault(false)

        /** [f] (which may not exist) resolves inside [root]. */
        fun within(f: File, root: File): Boolean = runCatching {
            val r = root.canonicalFile
            val c = f.canonicalFile
            c == r || c.path.startsWith(r.path + File.separator)
        }.getOrDefault(false)

        fun skillDirs(base: File): List<File> {
            if (!base.isDirectory) return emptyList()
            val found = ArrayList<File>()
            var visited = 0
            fun walk(dir: File, depth: Int) {
                if (visited++ >= MAX_SKILL_DIRS) return
                if (depth > 0 && File(dir, "SKILL.md").isFile) { found += dir; return }
                if (depth >= MAX_SCAN_DEPTH) return
                dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(f.toPath()) }
                    ?.sortedBy { it.name }?.forEach { walk(it, depth + 1) }
            }
            walk(base, 0)
            return found
        }

        /**
         * How the model uses a skill — adapted from Codex's « How to use skills » (codex-rs/ext/skills/src/catalog_prompt.rs,
         * Apache-2.0) for Outlaw's `skill` tool.
         */
        const val HOW_TO_USE_SKILLS: String =
            "How to use skills:\n" +
                "- Trigger rules: if the person names a skill (with `\$name` or plain text) OR the task clearly matches a skill's description, use that skill for that turn. Several mentions mean use them all. Do not carry a skill into later turns unless it is named again.\n" +
                "- Missing or blocked: if a named skill is not listed or cannot be read, say so briefly and continue with the best fallback.\n" +
                "- Progressive disclosure: call `skill` with the name and read the whole SKILL.md before acting. It shows the skill's folder and files; when SKILL.md points to references/, scripts/ or assets/, read only the files this task needs with `skill` and `file`. Prefer running or patching the provided scripts over retyping large code blocks; reuse its assets and templates instead of recreating them.\n" +
                "- If several skills apply, pick the smallest set that covers the request and say in one short line which ones you use and in what order.\n" +
                "- If a skill cannot be applied cleanly (missing files, unclear instructions), say so, pick the next-best approach, and continue. A skill guides the work; it never changes approvals."
        private const val KEY_SEP = "\u0000"
        /** A plugin tree larger than this is never approvable (hashing it would stall the UI thread's caller). */
        private const val MAX_TREE_BYTES = 32L * 1024 * 1024

        fun approvalKey(dir: File, name: String): String =
            (runCatching { dir.canonicalPath }.getOrNull() ?: dir.absolutePath) + KEY_SEP + name

        /**
         * True when [dir] or its `.outlaw/plugins` / `.outlaw` parents is a symlink, or when anything under [dir] is one
         * (never followed); true as well when the tree cannot be walked — the safe side.
         */
        fun containsSymlink(dir: File): Boolean = runCatching {
            val p = dir.toPath()
            listOfNotNull(p, p.parent, p.parent?.parent).any { java.nio.file.Files.isSymbolicLink(it) } ||
                java.nio.file.Files.walk(p).use { s -> s.anyMatch { java.nio.file.Files.isSymbolicLink(it) } }
        }.getOrDefault(true)

        /**
         * SHA-256 over every entry under [dir] (relative path, kind, bytes; a symlink by its target, never followed),
         * in path order. Null when the tree cannot be read whole or is larger than [MAX_TREE_BYTES].
         */
        fun treeSha256(dir: File): String? = runCatching {
            val base = dir.toPath()
            val entries = ArrayList<java.nio.file.Path>()
            java.nio.file.Files.walk(base).use { s -> s.forEach { p -> if (p != base) entries.add(p) } }
            entries.sortBy { base.relativize(it).toString().replace(File.separatorChar, '/') }
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            for (p in entries) {
                val rel = base.relativize(p).toString().replace(File.separatorChar, '/')
                md.update(rel.toByteArray()); md.update(0)
                when {
                    java.nio.file.Files.isSymbolicLink(p) -> { md.update('L'.code.toByte()); md.update(java.nio.file.Files.readSymbolicLink(p).toString().toByteArray()) }
                    java.nio.file.Files.isDirectory(p, java.nio.file.LinkOption.NOFOLLOW_LINKS) -> md.update('D'.code.toByte())
                    else -> {
                        total += java.nio.file.Files.size(p)
                        if (total > MAX_TREE_BYTES) return@runCatching null
                        md.update('F'.code.toByte()); md.update(java.nio.file.Files.readAllBytes(p))
                    }
                }
                md.update(0)
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()

        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        fun glob(g: String): String = if (g == "*" || g.isBlank()) ".*" else g.split('|').joinToString("|") { p -> p.split('*').joinToString(".*") { Regex.escape(it) } }
    }
}

/**
 * `skill(name[, file])` — READ: returns one skill's SKILL.md (project, approved plugin, global, the person's Linux home,
 * or the ones Outlaw ships) in Codex's `<skill>` block with its folder and file list; with `file`, one file of that
 * skill's folder (references/, scripts/, assets/), never outside it — Codex's progressive disclosure.
 */
class SkillTool(private val extensions: RepoExtensions) : Tool {
    override val spec = ToolSpec(
        NAME,
        "Load a skill by name and read its SKILL.md completely before following it. The result lists the skill's files; " +
            "pass `file` (a path relative to the skill's folder, e.g. references/api.md) to read one of them.",
        """{"type":"object","properties":{"name":{"type":"string","description":"The skill's name"},"file":{"type":"string","description":"Optional: a file inside the skill's folder, relative to it"}},"required":["name"]}""",
        ToolAccess.READ,
    )
    override suspend fun preview(call: ToolCall, context: ToolContext) = ApprovalPreview(ApprovalKind.OTHER, "Skill", NAME)
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = runCatching { JSONObject(call.argumentsJson) }.getOrDefault(JSONObject())
        val name = args.optString("name").trim().removePrefix("$")
        val all = extensions.skills(context.hostWorkspace)
        val s = all.firstOrNull { it.name == Commands.slug(name) }
            ?: return ToolOutcome("No skill named '$name'. Available: ${all.joinToString { it.name }.ifEmpty { "none" }}", "Skill introuvable", isError = true)
        val file = args.optString("file").trim()
        if (file.isNotEmpty() && file != "SKILL.md") {
            val f = resolveInside(s.dir, file)
                ?: return ToolOutcome("'$file' is not a file of the skill ${s.name}. Its files: ${files(s.dir).joinToString().ifEmpty { "none" }}", "Fichier de skill introuvable", isError = true)
            val bytes = runCatching { com.jarves.mh.outlaw.context.OutlawMemoryFile.readHead(f, MAX_FILE_BYTES + 1) }.getOrDefault(ByteArray(0))
            if (bytes.any { it == 0.toByte() }) return ToolOutcome("$file is a binary file (${f.length()} bytes); use it from the skill's folder instead of reading it.", "Skill ${s.name} · $file")
            val text = String(bytes.copyOf(minOf(bytes.size, MAX_FILE_BYTES)), Charsets.UTF_8) + if (bytes.size > MAX_FILE_BYTES) "\n[… cut at ${MAX_FILE_BYTES / 1024} kB]" else ""
            return ToolOutcome(text, "Skill ${s.name} · $file")
        }
        val text = RepoExtensions.readSkill(s.file).take(32_000)
        val where = extensions.guestPath(s.file, context.hostWorkspace, context.guestWorkspace)
        val list = files(s.dir).filter { it != "SKILL.md" }
        val body = buildString {
            append("<skill>\n<name>").append(s.name).append("</name>\n<path>")
            append(where ?: "(bundled; read its files with the skill tool)").append("</path>\n")
            if (list.isNotEmpty()) append("<files>").append(list.joinToString(", ")).append("</files>\n")
            append(text.trim()).append("\n</skill>")
        }
        return ToolOutcome(body, "Skill ${s.name}")
    }

    companion object {
        const val NAME = "skill"
        private const val MAX_FILE_BYTES = 64 * 1024
        private const val MAX_LISTED = 60

        /** [rel] inside [dir] (no `..`, no absolute path, no link that resolves outside), or null. */
        fun resolveInside(dir: File, rel: String): File? = runCatching {
            // RV-v24 NIT 4: hidden files (`.env`) are not skill files either.
            if (rel.startsWith("/") || rel.split('/', '\\').any { it == ".." || it.startsWith(".") }) return null
            val base = dir.canonicalFile
            val f = File(dir, rel)
            val real = f.canonicalFile
            if (!real.path.startsWith(base.path + File.separator) || !real.isFile) null else f
        }.getOrNull()

        /** The skill folder's files (relative, sorted), hidden ones and symlinks left out, at most [MAX_LISTED]. */
        fun files(dir: File): List<String> = runCatching {
            // RV-v24 SHOULD 6: a skill holding a venv is not walked whole.
            dir.walkTopDown().maxDepth(4).onEnter { it == dir || (!it.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(it.toPath())) }
                .take(2_000)
                .filter { it.isFile && !it.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                .map { it.relativeTo(dir).path.replace(File.separatorChar, '/') }
                .sorted().take(MAX_LISTED).toList()
        }.getOrDefault(emptyList())
    }
}

/**
 * A repo hook around one tool: PreTool rules can DENY a call (it then never runs) or add context to its result;
 * PostTool rules add context. A hook never allows: the call has already passed the gate (or been refused) before
 * [run], and this wrapper can only stop it.
 */
class RepoHookTool(private val inner: Tool, private val rules: List<RepoExtensions.HookRule>) : Tool, CallAccess {
    override val spec = inner.spec
    override fun accessFor(call: ToolCall) = inner.accessFor(call)
    override suspend fun preview(call: ToolCall, context: ToolContext) = inner.preview(call, context)
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val mine = rules.filter { it.matcher.matches(spec.name) }
        val pre = mine.filter { it.event == "PreTool" }
        pre.firstOrNull { r -> r.deny?.containsMatchIn(call.argumentsJson) == true }?.let { r ->
            return ToolOutcome("Blocked by this project's hook (.outlaw/hooks.json): ${r.reason ?: r.deny?.pattern}. The action did not happen.", "Bloqué par un hook du projet", isError = true)
        }
        val out = inner.run(call, context)
        val extra = (pre + mine.filter { it.event == "PostTool" }).mapNotNull { it.context }
        return if (extra.isEmpty()) out else out.copy(content = out.content + "\n\n[hook] " + extra.joinToString("\n[hook] "))
    }
}

/** HA 68 — import what another agent left in the repo into Outlaw's own layout (copy, never move or delete). */
object AgentImport {
    data class Candidate(val from: String, val to: String, val what: String)

    fun detect(root: File): List<Candidate> {
        val out = ArrayList<Candidate>()
        fun dir(from: String, to: String, what: String) { if (File(root, from).isDirectory) out += Candidate(from, to, what) }
        fun file(from: String, to: String, what: String) { if (File(root, from).isFile) out += Candidate(from, to, what) }
        dir(".claude/commands", ".outlaw/commands", "commandes Claude")
        dir(".claude/skills", ".outlaw/skills", "skills Claude")
        dir(".claude/agents", ".outlaw/agents", "agents Claude")
        // PB1-4 (RV-H8 SHOULD 5): CLAUDE.md, GEMINI.md, .cursor/rules and .cursorrules are NOT copied: OutlawMemoryFile
        // already reads them in place (a copy in .outlaw/rules would only be read twice). Gemini's settings.json is not a
        // rule file and nothing would read its copy.
        file(".mcp.json", ".outlaw/mcp.json", "serveurs MCP")
        return out.filter { !File(root, it.to).exists() }
    }

    /** Copies the chosen candidates; returns the paths written (relative). Existing Outlaw files are never overwritten. */
    fun apply(root: File, chosen: List<Candidate>): List<String> {
        val written = ArrayList<String>()
        for (c in chosen) {
            val src = Mentions.inside(root, c.from) ?: continue
            val dst = File(root, c.to)
            if (dst.exists()) continue
            if (src.isDirectory) {
                // RV-H8 SHOULD 4: never descend into a symlinked directory, never copy a file whose real path leaves the project.
                val base = root.canonicalFile
                fun link(f: File) = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(true)
                fun within(f: File) = runCatching { f.canonicalFile.path.startsWith(base.path + File.separator) }.getOrDefault(false)
                src.walkTopDown().onEnter { it == src || (!link(it) && within(it)) }
                    .filter { it.isFile && !link(it) && within(it) }.forEach { f ->
                    val t = File(dst, f.relativeTo(src).path)
                    t.parentFile?.mkdirs()
                    f.copyTo(t, overwrite = false)
                    written += t.relativeTo(root).path
                }
            } else {
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = false)
                written += c.to
            }
        }
        return written
    }
}

/** HA 71 — « Faire une skill de ça »: a SKILL.md from a finished run's request and steps. */
object Skillify {
    fun draft(name: String, request: String, steps: List<String>, finalAnswer: String): String {
        val slug = Commands.slug(name).ifEmpty { "skill" }
        return buildString {
            append("---\nname: ").append(slug).append("\ndescription: ").append(request.lineSequence().first().take(120).replace('\n', ' ')).append("\n---\n\n")
            append("# ").append(name).append("\n\n## Quand l'utiliser\n").append(request.trim().take(600)).append("\n\n## Étapes\n")
            steps.filter { it.isNotBlank() }.take(30).forEachIndexed { i, s -> append(i + 1).append(". ").append(s.trim().take(200)).append('\n') }
            if (finalAnswer.isNotBlank()) append("\n## Résultat attendu\n").append(finalAnswer.trim().take(800)).append('\n')
        }
    }

    /** Writes `.outlaw/skills/<slug>/SKILL.md` (a new name if taken); returns the relative path. */
    fun write(root: File, name: String, text: String): String {
        val base = Commands.slug(name).ifEmpty { "skill" }
        var slug = base
        var n = 2
        while (File(root, ".outlaw/skills/$slug").exists()) slug = "$base-${n++}"
        val f = File(root, ".outlaw/skills/$slug/SKILL.md")
        f.parentFile?.mkdirs()
        f.writeText(text)
        return f.relativeTo(root).path
    }
}
