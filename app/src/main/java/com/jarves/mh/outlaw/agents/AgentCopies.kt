package com.jarves.mh.outlaw.agents

import com.jarves.mh.outlaw.herdr.Herdr
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.6 item 1 (Guest 7 nov. 14:48, « 1 » : une copie du projet par agent). Each agent works in its own git worktree of
 * the project — Herdr's `worktree.create` model (one checkout and one branch per agent, `outlaw/<nom>`), made with git
 * itself in the project's Linux space so it works with or without Herdr. The copy lives inside the project
 * (`.outlaw/copies/<nom>`, hidden from git by `info/exclude`) so the project's Linux binding sees both the copy and the
 * repository. The agent's scope is its copy ([AgentScope.root]); the person compares and merges it back from the agent
 * page (an explicit « Fusionner »), and deleting the agent always asks about its copy. Pure plumbing over [LinuxExec];
 * tested on real git.
 */
object AgentCopies {
    const val DIR = ".outlaw/copies"

    data class Copy(val agentId: String, val projectId: String, val rel: String, val branch: String, val createdAt: Long = 0L)

    fun branchFor(agentName: String): String = Herdr.branchFor(agentName)
    fun relFor(agentName: String): String = "$DIR/" + branchFor(agentName).removePrefix("outlaw/")

    // ---- The run's scope: the agent's brief carries its copy; the native run reads it (never widens anything). ----

    private val MARK = Regex("""<outlaw-copy root="([^"<>]{1,200})" branch="([^"<>]{1,200})"/>""")

    fun marker(c: Copy): String = "<outlaw-copy root=\"${c.rel}\" branch=\"${c.branch}\"/>"

    /** The copy a prompt's brief names (the last one), or null. Only ever narrows a run's scope. */
    fun rootIn(prompt: String?): String? = prompt?.let { p -> MARK.findAll(p).lastOrNull()?.groupValues?.get(1) }
        ?.takeIf { it.startsWith("$DIR/") && ".." !in it }

    private val runRoots = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 64
    }

    /** Remembers the copy a run starts in ([OutlawRuntimeBridge.startSession] → [OutlawNativeRunFactory.prepare]). */
    fun bindRun(runId: String, prompt: String?) { val r = rootIn(prompt) ?: return; synchronized(runRoots) { runRoots[runId] = r } }
    fun runRoot(runId: String): String? = synchronized(runRoots) { runRoots[runId] }

    // ---- git ----

    data class Change(val path: String, val added: Int, val removed: Int)
    data class Summary(val ahead: Int, val changes: List<Change>, val uncommitted: Int) {
        val added get() = changes.sumOf { it.added }
        val removed get() = changes.sumOf { it.removed }
        val empty get() = ahead == 0 && changes.isEmpty() && uncommitted == 0
    }

    sealed class Outcome {
        data class Done(val copy: Copy) : Outcome()
        data class Merged(val commits: Int, val files: Int) : Outcome()
        data class Conflict(val files: List<String>) : Outcome()
        data class Removed(val branchKept: Boolean) : Outcome()
        /** Why it did not happen, in git's own words (the card shows a short line, not this). */
        data class Failed(val reason: Reason, val detail: String = "") : Outcome()
    }

    enum class Reason { NO_LINUX, NOT_A_REPO, NO_COMMIT, GIT }

    private val ENV = mapOf("LC_ALL" to "C", "LANG" to "C", "GIT_TERMINAL_PROMPT" to "0")

    private suspend fun git(exec: LinuxExec, dir: ExecDir, vararg args: String, who: String? = null): ExecResult {
        val id = who?.let { listOf("-c", "user.name=$it", "-c", "user.email=agent@outlaw.local") }.orEmpty()
        return exec.run(listOf("git", "-c", "core.quotepath=false") + id + args, dir, ENV, timeoutMs = 120_000)
    }

    /** Makes [agentName]'s copy of the project in [dir] (or opens the one its branch already has). */
    suspend fun create(exec: LinuxExec, dir: ExecDir, agentId: String, projectId: String, agentName: String, now: Long = System.currentTimeMillis()): Outcome {
        if (!exec.available()) return Outcome.Failed(Reason.NO_LINUX)
        val top = git(exec, dir, "rev-parse", "--show-toplevel")
        if (!top.ok) return Outcome.Failed(Reason.NOT_A_REPO, top.output.trim())
        if (!git(exec, dir, "rev-parse", "--verify", "--quiet", "HEAD").ok) return Outcome.Failed(Reason.NO_COMMIT)
        val rel = relFor(agentName)
        val branch = branchFor(agentName)
        val copy = Copy(agentId, projectId, rel, branch, now)
        hide(exec, dir)
        if (File(dir.host, "$rel/.git").exists()) return Outcome.Done(copy)
        val exists = git(exec, dir, "rev-parse", "--verify", "--quiet", "refs/heads/$branch").ok
        val r = if (exists) git(exec, dir, "worktree", "add", rel, branch) else git(exec, dir, "worktree", "add", "-b", branch, rel, "HEAD")
        return if (r.ok) Outcome.Done(copy) else Outcome.Failed(Reason.GIT, r.output.trim().take(400))
    }

    /** `.outlaw/` never shows in the project's own changes. */
    private suspend fun hide(exec: LinuxExec, dir: ExecDir) {
        val p = git(exec, dir, "rev-parse", "--git-path", "info/exclude").output.trim().lineSequence().lastOrNull()?.trim().orEmpty()
        if (p.isEmpty()) return
        val f = if (p.startsWith("/")) File(dir.host, File(p).relativeToOrSelf(File(dir.guest)).path) else File(dir.host, p)
        runCatching {
            f.parentFile?.mkdirs()
            val text = if (f.isFile) f.readText() else ""
            if (text.lineSequence().none { it.trim() == ".outlaw/" }) f.writeText(text + (if (text.isEmpty() || text.endsWith("\n")) "" else "\n") + ".outlaw/\n")
        }
    }

    /** What the copy holds that the project does not: commits ahead, files changed, and work not yet committed. */
    suspend fun compare(exec: LinuxExec, dir: ExecDir, c: Copy): Summary? {
        val ahead = git(exec, dir, "rev-list", "--count", "HEAD..${c.branch}").takeIf { it.ok }?.output?.trim()?.lines()?.lastOrNull()?.toIntOrNull() ?: return null
        val numstat = git(exec, dir, "diff", "--numstat", "HEAD...${c.branch}").output
        val copyDir = ExecDir(File(dir.host, c.rel), dir.guest.trimEnd('/') + "/" + c.rel)
        val dirty = git(exec, copyDir, "status", "--porcelain").takeIf { it.ok }?.output?.lines()?.count { it.isNotBlank() } ?: 0
        return Summary(ahead, parseNumstat(numstat), dirty)
    }

    fun parseNumstat(text: String): List<Change> = text.lineSequence().mapNotNull { l ->
        val p = l.split('\t')
        if (p.size < 3) null else Change(p.drop(2).joinToString("\t"), p[0].toIntOrNull() ?: 0, p[1].toIntOrNull() ?: 0)
    }.toList()

    /**
     * « Fusionner » (the person's explicit yes on the card): the copy's uncommitted work is committed in the agent's name,
     * then its branch is merged into the project (`--no-ff`, one merge commit). A conflict is undone (`merge --abort`) and
     * its files are named; nothing half-merged is left.
     */
    suspend fun merge(exec: LinuxExec, dir: ExecDir, c: Copy, agentName: String, message: String): Outcome {
        if (!exec.available()) return Outcome.Failed(Reason.NO_LINUX)
        val copyDir = ExecDir(File(dir.host, c.rel), dir.guest.trimEnd('/') + "/" + c.rel)
        val dirty = git(exec, copyDir, "status", "--porcelain").output.lines().any { it.isNotBlank() }
        if (dirty) {
            git(exec, copyDir, "add", "-A")
            val cm = git(exec, copyDir, "commit", "-m", message, who = agentName)
            if (!cm.ok) return Outcome.Failed(Reason.GIT, cm.output.trim().take(400))
        }
        val s = compare(exec, dir, c) ?: return Outcome.Failed(Reason.GIT)
        if (s.ahead == 0) return Outcome.Merged(0, 0)
        val m = git(exec, dir, "merge", "--no-ff", "-m", message, c.branch, who = agentName)
        if (m.ok) return Outcome.Merged(s.ahead, s.changes.size)
        val conflicts = git(exec, dir, "diff", "--name-only", "--diff-filter=U").output.lines().filter { it.isNotBlank() }
        git(exec, dir, "merge", "--abort")
        return if (conflicts.isNotEmpty()) Outcome.Conflict(conflicts) else Outcome.Failed(Reason.GIT, m.output.trim().take(400))
    }

    /** The agent is deleted and the person said to remove its copy: the checkout goes; its branch stays unless merged. */
    suspend fun remove(exec: LinuxExec, dir: ExecDir, c: Copy): Outcome {
        if (!exec.available()) return Outcome.Failed(Reason.NO_LINUX)
        val r = git(exec, dir, "worktree", "remove", "--force", c.rel)
        if (!r.ok && File(dir.host, c.rel).exists()) return Outcome.Failed(Reason.GIT, r.output.trim().take(400))
        git(exec, dir, "worktree", "prune")
        // `branch -d` (not -D): git itself refuses to drop a branch whose work is not merged — that work is kept.
        val dropped = git(exec, dir, "branch", "-d", c.branch).ok
        return Outcome.Removed(branchKept = !dropped)
    }
}

/** The copies, one JSON file beside the agents: which agent has a copy in which project. */
class AgentCopyStore(private val file: File) {
    @Synchronized fun all(): List<AgentCopies.Copy> = runCatching {
        val a = JSONArray(file.readText())
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { o ->
            AgentCopies.Copy(o.getString("agent"), o.getString("project"), o.getString("rel"), o.getString("branch"), o.optLong("at"))
        } }
    }.getOrDefault(emptyList())

    fun of(agentId: String): List<AgentCopies.Copy> = all().filter { it.agentId == agentId }
    fun of(agentId: String, projectId: String): AgentCopies.Copy? = all().firstOrNull { it.agentId == agentId && it.projectId == projectId }

    @Synchronized fun put(c: AgentCopies.Copy) = save(all().filterNot { it.agentId == c.agentId && it.projectId == c.projectId } + c)
    @Synchronized fun drop(c: AgentCopies.Copy) = save(all().filterNot { it.agentId == c.agentId && it.projectId == c.projectId })

    private fun save(list: List<AgentCopies.Copy>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(JSONArray(list.map { JSONObject().put("agent", it.agentId).put("project", it.projectId).put("rel", it.rel).put("branch", it.branch).put("at", it.createdAt) }).toString())
        tmp.renameTo(file)
    }
}
