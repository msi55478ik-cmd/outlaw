package com.jarves.mh.runtime

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

/**
 * PERF127: how one Claude Code turn is launched.
 * - ARCH-3: the prompt never goes in argv (Linux refuses one argument over 128 KiB, and argv is readable in
 *   /proc/<pid>/cmdline). `claude -p` with no prompt argument reads the prompt from stdin; the app writes it there.
 * - PERF127 #1: when the previous turn of the same chat ran in a Claude Code session still on disk and nothing on the
 *   user side of the chat changed since, the turn resumes it (`--resume <uuid>`) and sends only the new message
 *   instead of re-sending the whole history. Anything else (edited chat, other chat, other provider/model, missing
 *   session file, failed turn) starts a fresh session with the full prompt, exactly like before.
 * - v2k: with [plan]'s `warm`, the CLI reads stream-json user lines on a stdin that stays open
 *   (`--input-format stream-json --replay-user-messages`, both in the pinned 2.1.263 binary) so the same process answers
 *   the next message of the chat ([CliWarmPool]); the replayed user line is its liveness answer.
 */
internal object ClaudeCliInvocation {
    /** `--max-turns` for every Claude Code launch: one message's own round-trip budget. */
    const val MAX_TURNS = 25

    /** [args] carry flags only; [stdin] carries the whole prompt. */
    data class Plan(val args: List<String>, val stdin: String, val resumeId: String?)

    @JvmStatic
    @JvmOverloads
    fun plan(
        executable: String,
        model: String,
        mcpConfigPath: String?,
        fullPrompt: String,
        newMessage: String,
        resumeId: String?,
        warm: Boolean = false,
    ): Plan {
        val resume = resumeId?.takeIf { isSessionId(it) }
        val args = buildList {
            add(executable)
            // Do not use --bare here: Claude Code bare mode ignores CLAUDE_CODE_OAUTH_TOKEN,
            // which is how setup-token authenticates Claude subscriptions.
            add("-p")
            add("--output-format")
            add("stream-json")
            if (warm) {
                add("--input-format")
                add("stream-json")
                add("--replay-user-messages")
            }
            add("--include-partial-messages")
            add("--verbose")
            add("--model")
            add(model)
            add("--max-turns")
            add(MAX_TURNS.toString())
            if (mcpConfigPath != null) {
                add("--mcp-config")
                add(mcpConfigPath)
                // v22-mcp: only the app-rendered list (checked on the real Claude Code 2.1.310 --help): a repo's
                // .mcp.json can never declare a server under the bridge's name `outlaw`.
                add("--strict-mcp-config")
            }
            if (resume != null) {
                add("--resume")
                add(resume)
            }
        }
        val text = if (resume != null) newMessage else fullPrompt
        return Plan(args, if (warm) userLine(text) else text, resume)
    }

    /** v2k: one stream-json user message, newline-terminated (the format `--input-format stream-json` reads). */
    @JvmStatic
    fun userLine(text: String): String =
        JSONObject().put("type", "user").put("message", JSONObject().put("role", "user").put("content", text)).toString() + "\n"

    /**
     * v2k: a complete Claude Code stream-json line (a JSON object naming its `type`): the warm liveness answer. A stderr
     * warning or a half-written line is not one.
     */
    @JvmStatic
    fun isEvent(line: String): Boolean {
        val text = line.trim()
        if (!text.startsWith("{") || !text.endsWith("}")) return false
        return runCatching { JSONObject(text).optString("type").isNotEmpty() }.getOrDefault(false)
    }

    /**
     * v2k (critic S1): the CLI's `--replay-user-messages` echo of the message just written: a `user` line flagged
     * `isReplay` (the SDK's SDKUserMessageReplay) or carrying exactly [text]. Any other line — a late event of the
     * previous turn, a tool result — is not the warm answer.
     */
    @JvmStatic
    fun isReplayOf(line: String, text: String): Boolean {
        val json = runCatching { JSONObject(line.trim()) }.getOrNull() ?: return false
        if (json.optString("type") != "user") return false
        if (json.optBoolean("isReplay", false)) return true
        val content = json.optJSONObject("message")?.opt("content")
        return content is String && content == text
    }

    /** v2k (critic S5): the `num_turns` of a `result` line (model round-trips of that turn), else null. */
    @JvmStatic
    fun numTurns(line: String): Int? = runCatching {
        val json = JSONObject(line.trim())
        if (json.optString("type") == "result" && json.has("num_turns")) json.getInt("num_turns") else null
    }.getOrNull()

    /**
     * v2k (critic R2 S4): the API message id of an `assistant` line (one per model round-trip, repeated across its
     * content blocks), else null.
     */
    @JvmStatic
    fun assistantId(line: String): String? = runCatching {
        val json = JSONObject(line.trim())
        // Critic R3 S3: a Task-tool subagent's lines (parent_tool_use_id set) are not the main loop's round-trips.
        val subagent = json.has("parent_tool_use_id") && !json.isNull("parent_tool_use_id")
        if (json.optString("type") == "assistant" && !subagent) json.optJSONObject("message")?.optString("id")?.takeIf(String::isNotEmpty) else null
    }.getOrNull()

    /** v2k (critic R3 S3): a `result` that stopped on `--max-turns`. */
    @JvmStatic
    fun isMaxTurns(line: String): Boolean = runCatching {
        val json = JSONObject(line.trim())
        json.optString("type") == "result" && json.optString("subtype") == "error_max_turns"
    }.getOrDefault(false)

    /**
     * v2k (critic R2 S4): true when a result's `num_turns` is more than this turn's own round-trips (distinct assistant
     * ids, one of slack): the CLI then counts `--max-turns` across the whole stdin stream, not per message.
     */
    @JvmStatic
    fun countsAcrossTurns(numTurns: Int, roundTripsThisTurn: Int): Boolean = numTurns > roundTripsThisTurn + 1

    /** v2k: the fingerprint of the chat's user side BEFORE this turn's message: what a warm session must already hold. */
    @JvmStatic
    fun fingerprintBefore(projectId: String, providerKey: String, history: List<com.jarves.mh.model.ChatMessage>): String =
        fingerprint(projectId, providerKey, userParts(history.dropLast(1)))

    /**
     * Writes the prompt to the CLI's stdin on its own thread (a large prompt fills the pipe), then closes stdin, or with
     * [keepOpen] (v2k) leaves it open for the next message. Closing stdin elsewhere while this writer is still blocked
     * (the 90 s cold-start rule) only makes this write fail, which is caught.
     */
    @JvmStatic
    @JvmOverloads
    fun writePrompt(process: Process, text: String, keepOpen: Boolean = false): Thread =
        Thread({
            runCatching {
                val out = process.outputStream
                // v2k: a warm-capable process keeps its stdin for the next message of the chat.
                if (keepOpen) {
                    out.write(text.toByteArray(Charsets.UTF_8))
                    out.flush()
                } else {
                    out.use {
                        it.write(text.toByteArray(Charsets.UTF_8))
                        it.flush()
                    }
                }
            }
        }, "claude-prompt-stdin").apply {
            isDaemon = true
            start()
        }

    private val SESSION_ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    /** Only a plain UUID may reach argv as a resume id (never a flag, never free text). */
    @JvmStatic
    fun isSessionId(value: String?): Boolean = value != null && SESSION_ID.matches(value)

    /** The CLI's own session id, read from any stream-json line that carries one (system/init, result). */
    @JvmStatic
    fun sessionIdFrom(line: String): String? =
        runCatching { JSONObject(line).optString("session_id").takeIf { isSessionId(it) } }.getOrNull()

    @JvmStatic
    fun resumeMissing(text: String): Boolean = text.contains("No conversation found with session ID", ignoreCase = true)

    /**
     * What the CLI session saw from the user: each user message's id, text and attachment paths. RV-127 MUST-1: the id
     * makes the key per chat, so two chats that open with the same words (« salut ») never share a session.
     */
    @JvmStatic
    fun userParts(history: List<com.jarves.mh.model.ChatMessage>): List<String> =
        history.filter { it.fromUser }.map { msg -> msg.id + "\u0000" + msg.text + msg.attachments.joinToString("") { "\u0000" + it.relativePath } }

    /**
     * RV-127 MUST-1: the Claude Code session to resume for this turn, taken OUT of [store] the moment it is chosen.
     * « Modifier » and « Renvoyer » rebuild the same earlier user side; a kept entry would resume the session that already
     * holds the replaced message, its answer and its tool actions. Taken out, a resend always starts fresh (full prompt on
     * stdin), and only a turn that ends well saves a new entry, under [ResumeChoice.fingerprintAfter].
     */
    @JvmStatic
    fun takeResume(store: ClaudeResumeStore, projectId: String, providerKey: String, history: List<com.jarves.mh.model.ChatMessage>): ResumeChoice {
        val before = fingerprint(projectId, providerKey, userParts(history.dropLast(1)))
        val after = fingerprint(projectId, providerKey, userParts(history))
        val id = runCatching { store.resumeIdFor(before) }.getOrNull()
        if (id != null) runCatching { store.forget(before) }
        return ResumeChoice(id, after)
    }

    /** sha-256 of (project, provider/model, user side of the chat); the text itself is never stored or logged. */
    @JvmStatic
    fun fingerprint(projectId: String, providerKey: String, userParts: List<String>): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun feed(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            md.update(bytes.size.toString().toByteArray())
            md.update(0)
            md.update(bytes)
        }
        feed(projectId)
        feed(providerKey)
        userParts.forEach(::feed)
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/** [ClaudeCliInvocation.takeResume]'s answer: the session to resume (or null) and the key a good turn saves under. */
internal data class ResumeChoice(val resumeId: String?, val fingerprintAfter: String)

/**
 * App-private map: fingerprint of a chat's user side after a successful turn → the Claude Code session that holds it.
 * Keyed by fingerprint so several chats of one project each keep their own session. Bounded to [MAX_ENTRIES].
 */
internal class ClaudeResumeStore(private val dir: File, private val sessionFileExists: (String) -> Boolean) {
    fun resumeIdFor(fingerprint: String): String? {
        if (!FP.matches(fingerprint)) return null
        val id = runCatching { File(dir, fingerprint).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        if (!ClaudeCliInvocation.isSessionId(id)) return null
        return id?.takeIf { sessionFileExists(it) }
    }

    fun save(fingerprint: String, sessionId: String) {
        if (!FP.matches(fingerprint) || !ClaudeCliInvocation.isSessionId(sessionId)) return
        dir.mkdirs()
        val tmp = File(dir, "$fingerprint.tmp")
        tmp.writeText(sessionId)
        if (!tmp.renameTo(File(dir, fingerprint))) tmp.delete()
        dir.listFiles()?.filter { FP.matches(it.name) }?.sortedByDescending { it.lastModified() }?.drop(MAX_ENTRIES)?.forEach { it.delete() }
    }

    fun forget(fingerprint: String) {
        if (FP.matches(fingerprint)) File(dir, fingerprint).delete()
    }

    companion object {
        const val MAX_ENTRIES = 64
        private val FP = Regex("^[0-9a-f]{64}$")

        /** Claude Code keeps each session as ~/.claude/projects/<escaped cwd>/<id>.jsonl inside the guest. */
        @JvmStatic
        fun guestSessionExists(guestProjectsDir: File, sessionId: String): Boolean =
            ClaudeCliInvocation.isSessionId(sessionId) &&
                (guestProjectsDir.listFiles()?.any { File(it, "$sessionId.jsonl").isFile } == true)
    }
}
