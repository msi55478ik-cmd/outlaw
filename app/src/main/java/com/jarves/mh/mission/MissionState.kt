package com.jarves.mh.mission

import org.json.JSONObject

/**
 * Lane N (ADR 0003): where a mission is. A mission IS a chat (same id, same transcript). Pure Kotlin, no
 * Activity/ViewModel: a background runner (lane R, WorkManager) drives it without the UI.
 *
 * Colours (one table, Poste and Le Fil): Running = neutral text + Invite cursor, Parked = amber (needs you),
 * Queued = t3 grey, Done = success, Failed/Blocked = error. Amber is never used for anything else.
 */
sealed interface MissionState {
    /** Typed in the composer, never sent. */
    data object Draft : MissionState

    /** Waiting for the run slot (0-based FIFO position across all projects). */
    data class Queued(val pos: Int) : MissionState

    /** Its agent CLI is alive and working. [step] is 1-based; [stepCount] when the plan announced it. */
    data class Running(val step: Int = 1, val stepCount: Int? = null, val verb: String? = null) : MissionState

    /** Its CLI is alive but blocked on an approval or andon answer (Te demande). Still holds the slot. */
    data class Parked(val askId: String) : MissionState

    /** The person stopped it (or the app was killed with nothing to resume). */
    data object Stopped : MissionState

    data class Done(val verified: VerifiedState? = null) : MissionState

    data class Failed(val kind: FailKind) : MissionState

    /** The engine refuses to run at all (ACCOUNT_NOT_ELIGIBLE / Google 403 / missing guard). */
    data class Blocked(val reason: String) : MissionState

    /** Running and Parked both hold the one run slot (review B3). */
    val holdsSlot: Boolean get() = this is Running || this is Parked

    val needsYou: Boolean get() = this is Parked

    val key: String
        get() = when (this) {
            Draft -> "draft"
            is Queued -> "queued"
            is Running -> "running"
            is Parked -> "parked"
            Stopped -> "stopped"
            is Done -> "done"
            is Failed -> "failed"
            is Blocked -> "blocked"
        }

    companion object {
        fun toJson(state: MissionState): JSONObject = JSONObject().put("k", state.key).apply {
            when (state) {
                is Queued -> put("pos", state.pos)
                is Running -> {
                    put("step", state.step)
                    state.stepCount?.let { put("of", it) }
                    state.verb?.let { put("verb", it) }
                }
                is Parked -> put("ask", state.askId)
                is Done -> state.verified?.let { put("verified", it.name) }
                is Failed -> put("kind", state.kind.name)
                is Blocked -> put("reason", state.reason)
                Draft, Stopped -> Unit
            }
        }

        /** Never throws: an unknown or damaged state reads as [Stopped] (the index is a projection, not truth). */
        fun fromJson(o: JSONObject?): MissionState {
            if (o == null) return Stopped
            return runCatching {
                when (o.optString("k")) {
                    "draft" -> Draft
                    "queued" -> Queued(o.optInt("pos", 0).coerceAtLeast(0))
                    "running" -> Running(
                        step = o.optInt("step", 1).coerceAtLeast(1),
                        stepCount = if (o.has("of")) o.getInt("of") else null,
                        verb = o.optString("verb").takeIf(String::isNotBlank),
                    )
                    "parked" -> Parked(o.getString("ask"))
                    "done" -> Done(VerifiedState.entries.firstOrNull { it.name == o.optString("verified") })
                    "failed" -> Failed(FailKind.entries.firstOrNull { it.name == o.optString("kind") } ?: FailKind.Error)
                    "blocked" -> Blocked(o.optString("reason"))
                    else -> Stopped
                }
            }.getOrDefault(Stopped)
        }
    }
}

enum class VerifiedState { Verified, NotVerified }

enum class FailKind { Timeout, Interrupted, Offline, NotEligible, Error }

/**
 * One row of the mission index (ADR 0003). [startedAt]/[updatedAt] are epoch millis. [title] is the chat
 * title. [bytesUsed] and [leftovers] are filled by lanes C and F2; 0 until then.
 */
data class MissionSummary(
    val id: String,
    val projectId: String,
    val title: String,
    val agentPreset: String? = null,
    val engine: String? = null,
    val modelId: String? = null,
    val state: MissionState = MissionState.Done(),
    val startedAt: Long = 0L,
    val updatedAt: Long = 0L,
    val pendingAskId: String? = null,
    val queuePos: Int? = null,
    val verified: VerifiedState? = null,
    val bytesUsed: Long = 0L,
    val leftovers: Int = 0,
    /** Last line the person or the agent wrote (Récent subtitle, search). Never more than 160 chars. */
    val preview: String = "",
) {
    val step: Int? get() = (state as? MissionState.Running)?.step
    val stepCount: Int? get() = (state as? MissionState.Running)?.stepCount
    val verb: String? get() = (state as? MissionState.Running)?.verb

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("project", projectId)
        .put("title", title)
        .put("state", MissionState.toJson(state))
        .put("startedAt", startedAt)
        .put("updatedAt", updatedAt)
        .put("bytes", bytesUsed)
        .put("leftovers", leftovers)
        .put("preview", preview)
        .apply {
            agentPreset?.let { put("preset", it) }
            engine?.let { put("engine", it) }
            modelId?.let { put("model", it) }
            pendingAskId?.let { put("ask", it) }
            queuePos?.let { put("queuePos", it) }
            verified?.let { put("verified", it.name) }
        }

    companion object {
        const val PREVIEW_MAX = 160

        /** Null when the row is damaged (missing id/project): the caller skips it. */
        fun fromJson(o: JSONObject): MissionSummary? = runCatching {
            val id = o.getString("id").takeIf(String::isNotBlank) ?: return null
            val project = o.getString("project").takeIf(String::isNotBlank) ?: return null
            MissionSummary(
                id = id,
                projectId = project,
                title = o.optString("title"),
                agentPreset = o.optString("preset").takeIf(String::isNotBlank),
                engine = o.optString("engine").takeIf(String::isNotBlank),
                modelId = o.optString("model").takeIf(String::isNotBlank),
                state = MissionState.fromJson(o.optJSONObject("state")),
                startedAt = o.optLong("startedAt"),
                updatedAt = o.optLong("updatedAt"),
                pendingAskId = o.optString("ask").takeIf(String::isNotBlank),
                queuePos = if (o.has("queuePos")) o.getInt("queuePos") else null,
                verified = VerifiedState.entries.firstOrNull { it.name == o.optString("verified") },
                bytesUsed = o.optLong("bytes"),
                leftovers = o.optInt("leftovers"),
                preview = o.optString("preview").take(PREVIEW_MAX),
            )
        }.getOrNull()
    }
}
