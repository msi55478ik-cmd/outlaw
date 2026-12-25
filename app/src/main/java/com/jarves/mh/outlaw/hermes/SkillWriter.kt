package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.ux.Commands
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Self-improving skills (port of Hermes Agent's skill loop, MIT, Nous Research): the agent creates a skill after a
 * complex task (skill_create), corrects it while using it (skill_patch) and removes it (skill_delete). The files are the
 * SKILL.md format RepoExtensions already loads (`.outlaw/skills/<slug>/SKILL.md`, front matter name/description), with
 * `source: agent` so the UI shows « proposé par l'agent ».
 * SAFETY: a skill is persistent prompt text, so EVERY write is DESTRUCTIVE (ToolPolicy: asks in Demander AND Auto,
 * refused in Plan) and its card hides « Toujours autoriser » (canAlwaysAllow = false): never auto-approved. Content is
 * scanned by [HermesScan]; a symlink anywhere on the path refuses the write.
 */
object AgentSkills {
    const val DIR = ".outlaw/skills"
    const val MAX_CHARS = 16_000

    fun base(root: File) = File(root, DIR)

    fun file(root: File, slug: String) = File(File(base(root), slug), "SKILL.md")

    /** True when [f] is inside [root]/.outlaw/skills with no symlink on the way (the check skill writes rely on). */
    fun safePath(root: File, f: File): Boolean = runCatching {
        val b = base(root).absoluteFile
        var p: File? = f.absoluteFile
        while (p != null && p.path.length >= root.absoluteFile.path.length) {
            if (Files.isSymbolicLink(p.toPath())) return false
            if (p == root.absoluteFile) break
            p = p.parentFile
        }
        f.absoluteFile.normalize().path.startsWith(b.normalize().path + File.separator)
    }.getOrDefault(false)

    fun render(slug: String, description: String, body: String): String =
        "---\nname: $slug\ndescription: ${description.replace('\n', ' ').trim().take(200)}\nsource: agent\n---\n\n${body.trim()}\n"

    /**
     * RV-HM1 SHOULD (HM1e): a skill file is written to a temp file beside it and renamed over it, so a crash or a full
     * disk never leaves a half-written SKILL.md (persistent prompt text). [beforeMove] is a test seam.
     */
    fun writeAtomic(f: File, text: String, beforeMove: () -> Unit = {}) {
        val dir = f.absoluteFile.parentFile ?: throw java.io.IOException("no parent for ${f.path}")
        dir.mkdirs()
        val tmp = File.createTempFile(".${f.name}.", ".tmp", dir)
        try {
            tmp.writeText(text)
            beforeMove()
            try {
                Files.move(tmp.toPath(), f.absoluteFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), f.absoluteFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun isAgentMade(text: String): Boolean = Commands.frontMatter(text).first["source"]?.trim() == "agent"
}

/**
 * F4 (audit B #43): the person opens, edits or deletes one skill from « Mémoire et skills ». Same rules as the agent's
 * writes: inside the skills folder only, no symbolic link on the way, atomic write, size cap; a delete never follows a
 * link (a link inside the skill is removed as a link).
 */
object SkillEdits {
    enum class Failure { UNSAFE_PATH, TOO_LONG, IO }

    private fun validSlug(slug: String) = slug.isNotBlank() && slug != "." && slug != ".." && '/' !in slug && '\\' !in slug

    fun read(root: File, slug: String): String? {
        val f = AgentSkills.file(root, slug)
        if (!validSlug(slug) || !AgentSkills.safePath(root, f)) return null
        return runCatching { f.readText() }.getOrNull()
    }

    fun save(root: File, slug: String, text: String): Failure? {
        val f = AgentSkills.file(root, slug)
        if (!validSlug(slug) || !AgentSkills.safePath(root, f)) return Failure.UNSAFE_PATH
        if (text.length > AgentSkills.MAX_CHARS) return Failure.TOO_LONG
        return runCatching { AgentSkills.writeAtomic(f, text) }.fold({ null }, { Failure.IO })
    }

    /** Deletes the skill's folder; [forget] drops its use count (the store it was counted in). */
    fun delete(root: File, slug: String, forget: () -> Unit = {}): Failure? {
        val f = AgentSkills.file(root, slug)
        if (!validSlug(slug) || !AgentSkills.safePath(root, f)) return Failure.UNSAFE_PATH
        val dir = (f.parentFile ?: return Failure.UNSAFE_PATH).toPath()
        if (!Files.exists(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) { forget(); return null }
        return runCatching {
            Files.walkFileTree(dir, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                    Files.delete(file); return java.nio.file.FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(d: java.nio.file.Path, exc: java.io.IOException?): java.nio.file.FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(d); return java.nio.file.FileVisitResult.CONTINUE
                }
            })
            forget()
        }.fold({ null }, { Failure.IO })
    }
}

/** One skill write as the card shows it: the path, the old and new text, or why it cannot happen. */
data class SkillChange(val path: String, val before: String, val after: String, val error: String?)

class SkillWriteTool(
    private val op: Op,
    private val usage: SkillUsage? = null,
    /** F4: the store a write lands in, from the call's `scope` (see [HermesKit.scopeFor]); default: the run's project. */
    private val scopeOf: (ToolContext, String?) -> HermesScope = { c, _ -> HermesScope(c.projectId, c.hostWorkspace, global = false) },
) : Tool {
    enum class Op(val toolName: String) { CREATE("skill_create"), PATCH("skill_patch"), DELETE("skill_delete") }

    override val spec: ToolSpec = when (op) {
        Op.CREATE -> ToolSpec(
            op.toolName,
            "Save a reusable skill (SKILL.md) after a complex task worked, so next time you follow it. Always asks the person.",
            """{"type":"object","properties":{"name":{"type":"string"},"description":{"type":"string"},"body":{"type":"string","description":"Markdown: when to use, steps, pitfalls"},"scope":{"type":"string","enum":["global","project"],"description":"global: a skill for every conversation; project: this project only. Default: global in a chat with no project, else project."}},"required":["name","description","body"]}""",
            ToolAccess.DESTRUCTIVE,
        )
        Op.PATCH -> ToolSpec(
            op.toolName,
            "Fix one of your skills (the project's .outlaw skills, or the global ones) in place: old_text (exact, unique) becomes new_text. Always asks the person.",
            """{"type":"object","properties":{"name":{"type":"string"},"old_text":{"type":"string"},"new_text":{"type":"string"},"scope":{"type":"string","enum":["global","project"],"description":"global: a skill for every conversation; project: this project only. Default: global in a chat with no project, else project."}},"required":["name","old_text","new_text"]}""",
            ToolAccess.DESTRUCTIVE,
        )
        Op.DELETE -> ToolSpec(
            op.toolName,
            "Delete one of your skills (the project's .outlaw skills, or the global ones; unused or duplicate). Always asks the person.",
            """{"type":"object","properties":{"name":{"type":"string"},"scope":{"type":"string","enum":["global","project"],"description":"global: a skill for every conversation; project: this project only. Default: global in a chat with no project, else project."}},"required":["name"]}""",
            ToolAccess.DESTRUCTIVE,
        )
    }

    fun change(call: ToolCall, root: File): SkillChange {
        val o = runCatching { JSONObject(call.argumentsJson) }.getOrNull() ?: return SkillChange("", "", "", "arguments must be a JSON object")
        val slug = Commands.slug(o.optString("name"))
        if (slug.isEmpty()) return SkillChange("", "", "", "name is empty")
        val f = AgentSkills.file(root, slug)
        val rel = "${AgentSkills.DIR}/$slug/SKILL.md"
        if (!AgentSkills.safePath(root, f)) return SkillChange(rel, "", "", "path is not a plain .outlaw/skills file (symlink?)")
        val before = runCatching { f.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()
        val after: String = when (op) {
            Op.CREATE -> {
                if (f.exists()) return SkillChange(rel, before, before, "skill '$slug' exists; use skill_patch")
                AgentSkills.render(slug, o.optString("description"), o.optString("body"))
            }
            Op.PATCH -> {
                if (!f.isFile) return SkillChange(rel, "", "", "no .outlaw skill named '$slug'")
                val old = o.optString("old_text")
                if (old.isEmpty()) return SkillChange(rel, before, before, "old_text is empty")
                val n = before.windowed(old.length, 1).count { it == old }
                if (n != 1) return SkillChange(rel, before, before, if (n == 0) "old_text not found" else "old_text found $n times; quote more")
                before.replace(old, o.optString("new_text"))
            }
            Op.DELETE -> {
                if (!f.isFile) return SkillChange(rel, "", "", "no .outlaw skill named '$slug'")
                ""
            }
        }
        if (after.length > AgentSkills.MAX_CHARS) return SkillChange(rel, before, before, "skill too long (${after.length}/${AgentSkills.MAX_CHARS} chars)")
        if (op != Op.DELETE) HermesScan.check(after)?.let { return SkillChange(rel, before, before, "refused by the skill scan: $it") }
        return SkillChange(rel, before, after, null)
    }

    private fun scopeArg(call: ToolCall): String? =
        runCatching { JSONObject(call.argumentsJson).optString("scope") }.getOrNull()?.takeIf { it.isNotBlank() }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = withContext(Dispatchers.IO) {
        val scope = scopeOf(context, scopeArg(call))
        val c = change(call, scope.root)
        ApprovalPreview(
            if (op == Op.DELETE) ApprovalKind.FILE_DELETE else ApprovalKind.FILE_EDIT,
            (if (c.error != null) "Skill : refusé — ${c.error}" else "Skill : ${op.toolName}" + if (scope.global) " (globale)" else "").take(160),
            c.path.ifEmpty { op.toolName },
            diffPreview = TextDiff.unified(c.path, c.before, c.after),
            canAlwaysAllow = false,
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome = withContext(Dispatchers.IO) {
        val scope = scopeOf(context, scopeArg(call))
        val root = scope.root
        val c = change(call, root)
        if (c.error != null) return@withContext ToolOutcome("error: ${c.error}. Nothing was written.", "${op.toolName} : refusé", isError = true)
        val f = File(root, c.path)
        if (op == Op.DELETE) {
            f.delete()
            f.parentFile?.takeIf { it.listFiles().isNullOrEmpty() }?.delete()
        } else {
            f.parentFile?.mkdirs()
            if (!AgentSkills.safePath(root, f)) return@withContext ToolOutcome("error: unsafe path. Nothing was written.", "${op.toolName} : refusé", isError = true)
            AgentSkills.writeAtomic(f, c.after)
        }
        val slug = f.parentFile?.name.orEmpty()
        usage?.let { u -> if (op == Op.DELETE) u.forget(scope.id, slug) else if (op == Op.CREATE) u.created(scope.id, slug) }
        // F4: a global skill is not a file of this project, so it is not reported as a changed path of the run.
        ToolOutcome("${op.toolName}: ${c.path} ${if (op == Op.DELETE) "deleted" else "saved"}${if (scope.global) " (global skill)" else ""}",
            "Skill : ${c.path}", changedPaths = if (scope.global) emptyList() else listOf(c.path))
    }
}

/**
 * Write tools (write_file, edit_file, apply_patch, str_replace_editor…) aimed at a skills directory are raised to
 * DESTRUCTIVE with no « Toujours », so a skill cannot be written around skill_create's card even in Auto.
 * HM1e (RV-HM1 SHOULD-1, required by C70): the judgement is on the CANONICAL path, never on the raw JSON text: the
 * arguments are JSON-decoded (`\u002e`, `\/`), every string is split into path tokens, and each token is normalised
 * (`\` as a separator, `.` and empty segments dropped, `..` resolved, case folded) before matching `.outlaw/skills` or
 * `.claude/skills`. A symlink that leads into a skills directory cannot be judged without the workspace, so [run]
 * resolves the tokens on disk and refuses such a call (nothing written).
 */
class SkillPathGuard(private val inner: Tool) : Tool, CallAccess {
    companion object {
        private val SKILL_DIRS = listOf(listOf(".outlaw", "skills"), listOf(".claude", "skills"))
        private val SPLIT = Regex("""[\s"'`=:;,()<>|&{}\[\]]+""")

        /** Every string value of the arguments (decoded), whole and split into path-like tokens. */
        fun tokens(argumentsJson: String): List<String> {
            val out = LinkedHashSet<String>()
            fun add(s: String) {
                out += s
                s.split(SPLIT).filter { it.isNotEmpty() }.forEach { out += it }
            }
            fun walk(v: Any?) {
                when (v) {
                    is JSONObject -> v.keys().forEach { walk(v.opt(it)) }
                    is org.json.JSONArray -> for (i in 0 until v.length()) walk(v.opt(i))
                    is String -> add(v)
                }
            }
            val parsed = runCatching { JSONObject(argumentsJson) }.getOrNull()
            if (parsed != null) walk(parsed) else add(argumentsJson)
            return out.toList()
        }

        /** The lexically canonical segments of [p]. */
        fun canonicalSegments(p: String): List<String> {
            val segs = ArrayList<String>()
            for (s in p.replace('\\', '/').split('/')) when (s) {
                "", "." -> {}
                ".." -> if (segs.isNotEmpty()) segs.removeAt(segs.size - 1)
                else -> segs += s
            }
            return segs
        }

        fun pathTouchesSkills(p: String): Boolean {
            val segs = canonicalSegments(p).map { it.lowercase() }
            return SKILL_DIRS.any { d -> segs.size >= d.size && (0..segs.size - d.size).any { i -> segs.subList(i, i + d.size) == d } }
        }

        fun touchesSkills(argumentsJson: String) = tokens(argumentsJson).any(::pathTouchesSkills)

        /**
         * P22-A: a token under the guest's workspace path ([guest], e.g. /root/proj/notes/x) names a file in the HOST
         * workspace; it is mapped there before resolving, so a guest-absolute path cannot walk through a link unseen.
         */
        private fun hostFile(tok: String, root: File, guest: String): File = when {
            guest.isNotEmpty() && (tok == guest || tok.startsWith("$guest/")) -> File(root, tok.substring(guest.length).trimStart('/'))
            File(tok).isAbsolute -> File(tok)
            else -> File(root, tok)
        }

        /** True when a path token, resolved on disk from [workspace] (symlinks followed), lands in a skills directory. */
        fun resolvesIntoSkills(argumentsJson: String, workspace: File, guestWorkspace: String = ""): Boolean {
            val root = runCatching { workspace.canonicalFile }.getOrNull() ?: return false
            val bases = SKILL_DIRS.mapNotNull { d -> runCatching { File(root, d.joinToString("/")).canonicalPath }.getOrNull() }
            val guest = guestWorkspace.trimEnd('/')
            return tokens(argumentsJson).asSequence()
                .filter { it.length in 1..1024 && '\u0000' !in it && it.none { ch -> ch.isWhitespace() } }
                .take(4000)
                .any { tok ->
                    runCatching {
                        // P22-A: judged both as resolved on disk and with `.`/`..` collapsed first (canonicalFile cannot
                        // resolve `missing/../link`, which the guest's own path walk can): either landing in skills refuses.
                        val f = hostFile(tok, root, guest)
                        listOf(f.canonicalFile.path, f.toPath().normalize().toFile().canonicalFile.path).any { c ->
                            bases.any { b -> c == b || c.startsWith(b + File.separator) } ||
                                (c.startsWith(root.path + File.separator) && pathTouchesSkills(c.substring(root.path.length)))
                        }
                    }.getOrDefault(false)
                }
        }
    }

    override val spec: ToolSpec get() = inner.spec

    private fun own(call: ToolCall): ToolAccess = (inner as? CallAccess)?.accessFor(call) ?: inner.spec.access

    override fun accessFor(call: ToolCall): ToolAccess {
        val own = own(call)
        return if (own != ToolAccess.READ && touchesSkills(call.argumentsJson)) ToolAccess.DESTRUCTIVE else own
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val p = inner.preview(call, context)
        return if (accessFor(call) == ToolAccess.DESTRUCTIVE && touchesSkills(call.argumentsJson)) p.copy(canAlwaysAllow = false) else p
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        if (own(call) != ToolAccess.READ && !touchesSkills(call.argumentsJson) && resolvesIntoSkills(call.argumentsJson, context.hostWorkspace, context.guestWorkspace)) {
            return ToolOutcome(
                "refused: this path resolves (through a link) into a skills directory; use skill_create / skill_patch, which ask the person. Nothing was written.",
                "Skill : refusé (lien vers les skills)",
                isError = true,
            )
        }
        return inner.run(call, context)
    }
}

/** How skills are used, per project (curator input): created by the agent, uses, session of last use. */
class SkillUsage(private val root: File) {
    data class Entry(val created: Long, val uses: Int, val lastSession: Int)

    private fun f(projectId: String) = File(root, projectId.replace(Regex("[^A-Za-z0-9_.-]"), "_") + "/skills.json")

    @Synchronized
    fun load(projectId: String): JSONObject = runCatching { JSONObject(f(projectId).readText()) }.getOrDefault(JSONObject())

    @Synchronized
    private fun save(projectId: String, o: JSONObject) {
        val file = f(projectId)
        file.parentFile?.mkdirs()
        AgentSkills.writeAtomic(file, o.toString())
    }

    @Synchronized
    fun sessions(projectId: String): Int = load(projectId).optInt("sessions", 0)

    @Synchronized
    fun sessionStarted(projectId: String): Int {
        val o = load(projectId)
        val n = o.optInt("sessions", 0) + 1
        o.put("sessions", n)
        save(projectId, o)
        return n
    }

    @Synchronized
    fun created(projectId: String, slug: String) = touch(projectId, slug, use = false)

    @Synchronized
    fun used(projectId: String, slug: String) = touch(projectId, slug, use = true)

    @Synchronized
    fun forget(projectId: String, slug: String) {
        val o = load(projectId)
        o.optJSONObject("skills")?.remove(slug)
        save(projectId, o)
    }

    @Synchronized
    fun entry(projectId: String, slug: String): Entry? = load(projectId).optJSONObject("skills")?.optJSONObject(slug)?.let {
        Entry(it.optLong("created"), it.optInt("uses"), it.optInt("lastSession"))
    }

    private fun touch(projectId: String, slug: String, use: Boolean) {
        val o = load(projectId)
        val sessions = o.optInt("sessions", 0)
        val skills = o.optJSONObject("skills") ?: JSONObject().also { o.put("skills", it) }
        val e = skills.optJSONObject(slug) ?: JSONObject().put("created", sessions).put("uses", 0).put("lastSession", sessions).also { skills.put(slug, it) }
        if (use) e.put("uses", e.optInt("uses") + 1).put("lastSession", sessions)
        save(projectId, o)
    }
}

/** Counts a successful `skill` / `load_skill` call for the curator. */
class SkillUseCounter(
    private val inner: Tool,
    private val usage: SkillUsage,
    /** F4: the global skills root; a skill found only there is counted under [HermesKit.GLOBAL_ID]. */
    private val globalRoot: File? = null,
) : Tool, CallAccess {
    override val spec: ToolSpec get() = inner.spec
    override fun accessFor(call: ToolCall): ToolAccess = (inner as? CallAccess)?.accessFor(call) ?: inner.spec.access
    override suspend fun preview(call: ToolCall, context: ToolContext) = inner.preview(call, context)
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val out = inner.run(call, context)
        if (!out.isError) {
            val slug = Commands.slug(runCatching { JSONObject(call.argumentsJson).optString("name") }.getOrDefault(""))
            if (slug.isNotEmpty()) withContext(Dispatchers.IO) {
                val global = globalRoot != null && !AgentSkills.file(context.hostWorkspace, slug).isFile && AgentSkills.file(globalRoot, slug).isFile
                runCatching { usage.used(if (global) HermesKit.GLOBAL_ID else context.projectId, slug) }
            }
        }
        return out
    }
}

/**
 * The curator (Hermes' skill pruning): PROPOSES, never writes. Prune = an agent-made skill not used in the last
 * [idleSessions] sessions; merge = two .outlaw skills with the same body or ≥ 70 % word overlap. A proposal is applied
 * only when the person confirms it on a dialog that shows its diff (the person's tap is the approval).
 */
class SkillCurator(private val usage: SkillUsage, private val idleSessions: Int = 10) {
    sealed interface Proposal {
        val skill: String
        data class Prune(override val skill: String, val reason: String) : Proposal
        data class Merge(override val skill: String, val into: String, val overlapPct: Int) : Proposal
    }

    data class Listed(val slug: String, val description: String, val agentMade: Boolean, val file: File)

    fun list(root: File): List<Listed> = AgentSkills.base(root).listFiles { f -> f.isDirectory && !Files.isSymbolicLink(f.toPath()) }.orEmpty()
        .sortedBy { it.name }
        .mapNotNull { d ->
            val f = File(d, "SKILL.md").takeIf { it.isFile } ?: return@mapNotNull null
            val text = runCatching { f.readText() }.getOrDefault("")
            val (front, body) = Commands.frontMatter(text)
            Listed(d.name, front["description"] ?: body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(120), AgentSkills.isAgentMade(text), f)
        }

    fun propose(root: File, projectId: String): List<Proposal> {
        val all = list(root).sortedBy { it.slug }
        val now = usage.sessions(projectId)
        val out = ArrayList<Proposal>()
        for (s in all.filter { it.agentMade }) {
            val e = usage.entry(projectId, s.slug)
            val last = e?.lastSession ?: 0
            if ((e?.uses ?: 0) == 0 && now - last >= idleSessions) out += Proposal.Prune(s.slug, "jamais utilisée depuis ${now - last} sessions")
            else if (e != null && e.uses > 0 && now - e.lastSession >= idleSessions * 3) out += Proposal.Prune(s.slug, "inutilisée depuis ${now - e.lastSession} sessions")
        }
        val words = all.associate { it.slug to bag(runCatching { it.file.readText() }.getOrDefault("")) }
        for (i in all.indices) for (j in i + 1 until all.size) {
            val a = words.getValue(all[i].slug)
            val b = words.getValue(all[j].slug)
            if (a.isEmpty() || b.isEmpty()) continue
            val pct = a.intersect(b).size * 100 / a.union(b).size
            if (pct >= 70) {
                // keep the human one / the older name; drop the agent-made one
                val (keep, drop) = if (all[j].agentMade && !all[i].agentMade) all[i] to all[j] else if (all[i].agentMade && !all[j].agentMade) all[j] to all[i] else {
                    // both of the same kind: keep the more used one, then the older one, then the first name (deterministic)
                    val ea = usage.entry(projectId, all[i].slug); val eb = usage.entry(projectId, all[j].slug)
                    val aFirst = compareValuesBy(ea to all[i].slug, eb to all[j].slug, { -(it.first?.uses ?: 0) }, { it.first?.created ?: 0 }, { it.second }) <= 0
                    if (aFirst) all[i] to all[j] else all[j] to all[i]
                }
                if (out.none { it.skill == drop.slug }) out += Proposal.Merge(drop.slug, keep.slug, pct)
            }
        }
        return out
    }

    /** The exact change a proposal makes (shown on the confirm dialog before anything is written). */
    fun preview(root: File, p: Proposal): SkillChange {
        val f = AgentSkills.file(root, p.skill)
        val before = runCatching { f.readText() }.getOrDefault("")
        return SkillChange("${AgentSkills.DIR}/${p.skill}/SKILL.md", before, "", if (!AgentSkills.safePath(root, f)) "unsafe path" else null)
    }

    /** Applied ONLY from the person's confirm tap (never by the agent, never on a timer). */
    fun applyConfirmed(root: File, projectId: String, p: Proposal): Boolean {
        val f = AgentSkills.file(root, p.skill)
        if (!AgentSkills.safePath(root, f) || !f.isFile) return false
        val ok = f.delete()
        f.parentFile?.takeIf { it.listFiles().isNullOrEmpty() }?.delete()
        if (ok) usage.forget(projectId, p.skill)
        return ok
    }

    private fun bag(text: String): Set<String> {
        val body = Commands.frontMatter(text).second
        return Regex("""[\p{L}\p{N}]{3,}""").findAll(body.lowercase()).map { it.value }.toSet()
    }
}

/** Wraps a registry: skill writes through files are guarded, skill loads are counted. */
class HermesGuardRegistry(private val base: ToolRegistry, private val usage: SkillUsage?, private val globalRoot: File? = null) : ToolRegistry {
    override val specs get() = base.specs
    override fun get(name: String): Tool? {
        val t = base[name] ?: return null
        return when {
            (name == "skill" || name == "load_skill") && usage != null -> SkillUseCounter(t, usage, globalRoot)
            t.spec.access == ToolAccess.WRITE && name != MemoryTool.NAME -> SkillPathGuard(t)
            else -> t
        }
    }
}
