package com.jarves.mh.mission

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** What [MissionIndex.rebuild] reads: the real chats on disk. Every method is corrupt-safe (never throws). */
interface TranscriptSource {
    data class ProjectRef(val id: String, val name: String)
    data class ChatRef(val id: String, val title: String, val createdAt: Long, val updatedAt: Long)

    /** The last messages of a transcript, reduced to what a mission row needs. */
    data class Tail(
        val lastFromUser: Boolean,
        val preview: String,
        val lastAt: Long,
        val verifyExit: Int?,
        val verifyTimedOut: Boolean,
        val stepCount: Int,
        val failed: Boolean,
        val stopReason: String?,
    )

    fun projects(): List<ProjectRef>
    fun chats(projectId: String): List<ChatRef>
    fun tail(projectId: String, chatId: String): Tail?
}

/**
 * Reads the 0.4 chat store directly (`filesDir/chats/<project>/index.json` + `<chat>.json`), so the index can
 * be rebuilt without the app's view model (and from a background worker). A damaged file is skipped, never
 * fatal; [onCorrupt] hears about it (diagnostics log).
 */
class FileTranscriptSource(
    private val chatsDir: File,
    private val projectList: () -> List<TranscriptSource.ProjectRef>,
    private val onCorrupt: (File, Throwable) -> Unit = { _, _ -> },
) : TranscriptSource {

    override fun projects(): List<TranscriptSource.ProjectRef> = runCatching(projectList).getOrDefault(emptyList())

    override fun chats(projectId: String): List<TranscriptSource.ChatRef> {
        val index = File(File(chatsDir, projectId), "index.json")
        if (!index.isFile) return emptyList()
        return try {
            val arr = JSONArray(index.readText())
            (0 until arr.length()).mapNotNull { i ->
                runCatching {
                    val o = arr.getJSONObject(i)
                    TranscriptSource.ChatRef(
                        id = o.getString("id"),
                        title = o.optString("title"),
                        createdAt = o.optLong("createdAtMillis"),
                        updatedAt = o.optLong("updatedAtMillis"),
                    )
                }.getOrNull()
            }
        } catch (t: Throwable) {
            onCorrupt(index, t)
            emptyList()
        }
    }

    override fun tail(projectId: String, chatId: String): TranscriptSource.Tail? {
        val file = File(File(chatsDir, projectId), "$chatId.json")
        if (!file.isFile) return null
        return try {
            tailOf(JSONArray(file.readText()))
        } catch (t: Throwable) {
            onCorrupt(file, t)
            null
        }
    }

    companion object {
        /** The reduction itself, shared with tests. Skips the welcome line and auto (system) messages for the preview. */
        fun tailOf(arr: JSONArray): TranscriptSource.Tail? {
            if (arr.length() == 0) return null
            var last: JSONObject? = null
            var lastSpoken: JSONObject? = null
            for (i in arr.length() - 1 downTo 0) {
                val o = arr.optJSONObject(i) ?: continue
                if (last == null) last = o
                // `last` is set on the first row read; only the spoken one can still be missing.
                if (lastSpoken == null && !o.optBoolean("welcome") && !o.optBoolean("auto") && o.optString("text").isNotBlank()) lastSpoken = o
                if (lastSpoken != null) break
            }
            val l = last ?: return null
            val items = l.optJSONArray("workItems")
            var failed = false
            var stop: String? = null
            if (items != null) {
                for (i in 0 until items.length()) {
                    val it = items.optJSONObject(i) ?: continue
                    if (it.optBoolean("failed")) failed = true
                    it.optString("stopReason").takeIf(String::isNotBlank)?.let { s -> stop = s }
                }
            }
            val verify = l.optJSONObject("verify")
            return TranscriptSource.Tail(
                lastFromUser = l.optBoolean("fromUser"),
                preview = (lastSpoken?.optString("text") ?: "").lineSequence().firstOrNull { it.isNotBlank() }
                    ?.let(::plainPreview)?.take(MissionSummary.PREVIEW_MAX).orEmpty(),
                lastAt = parseInstant(l.optString("createdAt")),
                verifyExit = verify?.let { if (it.has("exit") && !it.isNull("exit")) it.optInt("exit") else null },
                verifyTimedOut = verify?.optBoolean("timedOut") == true,
                stepCount = items?.length() ?: 0,
                failed = failed,
                stopReason = stop,
            )
        }

        /** [MissionState.Blocked.reason] for Google's « Vérifie ton compte » refusal (FL5). */
        const val BLOCKED_NOT_ELIGIBLE = "not_eligible"

        private val LINK = Regex("""!?\[([^\]]*)]\([^)\s]*\)""")
        private val LINE_MARK = Regex("""^\s*(?:#{1,6}\s+|>\s*|[-*+]\s+|\d+[.)]\s+)""")
        private val STRONG = Regex("""(\*\*|__)(.+?)\1""")
        private val EMPHASIS = Regex("""(?<![\w*])([*_])(?!\s)([^*_]+?)(?<!\s)\1(?![\w*])""")

        /**
         * UXA A4 (UX_CHAT #2): one line of an answer as plain text for the « Récent » preview — links and images keep
         * their text, inline code loses its backticks, emphasis and line marks (#, >, -, 1.) go. Words are never dropped.
         */
        fun plainPreview(line: String): String {
            var s = LINK.replace(line) { it.groupValues[1] }
            s = s.replace("`", "")
            s = LINE_MARK.replace(s, "")
            s = STRONG.replace(s) { it.groupValues[2] }
            s = EMPHASIS.replace(s) { it.groupValues[2] }
            return s.trim()
        }

        private fun parseInstant(raw: String): Long =
            runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)

        /**
         * The state a chat is in when nothing is live for it (cold start, rebuild). Live states (Running, Parked,
         * Queued) are never derived from disk: only the run slot and the queue can say that.
         */
        fun restingState(tail: TranscriptSource.Tail?): MissionState = when {
            tail == null -> MissionState.Draft
            tail.lastFromUser -> MissionState.Failed(FailKind.Interrupted)
            tail.stopReason == "TIMEOUT" || tail.stopReason == "TIME_LIMIT" -> MissionState.Failed(FailKind.Timeout)
            tail.stopReason == "NETWORK" || tail.stopReason == "UNREACHABLE" || tail.stopReason == "PHONE_NETWORK" -> MissionState.Failed(FailKind.Offline)
            tail.stopReason == "ACCOUNT_NOT_ELIGIBLE" -> MissionState.Blocked(BLOCKED_NOT_ELIGIBLE)
            tail.stopReason == "USER" -> MissionState.Stopped
            tail.stopReason == "CRASH" -> MissionState.Failed(FailKind.Interrupted)
            tail.failed && tail.stopReason != null -> MissionState.Failed(FailKind.Error)
            tail.verifyExit != null -> MissionState.Done(
                if (tail.verifyExit == 0 && !tail.verifyTimedOut) VerifiedState.Verified else VerifiedState.NotVerified,
            )
            else -> MissionState.Done()
        }
    }
}
