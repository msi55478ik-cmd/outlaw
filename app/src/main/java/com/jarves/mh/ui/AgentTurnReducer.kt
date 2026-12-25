package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import androidx.annotation.StringRes
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.RuntimeEvent

/** Words the turn reducer shows, resolved by the view model in the language chosen in the app. */
internal interface TurnStrings {
    fun str(@StringRes id: Int, vararg args: Any): String
    fun agentTitle(kind: AgentKind): String
    fun providerTitle(kind: ProviderKind): String
}

/**
 * The agent-turn state machine, split out of MainViewModel (M14): how each runtime event
 * (deltas, tools, thinking, completion, failure) changes [ChatSessionState]. Pure and synchronous, so
 * it is unit-tested without Android; the view model keeps the side effects (persistence,
 * watchdog, verify loop, follow-ups) and [AgentTurnStream] batches the token deltas (M4).
 */
internal class AgentTurnReducer(
    private val strings: TurnStrings,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private fun str(@StringRes id: Int, vararg args: Any): String = strings.str(id, *args)

    /**
     * N-M8: no English text is matched here any more. The CLI-output lines this used to scan for
     * ("Starting Claude Code", "Task completed"…) are no longer emitted as work items by any bridge
     * (ClaudeRuntimeBridge.terminalStatus returns null since 0.2); the only noise left is an empty row.
     */
    fun isNoisyRuntimeItem(item: ActivityItem): Boolean =
        item.kind == ActivityKind.GENERIC && item.title.isBlank() && item.detail.isBlank()


    fun finishWorkSegment(current: ChatSessionState, finishedAt: Long = clock()): ChatSessionState {
        val meaningfulItems = current.liveProcess.filterNot(::isNoisyRuntimeItem)
            .map(::boundedActivityItem)
            .map { if (it.isComplete) it else finishedItem(it) }
            .let(::boundWork)
        if (!current.liveThinking && meaningfulItems.isEmpty() && current.liveThinkingText.isBlank()) {
            return current.copy(liveProcess = emptyList(), workSegmentStartedAtMillis = null)
        }
        val startedAt = current.workSegmentStartedAtMillis ?: current.taskStartedAtMillis ?: finishedAt
        val block = ChatMessage(
            fromUser = false,
            text = "",
            workItems = meaningfulItems,
            workedMillis = com.jarves.mh.ui.v022.ActiveTime.elapsed(startedAt, finishedAt), // 0.2.2 A3-10: active time only
            thinking = current.liveThinkingText.trim(),
        )
        return current.copy(
            messages = current.messages + block,
            liveProcess = emptyList(),
            liveThinkingText = "",
            liveThinking = false,
            activeThinkingBlockId = null,
            workSegmentStartedAtMillis = null,
        )
    }

    /** Adds the complete request duration to the response produced after the latest user message. */
    fun attachTaskDuration(current: ChatSessionState, finishedAt: Long): ChatSessionState {
        val startedAt = current.taskStartedAtMillis ?: return current
        val lastUserIndex = current.messages.indexOfLast { it.fromUser }
        val responseIndex = current.messages.indices.lastOrNull { index ->
            index > lastUserIndex && !current.messages[index].fromUser && current.messages[index].text.isNotBlank()
        } ?: return current
        val updated = current.messages.toMutableList()
        updated[responseIndex] = updated[responseIndex].copy(
            workedMillis = com.jarves.mh.ui.v022.ActiveTime.elapsed(startedAt, finishedAt).coerceAtLeast(1L), // 0.2.2 A3-10
        )
        return current.copy(messages = updated)
    }

    fun appendWorkItem(current: ChatSessionState, item: ActivityItem): ChatSessionState {
        val boundedItem = boundedActivityItem(item)
        if (isNoisyRuntimeItem(boundedItem)) return current
        return current.copy(
            liveProcess = (current.liveProcess
                .map { if (!it.isComplete) finishedItem(it) else it } + boundedItem)
                .let(::boundWork),
            liveThinking = false,
            workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: clock(),
        )
    }

    /**
     * Runtime bridges report failures in English (matched by [isApiKeyFailure] and the toast
     * check), so known reasons are translated only for display.
     */
    fun localizedFailureReason(reason: String): String {
        val trimmed = reason.trim()
        Regex("^No API key is saved for (.+)\\.$").matchEntire(trimmed)?.let { match ->
            val name = match.groupValues[1]
            val kind = ProviderKind.entries.firstOrNull { it.title == name }
            return str(R.string.md_reason_no_api_key, kind?.let(strings::providerTitle) ?: name)
        }
        Regex("^(Claude Code|DeepSeek Harness) stopped with exit code (-?\\d+)$").matchEntire(trimmed)?.let { match ->
            return str(R.string.md_reason_agent_exit_code, match.groupValues[1], match.groupValues[2].toInt())
        }
        Regex("^Antigravity exited with code (-?\\d+)$").matchEntire(trimmed)?.let { match ->
            return str(R.string.md_reason_antigravity_exit_code, match.groupValues[1].toInt())
        }
        return when (trimmed) {
            "Stopped by user" -> str(R.string.md_reason_stopped_by_user)
            "User not found. Check the API key and provider account." -> str(R.string.md_reason_user_not_found)
            "The provider rejected the saved API key." -> str(R.string.md_reason_key_rejected)
            "Runtime verification failed. Nothing unverified was executed." -> str(R.string.md_reason_verification_failed)
            "The real Claude Code runtime could not start." -> str(R.string.md_reason_claude_could_not_start)
            "Claude Code reported an error" -> str(R.string.md_reason_claude_reported_error)
            "Antigravity CLI is not installed." -> str(R.string.md_reason_antigravity_cli_missing_short)
            "Antigravity needs Google sign-in. Open Settings → Coding agent." -> str(R.string.md_reason_antigravity_signin)
            "Your Antigravity account is out of credits. Check the account plan or wait for credits to reset." -> str(R.string.md_reason_antigravity_no_credits)
            "Antigravity reached the 60-minute task limit. Your files were kept." -> str(R.string.md_reason_antigravity_time_limit)
            "The selected Antigravity model is unavailable. Refresh models in Settings." -> str(R.string.md_reason_antigravity_model_unavailable)
            "Antigravity could not complete the task." -> str(R.string.md_reason_antigravity_failed)
            com.jarves.mh.runtime.DshFailure.CLAUDE_UNSUPPORTED.message -> str(R.string.vm_dsh_claude_unsupported)
            com.jarves.mh.runtime.DshFailure.STOPPED_BEFORE_PROMPT.message -> str(R.string.md_reason_dsh_stopped_before_prompt)
            com.jarves.mh.runtime.DshFailure.NO_KEY.message -> str(R.string.md_reason_dsh_no_key)
            com.jarves.mh.runtime.DshFailure.COULD_NOT_START.message -> str(R.string.md_reason_dsh_could_not_start)
            com.jarves.mh.runtime.DshFailure.UNSPECIFIED.message -> str(R.string.md_reason_dsh_unspecified)
            com.jarves.mh.runtime.DshFailure.TURN_FAILED.message -> str(R.string.md_reason_dsh_turn_failed)
            com.jarves.mh.runtime.DshFailure.BLOCKED.message -> str(R.string.md_reason_dsh_blocked)
            "No Claude subscription token is saved. Add one from Agent → AI provider." -> str(R.string.md_reason_no_claude_token)
            com.jarves.mh.runtime.DshFailure.NOT_INSTALLED.message -> str(R.string.md_reason_dsh_not_installed)
            com.jarves.mh.runtime.DshFailure.OVERSIZED.message -> str(R.string.md_reason_dsh_oversized)
            com.jarves.mh.runtime.DshFailure.AUTO_ONLY.message -> str(R.string.f5_dsh_libre_only) // F5: the gate is the Libre level
            "Antigravity CLI is not installed. Open Settings → Coding agent to install it." -> str(R.string.md_reason_antigravity_not_installed)
            "Antigravity did not answer. Try again." -> str(R.string.vm_antigravity_no_answer)
            else -> reason
        }
    }

    /** French/English copy for a typed agy failure; never agy's English sentence (R2-M2). */
    fun typedFailureText(kind: com.jarves.mh.model.StopReason, message: String): String = when (kind) {
        com.jarves.mh.model.StopReason.USER -> str(R.string.md_reason_stopped_by_user)
        com.jarves.mh.model.StopReason.UNREACHABLE -> str(R.string.fl2_stop_unreachable)
        com.jarves.mh.model.StopReason.NETWORK -> str(R.string.l03_stop_network)
        com.jarves.mh.model.StopReason.PHONE_NETWORK -> str(R.string.v2j_stop_phone_network)
        com.jarves.mh.model.StopReason.TIMEOUT -> str(R.string.vm_antigravity_no_answer)
        com.jarves.mh.model.StopReason.QUOTA -> str(R.string.md_reason_antigravity_no_credits)
        com.jarves.mh.model.StopReason.AUTH -> str(R.string.md_reason_antigravity_signin)
        com.jarves.mh.model.StopReason.MODEL_UNAVAILABLE -> str(R.string.md_reason_antigravity_model_unavailable)
        com.jarves.mh.model.StopReason.NOT_INSTALLED -> str(R.string.md_reason_antigravity_not_installed)
        com.jarves.mh.model.StopReason.TIME_LIMIT -> str(R.string.md_reason_antigravity_time_limit)
        com.jarves.mh.model.StopReason.CRASH -> Regex("code (-?\\d+)").find(message)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { str(R.string.md_reason_antigravity_exit_code, it) } ?: str(R.string.md_reason_antigravity_failed)
        com.jarves.mh.model.StopReason.UNKNOWN -> str(R.string.md_reason_antigravity_failed)
        com.jarves.mh.model.StopReason.ACCOUNT_NOT_ELIGIBLE -> str(R.string.fl5_stop_not_eligible)
        com.jarves.mh.model.StopReason.PERMISSION_DENIED -> str(R.string.agycut2_stop_denied)
    }

    fun boundedActivityItem(item: ActivityItem): ActivityItem {
        val output = item.output
        if (item.detail.length <= MAX_ACTIVITY_DETAIL_CHARS && (output == null || output.length <= MAX_ACTIVITY_DETAIL_CHARS)) return item
        return item.copy(
            detail = if (item.detail.length <= MAX_ACTIVITY_DETAIL_CHARS) item.detail else "… Earlier output omitted …\n" + item.detail.takeLast(MAX_ACTIVITY_DETAIL_CHARS),
            output = output?.let { if (it.length <= MAX_ACTIVITY_DETAIL_CHARS) it else "…\n" + it.takeLast(MAX_ACTIVITY_DETAIL_CHARS) },
        )
    }

    /** A live item that ends because the next one starts: complete, with its duration when known. */
    fun finishedItem(item: ActivityItem): ActivityItem = item.copy(
        isComplete = true,
        durationMillis = item.durationMillis ?: item.startedAtMillis?.let { clock() - it },
    )

    /**
     * One runtime event applied to the chat state, exactly as the 0.2 view model did inside
     * `_state.update`. Pure: no I/O, no clock other than [clock]. Text and thinking deltas reach it
     * batched by [AgentTurnStream] (one call per segment start and per flush), not per token.
     */
    /** Key-based providers: a rejected key also gets a toast (agy has its own sign-in card). */
    fun authFailureToast(event: RuntimeEvent.SessionFailed, agentKind: AgentKind): String? {
        val stopReason = event.kind ?: com.jarves.mh.harness.StopReasons.classify(event.reason)
        if (stopReason != com.jarves.mh.model.StopReason.AUTH || agentKind == AgentKind.ANTIGRAVITY) return null
        return event.kind?.let { typedFailureText(it, event.reason) } ?: localizedFailureReason(event.reason)
    }

    fun reduce(current: ChatSessionState, event: RuntimeEvent, planMode: Boolean): ChatSessionState {
        return if (!current.isRunning) {
            current
        } else if (current.activeSessionId != null && current.activeSessionId != event.sessionId) {
            current
        } else when (event) {
            is RuntimeEvent.SessionStarted -> current.copy(
                activeSessionId = event.sessionId,
                activity = current.activity.mapIndexed { index, item -> if (index == 0) item.copy(isComplete = true) else item },
            )
            is RuntimeEvent.AssistantDelta -> {
                val timeline = if (current.liveThinking || current.liveProcess.any { !isNoisyRuntimeItem(it) }) {
                    finishWorkSegment(current)
                } else {
                    current
                }
                val lastMessage = timeline.messages.lastOrNull()
                if (lastMessage != null && !lastMessage.fromUser && lastMessage.workItems.isEmpty() && lastMessage.workedMillis == 0L && lastMessage.thinking.isEmpty()) {
                    timeline.copy(messages = timeline.messages.dropLast(1) + lastMessage.copy(text = lastMessage.text + event.text))
                } else {
                    timeline.copy(
                        messages = timeline.messages + ChatMessage(
                            fromUser = false,
                            text = event.text,
                            planMode = planMode,
                        ),
                    )
                }
            }
            is RuntimeEvent.ThinkingDelta -> current.copy(
                liveThinkingText = (current.liveThinkingText + event.text).takeLast(MAX_THINKING_CHARS),
                liveThinking = true,
                workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: clock(),
            )
            is RuntimeEvent.ReasoningProgress -> {
                val existingIndex = current.liveProcess.indexOfLast { it.kind == ActivityKind.THINK }
                // The request-level Think summary is seeded once in sendPrompt.
                // After that segment has been committed to the timeline, later
                // agent turns must not repeat the same request summary.
                if (existingIndex < 0) return current
                val reasoning = ActivityItem(
                    kind = ActivityKind.THINK,
                    title = "Think",
                    detail = current.liveProcess.getOrNull(existingIndex)?.detail.orEmpty(),
                    isComplete = false,
                )
                val process = if (existingIndex >= 0) {
                    current.liveProcess.toMutableList().also { it[existingIndex] = reasoning }
                } else {
                    current.liveProcess + reasoning
                }
                current.copy(
                    liveProcess = process,
                    liveThinking = true,
                    workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: clock(),
                )
            }
            is RuntimeEvent.ReasoningSummary -> {
                val summary = event.summary.trim()
                val process = current.liveProcess.toMutableList()
                val existingIndex = process.indexOfLast { !it.isComplete && it.kind == ActivityKind.THINK }
                if (event.startsNewBlock) {
                    process.indices.forEach { index ->
                        if (!process[index].isComplete) process[index] = process[index].copy(isComplete = true)
                    }
                    val initial = summary.ifBlank { str(R.string.vm_thinking) }
                    val replaceFallback = current.activeThinkingBlockId == null &&
                        process.size == 1 && process.first().kind == ActivityKind.THINK
                    if (replaceFallback) {
                        process[0] = ActivityItem("Think", initial, event.isFinal, kind = ActivityKind.THINK)
                    } else {
                        process += ActivityItem("Think", initial, event.isFinal, kind = ActivityKind.THINK)
                    }
                } else if (current.activeThinkingBlockId == event.blockId && existingIndex >= 0 && summary.isNotBlank()) {
                    process[existingIndex] = process[existingIndex].copy(
                        detail = summary,
                        isComplete = event.isFinal,
                    )
                } else {
                    return current
                }
                current.copy(
                    liveProcess = process,
                    liveThinking = !event.isFinal,
                    activeThinkingBlockId = if (event.isFinal) null else event.blockId,
                    workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: clock(),
                )
            }
            is RuntimeEvent.ToolStarted -> {
                val toolStartedAt = clock()
                val planned = current.copy(
                    liveProcess = current.liveProcess.map { item ->
                        if (!item.isComplete) finishedItem(item) else item
                    },
                    liveThinking = false,
                    activeThinkingBlockId = null,
                    activity = (listOf(
                        ActivityItem("Running ${event.toolName}", event.detail, false, isCommand = event.toolName == "Bash", kind = ActivityKind.TOOL, tool = event.toolName),
                    ) + current.activity.map { if (!it.isComplete) it.copy(isComplete = true) else it })
                        .take(MAX_VISIBLE_WORK_ITEMS),
                )
                appendWorkItem(
                    planned,
                    ActivityItem(
                        "Running ${event.toolName}",
                        event.detail,
                        false,
                        isCommand = event.toolName == "Bash",
                        kind = ActivityKind.TOOL,
                        tool = event.toolName,
                        startedAtMillis = toolStartedAt,
                    ),
                )
            }
            is RuntimeEvent.ToolProgress -> {
                val runningIndex = current.liveProcess.indexOfLast {
                    !it.isComplete && it.kind == ActivityKind.TOOL && it.tool == event.toolName
                }
                if (runningIndex < 0) current else current.copy(
                    liveProcess = current.liveProcess.toMutableList().also { items ->
                        items[runningIndex] = boundedActivityItem(
                            items[runningIndex].copy(detail = event.detail),
                        )
                    },
                )
            }
            is RuntimeEvent.RuntimeLog -> uxNote(current, event.title, event.detail) ?: appendWorkItem(
                current.copy(activity = listOf(ActivityItem(event.title, event.detail)) + current.activity),
                ActivityItem(event.title, event.detail),
            )
            is RuntimeEvent.ToolRequested -> appendWorkItem(current.copy(
                pendingApproval = event.request,
                activity = listOf(ActivityItem(str(R.string.vm_waiting_approval), event.request.explanation, false)) + current.activity,
            ), ActivityItem(str(R.string.vm_waiting_approval), event.request.explanation, false))
            is RuntimeEvent.ToolApproved -> appendWorkItem(current.copy(
                pendingApproval = null,
                activity = listOf(ActivityItem(str(R.string.vm_applying_approved), str(R.string.vm_editing_project_files), false)) + current.activity,
            ), ActivityItem(str(R.string.vm_action_approved), str(R.string.vm_agent_continuing, strings.agentTitle(current.agentKind)), false))
            is RuntimeEvent.ToolRejected -> appendWorkItem(current.copy(
                pendingApproval = null,
            ), ActivityItem(str(R.string.vm_action_rejected), str(R.string.vm_agent_continue_without, strings.agentTitle(current.agentKind))))
            is RuntimeEvent.ToolCompleted -> {
                // Bridges fill empty tool results with English placeholders; translate for display.
                val summary = when (event.summary) {
                    "Tool failed" -> str(R.string.md_tool_failed)
                    "Completed successfully" -> str(R.string.md_tool_completed_successfully)
                    else -> ToolSummaryText.localize(event.summary, str(R.string.tool_output_too_long))
                }
                val runningIndex = current.liveProcess.indexOfLast {
                    !it.isComplete && it.kind == ActivityKind.TOOL && it.tool == event.toolName
                }
                val process = if (runningIndex >= 0) {
                    current.liveProcess.toMutableList().also { items ->
                        val runningItem = items[runningIndex]
                        // Same id as the running card, so an opened card stays open (M9).
                        items[runningIndex] = ActivityItem(
                            "${event.toolName} completed",
                            runningItem.detail.ifBlank { summary },
                            isCommand = event.toolName == "Bash",
                            kind = ActivityKind.TOOL,
                            tool = event.toolName,
                            id = runningItem.id,
                            startedAtMillis = runningItem.startedAtMillis,
                            durationMillis = runningItem.startedAtMillis?.let { clock() - it },
                            failed = event.failed,
                            output = summary.takeIf { runningItem.detail.isNotBlank() && it.isNotBlank() && it != runningItem.detail },
                        ).let(::boundedActivityItem)
                    }
                } else {
                    current.liveProcess + boundedActivityItem(ActivityItem(
                        "${event.toolName} completed",
                        summary,
                        isCommand = event.toolName == "Bash",
                        kind = ActivityKind.TOOL,
                        tool = event.toolName,
                        failed = event.failed,
                    ))
                }
                current.copy(
                    activity = (listOf(ActivityItem(summary, event.toolName)) + current.activity)
                        .take(MAX_VISIBLE_WORK_ITEMS),
                    liveProcess = boundWork(process),
                    liveThinking = false,
                    workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: clock(),
                )
            }
            is RuntimeEvent.FilesChanged -> current.copy(
                liveThinking = false,
                liveProcess = if (event.paths.isEmpty()) current.liveProcess else current.liveProcess +
                    ActivityItem(
                        str(R.string.vm_files_changed),
                        event.paths.take(4).joinToString(", ") + if (event.paths.size > 4) " " + str(R.string.vm_files_more, event.paths.size - 4) else "",
                    ),
                workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: clock(),
            )
            is RuntimeEvent.PreviewStarted -> current.copy(
                activity = listOf(ActivityItem(str(R.string.vm_preview_ready), event.url)) + current.activity,
                liveProcess = current.liveProcess + ActivityItem(str(R.string.vm_preview_ready), event.url),
                liveThinking = false,
                workSegmentStartedAtMillis = current.workSegmentStartedAtMillis ?: clock(),
            )
            is RuntimeEvent.SessionCompleted -> {
                val finishedAt = clock()
                attachTaskDuration(finishWorkSegment(current, finishedAt), finishedAt).copy(
                    isRunning = false,
                    activeSessionId = null,
                    activity = listOf(ActivityItem(str(R.string.vm_task_completed), str(R.string.vm_agent_finished, strings.agentTitle(current.agentKind)))) +
                        current.activity.map { if (!it.isComplete) it.copy(isComplete = true) else it },
                    taskFinishedAtMillis = finishedAt,
                    currentTaskRequest = null,
                )
            }
            is RuntimeEvent.SessionFailed -> {
                val finishedAt = clock()
                // A typed failure (agy) is localized from its class; other bridges' words go through the table.
                val stopReason = event.kind ?: com.jarves.mh.harness.StopReasons.classify(event.reason)
                val displayReason = event.kind?.let { typedFailureText(it, event.reason) } ?: localizedFailureReason(event.reason)
                val stopItem = ActivityItem(
                    "Task stopped",
                    displayReason,
                    kind = ActivityKind.STOPPED,
                    stopReason = stopReason,
                    raw = (event.raw ?: event.reason).trim().take(4_000),
                )
                attachTaskDuration(
                    finishWorkSegment(
                        appendWorkItem(current, stopItem),
                        finishedAt,
                    ),
                    finishedAt,
                ).copy(
                    isRunning = false,
                    activeSessionId = null,
                    pendingApproval = null,
                    activity = listOf(stopItem) + current.activity,
                    taskFinishedAtMillis = finishedAt,
                    currentTaskRequest = null,
                )
            }
        }
    }

    companion object {
        /** A long-running agent can poll a managed command hundreds of times. Keep the chat
         * responsive by retaining the latest useful steps instead of composing an unbounded list. */
        const val MAX_VISIBLE_WORK_ITEMS = 32

        /**
         * Minor 11: past [MAX_VISIBLE_WORK_ITEMS] the oldest steps fold into ONE "N étapes
         * précédentes" marker (kind EARLIER, the count in its detail) instead of vanishing.
         */
        fun boundWork(items: List<ActivityItem>): List<ActivityItem> {
            if (items.size <= MAX_VISIBLE_WORK_ITEMS) return items
            val keep = items.takeLast(MAX_VISIBLE_WORK_ITEMS - 1)
            val folded = items.dropLast(MAX_VISIBLE_WORK_ITEMS - 1)
            val count = folded.sumOf { if (it.kind == ActivityKind.EARLIER) it.detail.toIntOrNull() ?: 0 else 1 }
            val id = folded.firstOrNull { it.kind == ActivityKind.EARLIER }?.id ?: "earlier-steps"
            return listOf(ActivityItem("", count.toString(), kind = ActivityKind.EARLIER, id = id)) + keep
        }
        const val MAX_ACTIVITY_DETAIL_CHARS = 8_000
        const val MAX_THINKING_CHARS = 16_000
    }
}

/** H8: the native harness's UI notes become typed chat state, never raw JSON work rows. */
internal fun uxNote(current: ChatSessionState, title: String, detail: String): ChatSessionState? = when (title) {
    com.jarves.mh.outlaw.ux.TodoBoard.NOTE_TITLE -> current.copy(uxTodo = com.jarves.mh.outlaw.ux.TodoBoard.parse(detail))
    com.jarves.mh.outlaw.ux.Suggestions.NOTE_TITLE -> current.copy(uxSuggestions = com.jarves.mh.outlaw.ux.Suggestions.parse(detail))
    com.jarves.mh.outlaw.ux.UxLoop.RECAP_TITLE -> current.copy(uxRecap = detail.takeIf { it.isNotBlank() })
    else -> null
}
