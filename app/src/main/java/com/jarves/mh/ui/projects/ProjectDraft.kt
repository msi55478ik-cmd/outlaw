package com.jarves.mh.ui.projects

import com.jarves.mh.hooks.ApprovalDefaults
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.model.projectSlug
import com.jarves.mh.ui.engines.EngineId
import org.json.JSONObject

/** S2: where a new project comes from. */
enum class ProjectSource { NEW, FOLDER, GIT, ZIP }

enum class ProjectDraftError { NAME, URL, PICK }

/** S2: the project sheet's content, saved on every edit so a process death loses nothing. */
data class ProjectDraft(
    val name: String = "",
    val source: ProjectSource = ProjectSource.NEW,
    val gitUrl: String = "",
    val pickedUri: String? = null,
    val pickedLabel: String? = null,
    val engine: EngineId = EngineId.OUTLAW,
    val mode: ProjectApprovalMode = ApprovalDefaults.NEW_PROJECT_MODE,
    /** S2b: « Nouveau » from the Projets screen can start from an Android template (null = general project). */
    val androidTemplate: AndroidTemplate? = null,
)

object ProjectDrafts {
    private val GIT_URL = Regex("^(https://[^\\s/]+/\\S+|git@[^\\s:]+:\\S+)$")

    fun validate(d: ProjectDraft): ProjectDraftError? = when (d.source) {
        ProjectSource.NEW -> if (d.name.isBlank()) ProjectDraftError.NAME else null
        ProjectSource.GIT -> if (!GIT_URL.matches(d.gitUrl.trim())) ProjectDraftError.URL else null
        ProjectSource.FOLDER, ProjectSource.ZIP -> if (d.pickedUri.isNullOrBlank()) ProjectDraftError.PICK else null
    }

    /** "https://github.com/a/outlaw-demo.git" -> "outlaw-demo". */
    fun repoName(url: String): String = url.trim().trimEnd('/').substringAfterLast('/').substringAfterLast(':').removeSuffix(".git")

    /** The project's name as the sheet shows it: the typed name, else the repo / archive / folder name (null if none). */
    fun displayName(d: ProjectDraft): String? = when (d.source) {
        ProjectSource.NEW -> d.name
        ProjectSource.GIT -> d.name.ifBlank { repoName(d.gitUrl) }
        ProjectSource.FOLDER, ProjectSource.ZIP -> d.name.ifBlank { d.pickedLabel.orEmpty().removeSuffix(".zip") }
    }.trim().takeIf { it.isNotBlank() }

    /** [base] as a folder name unique among [usedSlugs] (same rule as the projects list). */
    fun uniqueSlug(base: String, usedSlugs: Set<String>): String {
        val slug = projectSlug(base)
        return generateSequence(1) { it + 1 }.map { if (it == 1) slug else "$slug-$it" }.first { it !in usedSlugs }
    }

    /** The folder name the project gets, unique among [usedSlugs] (same rule as the projects list). */
    fun folderName(d: ProjectDraft, usedSlugs: Set<String>): String? = displayName(d)?.let { uniqueSlug(it, usedSlugs) }

    fun toJson(d: ProjectDraft): String = JSONObject()
        .put("name", d.name)
        .put("source", d.source.name)
        .put("gitUrl", d.gitUrl)
        .put("pickedUri", d.pickedUri ?: JSONObject.NULL)
        .put("pickedLabel", d.pickedLabel ?: JSONObject.NULL)
        .put("engine", d.engine.name)
        .put("mode", d.mode.key)
        .put("android", d.androidTemplate?.name ?: JSONObject.NULL)
        .toString()

    fun fromJson(raw: String): ProjectDraft? = runCatching {
        val o = JSONObject(raw)
        ProjectDraft(
            name = o.optString("name"),
            source = ProjectSource.entries.firstOrNull { it.name == o.optString("source") } ?: ProjectSource.NEW,
            gitUrl = o.optString("gitUrl"),
            pickedUri = o.optString("pickedUri").takeIf { !o.isNull("pickedUri") && it.isNotBlank() },
            pickedLabel = o.optString("pickedLabel").takeIf { !o.isNull("pickedLabel") && it.isNotBlank() },
            engine = EngineId.entries.firstOrNull { it.name == o.optString("engine") && it.agent != null } ?: EngineId.OUTLAW,
            mode = ProjectApprovalMode.fromKey(o.optString("mode")) ?: ApprovalDefaults.NEW_PROJECT_MODE,
            androidTemplate = AndroidTemplate.entries.firstOrNull { !o.isNull("android") && it.name == o.optString("android") },
        )
    }.getOrNull()
}
