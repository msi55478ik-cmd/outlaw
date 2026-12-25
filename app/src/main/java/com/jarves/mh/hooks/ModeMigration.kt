package com.jarves.mh.hooks

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The one-time move of 0.4 / 0.5.0 projects to « Demander » (ADR 0020 §9, WORK_BREAKDOWN §6.0 « Default project
 * mode », fixtures a–e). Pure decision ([plan]) + a small file-backed notice ([ModeMigrationStore]).
 *
 * A project moves when its settings record no explicit choice (`actModeChosenAt` absent) and its mode is Auto or
 * missing. agy projects move only when [AgyDemanderGate.requestModeProven] (H0 item 0 (b)); otherwise they keep
 * their mode and the notice says so (Claude projects still move). Each moved project gets `actModeChosenAt`, and
 * the store records which engines were covered, so the migration never runs twice for the same engine.
 */
object ModeMigration {
    enum class Engine { AGY, CLAUDE, OTHER }

    data class Project(val id: String, val name: String, val engine: Engine, val rawSettings: String?)

    data class Moved(val id: String, val name: String, val engine: Engine)

    /** [writes]: projectId → the settings JSON to store. [moved]: what the notice lists. */
    data class Result(val writes: Map<String, String>, val moved: List<Moved>, val agyKept: Boolean, val agyCovered: Boolean)

    fun needsMove(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return true
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return true
        if (j.optLong(CHOSEN_AT, 0L) > 0L) return false
        val mode = j.optString("mode", "")
        return mode.isEmpty() || mode == com.jarves.mh.harness.AgyMode.AUTO.key
    }

    /**
     * @param alreadyCovered engines a previous run covered (from [ModeMigrationStore]); they are skipped.
     */
    fun plan(projects: List<Project>, now: Long, agyProven: Boolean, alreadyCovered: Set<Engine>): Result {
        val writes = LinkedHashMap<String, String>()
        val moved = ArrayList<Moved>()
        var agyKept = false
        for (p in projects) {
            if (p.engine == Engine.OTHER || p.engine in alreadyCovered) continue
            if (!needsMove(p.rawSettings)) continue
            if (p.engine == Engine.AGY && !agyProven) { agyKept = true; continue }
            writes[p.id] = withMode(p.rawSettings, ProjectApprovalMode.DEMANDER, now)
            moved += Moved(p.id, p.name, p.engine)
        }
        return Result(writes, moved, agyKept, agyCovered = agyProven)
    }

    /**
     * The run the app performs (0.5 lane A). Agent kind is app-wide and a project's settings JSON is shared by both
     * engines, so one project is not « an agy project » or « a Claude project »:
     * - agy proven (H0 item 0 (b)) and AGY not covered yet: every project with no explicit choice is written to
     *   « Demander » with `actModeChosenAt` (both engines then ask).
     * - agy not proven: nothing is written (agy keeps its stored mode); Claude already reads an unchosen Auto as
     *   « Demander » ([claudeMode]), so the same projects are listed for Claude with [Result.agyKept] = true.
     * Engines in [alreadyCovered] are not listed again; the run is idempotent.
     */
    fun planShared(projects: List<Project>, now: Long, agyProven: Boolean, alreadyCovered: Set<Engine>): Result {
        val claudeDone = Engine.CLAUDE in alreadyCovered
        val agyDone = Engine.AGY in alreadyCovered
        val candidates = projects.filter { needsMove(it.rawSettings) }
        if (agyProven && !agyDone) {
            val writes = LinkedHashMap<String, String>()
            candidates.forEach { writes[it.id] = withMode(it.rawSettings, ProjectApprovalMode.DEMANDER, now) }
            return Result(writes, candidates.map { Moved(it.id, it.name, Engine.AGY) }, agyKept = false, agyCovered = true)
        }
        if (!claudeDone) {
            return Result(emptyMap(), candidates.map { Moved(it.id, it.name, Engine.CLAUDE) }, agyKept = candidates.isNotEmpty(), agyCovered = agyDone)
        }
        return Result(emptyMap(), emptyList(), agyKept = false, agyCovered = agyDone)
    }

    /**
     * Claude Code's mode for a project's stored settings: Auto only as an explicit choice (`actModeChosenAt`);
     * nothing stored, unreadable, or an unchosen 0.4 Auto = « Demander » (the default and the fallback).
     */
    fun claudeMode(raw: String?): ProjectApprovalMode {
        if (needsMove(raw)) return ApprovalDefaults.NEW_PROJECT_MODE
        val j = runCatching { JSONObject(raw!!) }.getOrNull() ?: return ApprovalDefaults.NEW_PROJECT_MODE
        return ProjectApprovalMode.of(com.jarves.mh.harness.AgyMode.fromKey(j.optString("mode")), hookWanted = null)
    }

    /** The settings JSON with [mode] stored as an explicit choice made at [now]. Unknown keys are kept. */
    fun withMode(raw: String?, mode: ProjectApprovalMode, now: Long): String {
        val j = raw?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        val wasChosen = j.optLong(CHOSEN_AT, 0L) > 0L
        j.put("mode", mode.agyMode.key)
        if (mode != ProjectApprovalMode.PLAN) {
            j.put("actMode", mode.agyMode.key)
        } else if (!wasChosen && com.jarves.mh.harness.AgyMode.fromKey(j.optString("actMode")).let { it == null || it == com.jarves.mh.harness.AgyMode.AUTO }) {
            // REVIEW_A2 R1: a Plan pick never stamps an unchosen (derived) Auto act mode as chosen.
            j.put("actMode", ApprovalDefaults.NEW_PROJECT_MODE.agyMode.key)
        }
        j.put(CHOSEN_AT, now)
        return j.toString()
    }

    const val CHOSEN_AT = "actModeChosenAt"
}

/**
 * H0 item 0 (b) (HARNESS_10 §2 6b): does an approved command actually run in agy's request mode
 * (`--mode accept-edits` + the broker hook)? Until H0 records « yes », agy projects keep their mode; this one switch
 * turns the agy half of « Demander » on. Claude projects do not depend on it.
 */
object AgyDemanderGate {
    @Volatile var requestModeProven: Boolean = false

    /** The agy mode a project with nothing stored runs in: « Demander »'s when proven, else 0.4's Auto. */
    fun agyDefault(): com.jarves.mh.harness.AgyMode =
        if (requestModeProven) ApprovalDefaults.NEW_PROJECT_MODE.agyMode else com.jarves.mh.harness.AgyMode.AUTO
}

/** Persists the migration's run marker and its pending notice (survives process death; shown until answered). */
class ModeMigrationStore(private val file: File) {
    data class Notice(val moved: List<ModeMigration.Moved>, val agyKept: Boolean)

    private fun read(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())

    private fun write(j: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(j.toString())
        if (!tmp.renameTo(file)) { file.writeText(j.toString()); tmp.delete() }
    }

    fun covered(): Set<ModeMigration.Engine> {
        val a = read().optJSONArray("covered") ?: return emptySet()
        return (0 until a.length()).mapNotNull { i -> ModeMigration.Engine.entries.firstOrNull { it.name == a.optString(i) } }.toSet()
    }

    /** Records a run: the engines it covered and the notice to show (merged with one still unanswered). */
    @Synchronized
    fun record(result: ModeMigration.Result, now: Long) {
        val j = read()
        val covered = covered() + ModeMigration.Engine.CLAUDE + (if (result.agyCovered) setOf(ModeMigration.Engine.AGY) else emptySet())
        j.put("covered", JSONArray(covered.map { it.name }))
        j.put("ranAt", now)
        val pending = notice()
        val moved = (pending?.moved.orEmpty() + result.moved).distinctBy { it.id }
        if (moved.isNotEmpty() || result.agyKept) {
            j.put("notice", JSONObject()
                .put("agyKept", result.agyKept || pending?.agyKept == true)
                .put("moved", JSONArray(moved.map { JSONObject().put("id", it.id).put("name", it.name).put("engine", it.engine.name) })))
        }
        write(j)
    }

    fun notice(): Notice? {
        val n = read().optJSONObject("notice") ?: return null
        val a = n.optJSONArray("moved") ?: JSONArray()
        val moved = (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            ModeMigration.Moved(o.optString("id"), o.optString("name"), ModeMigration.Engine.entries.firstOrNull { it.name == o.optString("engine") } ?: ModeMigration.Engine.OTHER)
        }
        return Notice(moved, n.optBoolean("agyKept"))
    }

    /** One project answered (« Remettre Auto »): removed from the notice; the notice goes when nothing is left. */
    @Synchronized
    fun drop(projectId: String) {
        val j = read()
        val n = notice() ?: return
        val left = n.moved.filterNot { it.id == projectId }
        if (left.isEmpty() && !n.agyKept) j.remove("notice")
        else j.put("notice", JSONObject().put("agyKept", n.agyKept)
            .put("moved", JSONArray(left.map { JSONObject().put("id", it.id).put("name", it.name).put("engine", it.engine.name) })))
        write(j)
    }

    /** « Compris » or « Remettre Auto partout »: the notice is gone for good. */
    @Synchronized
    fun dismiss() {
        val j = read()
        j.remove("notice")
        write(j)
    }
}
