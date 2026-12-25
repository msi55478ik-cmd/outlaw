package com.jarves.mh.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ToolRequest
import kotlinx.coroutines.flow.StateFlow

/**
 * Test-only adapter (R2-M4): the screenshot fixtures keep their named arguments while the app's
 * ChatTab takes [ChatTabState] + [ChatTabActions]. Pure forwarding, no logic.
 */
@Composable
internal fun ChatTab(

    messages: List<ChatMessage>,
    approval: ToolRequest?,
    liveProcess: List<ActivityItem>,
    isRunning: Boolean,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onApproval: (Boolean) -> Unit,
    listState: LazyListState,
    taskStartedAtMillis: Long?,
    taskFinishedAtMillis: Long?,
    thinkingActive: Boolean,
    agentKind: AgentKind,
    pendingAttachments: List<ChatAttachment>,
    onAttach: () -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onOpenAttachment: (ChatAttachment) -> Unit,
    onRunInTerminal: (String) -> Unit,
    onTakePhoto: () -> Unit = {},
    queuedFollowUps: List<QueuedFollowUp> = emptyList(),
    onSteerFollowUp: (String) -> Unit = {},
    onRemoveFollowUp: (String) -> Unit = {},
    readOnly: Boolean = false,
    readOnlyBlocked: Boolean = false,
    onContinueHere: () -> Unit = {},
    antigravityAuth: com.jarves.mh.runtime.AntigravityAuthState? = null,
    antigravityChecking: Boolean = false,
    onStartSignIn: () -> Unit = {},
    onSubmitSignInCode: (String) -> Unit = {},
    projectName: String = "",
    liveThinkingText: String = "",
    composerModel: ComposerModel? = null,
    onOpenModelSheet: () -> Unit = {},
    onRetry: (() -> Unit)? = null,
    onEditLast: ((String) -> Unit)? = null,
    onRunPlan: (() -> Unit)? = null,
    online: Boolean = true,
    onRestoreCheckpoint: ((String) -> Unit)? = null,
    verifyRunning: String? = null,
    onResume: (() -> Unit)? = null,
    /** Keys the composer draft, so a draft never follows the person into another chat. */
    chatId: String? = null,
    /** Garder / Annuler / Rétablir and the diff loader for the turn diff cards (B2); null = read-only. */
    turnChangeActions: TurnChangeActions? = null,
    /** Valider: the run went quiet after a command started (see ReviewWatchdog). */
    reviewStalled: Boolean = false,
    onRerunInAuto: () -> Unit = {},
    onDismissReviewStall: () -> Unit = {},
    /**
     * The answer being written and the live thinking text (M4). Read only inside the two list
     * items that show them, so a token never recomposes the chat list or the screen around it.
     */
    liveStream: StateFlow<LiveStream>? = null,
    /** "Résumer et continuer" and the reviewer pass (0.3): state and buttons; null hides them. */
    harness: HarnessState = HarnessState(),
    harnessActions: ChatHarnessActions? = null,
) {
    ChatTab(
        state = ChatTabState(
            messages = messages,
            approval = approval,
            liveProcess = liveProcess,
            isRunning = isRunning,
            taskStartedAtMillis = taskStartedAtMillis,
            taskFinishedAtMillis = taskFinishedAtMillis,
            thinkingActive = thinkingActive,
            agentKind = agentKind,
            pendingAttachments = pendingAttachments,
            queuedFollowUps = queuedFollowUps,
            readOnly = readOnly,
            readOnlyBlocked = readOnlyBlocked,
            antigravityAuth = antigravityAuth,
            antigravityChecking = antigravityChecking,
            projectName = projectName,
            liveThinkingText = liveThinkingText,
            composerModel = composerModel,
            online = online,
            verifyRunning = verifyRunning,
            chatId = chatId,
            reviewStalled = reviewStalled,
            harness = harness,
        ),
        actions = ChatTabActions(
            send = onSend,
            stop = onStop,
            approval = onApproval,
            attach = onAttach,
            removeAttachment = onRemoveAttachment,
            openAttachment = onOpenAttachment,
            runInTerminal = onRunInTerminal,
            takePhoto = onTakePhoto,
            steerFollowUp = onSteerFollowUp,
            removeFollowUp = onRemoveFollowUp,
            continueHere = onContinueHere,
            startSignIn = onStartSignIn,
            submitSignInCode = onSubmitSignInCode,
            openModelSheet = onOpenModelSheet,
            retry = onRetry,
            editLast = onEditLast,
            runPlan = onRunPlan,
            restoreCheckpoint = onRestoreCheckpoint,
            resume = onResume,
            turnChangeActions = turnChangeActions,
            rerunInAuto = onRerunInAuto,
            dismissReviewStall = onDismissReviewStall,
            harnessActions = harnessActions,
        ),
        listState = listState,
        liveStream = liveStream,
    )
}
