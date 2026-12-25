package com.jarves.mh.ui.firstrun

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.jarves.mh.ui.projects.ProjectDraft
import com.jarves.mh.ui.projects.ProjectDrafts

/** S2: what the first run must remember across a process death: the engine choice, the first project, the sheet draft. */
class FirstRunStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    var engineChosen: Boolean
        get() = prefs.getBoolean(KEY_ENGINE, false)
        set(value) { prefs.edit { putBoolean(KEY_ENGINE, value) } }

    var projectDone: Boolean
        get() = prefs.getBoolean(KEY_PROJECT, false)
        set(value) { prefs.edit { putBoolean(KEY_PROJECT, value) } }

    /** The « Outlaw » engine is pre-selected once; a later choice is never overwritten after a restart. */
    var outlawPreselected: Boolean
        get() = prefs.getBoolean(KEY_PRESELECTED, false)
        set(value) { prefs.edit { putBoolean(KEY_PRESELECTED, value) } }

    /**
     * Onboarding V3: how the person chose to run the AI on the « IA » screen (null = not answered yet). Survives a
     * process death so the sign-in that waits for Ubuntu still knows it is wanted.
     */
    var aiPath: AiPath?
        get() = prefs.getString(KEY_AI_PATH, null)?.let { saved -> AiPath.entries.firstOrNull { it.name == saved } }
        set(value) { prefs.edit { if (value == null) remove(KEY_AI_PATH) else putString(KEY_AI_PATH, value.name) } }

    /** Round 2 S5: the battery « Fiabilité en arrière-plan » ask was shown once (in context, see MissionBackgroundAsk). */
    var backgroundAsked: Boolean
        get() = prefs.getBoolean(KEY_BG_ASKED, false)
        set(value) { prefs.edit { putBoolean(KEY_BG_ASKED, value) } }

    /** 0.4.x people already went through the old first run: they never see these steps again. */
    fun seedFromLegacy(onboardingComplete: Boolean, runtimeSetupComplete: Boolean) {
        val hasEngine = prefs.contains(KEY_ENGINE)
        val hasProject = prefs.contains(KEY_PROJECT)
        prefs.edit {
            if (!hasEngine) putBoolean(KEY_ENGINE, onboardingComplete || runtimeSetupComplete)
            if (!hasProject) putBoolean(KEY_PROJECT, onboardingComplete)
        }
    }

    fun draft(): ProjectDraft = prefs.getString(KEY_DRAFT, null)?.let(ProjectDrafts::fromJson) ?: ProjectDraft()

    fun saveDraft(draft: ProjectDraft) {
        prefs.edit { putString(KEY_DRAFT, ProjectDrafts.toJson(draft)) }
    }

    fun clearDraft() {
        prefs.edit { remove(KEY_DRAFT) }
    }

    companion object {
        const val FILE = "outlaw_first_run"
        private const val KEY_ENGINE = "engine_chosen"
        private const val KEY_PROJECT = "first_project_done"
        private const val KEY_PRESELECTED = "outlaw_preselected"
        private const val KEY_DRAFT = "project_draft"
        private const val KEY_AI_PATH = "ai_path"
        private const val KEY_BG_ASKED = "background_asked"
    }
}
