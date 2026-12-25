package com.jarves.mh.ui

import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane L 0.3 chat states (B1, M2, M3, M10, minors 4/6), rendered through the shared
 * [ScreenshotBase] wrapper: plan card, offline queue, typed stop card (+ details), Stop beside
 * "send next" while typing during a run, and the Edit/Retry confirmation.
 */
abstract class ChatL03Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    /** Review shot plus, for fr light/dark, a golden (see [LANE_L_GOLDEN_SHOTS]). */
    private fun goldenShot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        shot(name, dark, content = content)
        laneLGolden(name)
    }

    private fun str(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Composable
    private fun Chat(
        messages: List<ChatMessage>,
        isRunning: Boolean = false,
        online: Boolean = true,
        queued: List<QueuedFollowUp> = emptyList(),
        live: List<ActivityItem> = emptyList(),
    ) {
        ChatTab(
            messages = messages,
            approval = null,
            liveProcess = live,
            isRunning = isRunning,
            onSend = {},
            onStop = {},
            onApproval = {},
            listState = rememberLazyListState(),
            taskStartedAtMillis = if (isRunning) System.currentTimeMillis() - 42_000 else null,
            taskFinishedAtMillis = null,
            thinkingActive = false,
            agentKind = AgentKind.ANTIGRAVITY,
            pendingAttachments = emptyList(),
            onAttach = {},
            onRemoveAttachment = {},
            onOpenAttachment = {},
            onRunInTerminal = {},
            queuedFollowUps = queued,
            projectName = "outlaw-site",
            composerModel = ComposerModel(label = "Gemini 3.8 Flash", effortLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.chat_effort_high), mode = com.jarves.mh.harness.AgyMode.AUTO),
            onRetry = {},
            onEditLast = {},
            onRunPlan = {},
            online = online,
            onRestoreCheckpoint = {},
            chatId = "chat-1",
        )
    }

    private val planTurn = listOf(
        welcomeChatMessage(),
        ChatMessage(fromUser = true, text = "Passe le site en mode sombre.", checkpointId = "cp1"),
        ChatMessage(
            fromUser = false,
            planMode = true,
            text = "1. Activer `darkMode: 'class'` dans `tailwind.config.ts`\n2. Ajouter un bouton thème dans l'en-tête\n3. Mémoriser le choix dans `localStorage`",
        ),
    )

    @Test fun planCard() = goldenShot("${prefix}_l03_plan_card", dark) { Chat(planTurn) }

    @Test fun offlineQueue() = shot("${prefix}_l03_offline_queue", dark) {
        Chat(
            messages = planTurn.take(2) + ChatMessage(fromUser = false, text = "C'est fait : le thème sombre suit le système."),
            online = false,
            queued = listOf(QueuedFollowUp(projectId = "p", prompt = "Ajoute un bouton pour forcer le thème clair.", attachments = emptyList())),
        )
    }

    private val stoppedTurn = listOf(
        ChatMessage(fromUser = true, text = "Lance les tests.", checkpointId = "cp2"),
        ChatMessage(
            fromUser = false,
            text = "",
            workedMillis = 21_000,
            workItems = listOf(
                ActivityItem("Run", "npm test", isCommand = true, kind = ActivityKind.TOOL, tool = "Bash"),
                ActivityItem(
                    "Task stopped",
                    "Antigravity could not complete the task.",
                    kind = ActivityKind.STOPPED,
                    stopReason = StopReason.QUOTA,
                    raw = "rpc error: code = ResourceExhausted desc = RESOURCE_EXHAUSTED: quota exceeded for model gemini-3.8-flash-high",
                ),
            ),
        ),
    )

    @Test fun stopCard() = goldenShot("${prefix}_l03_stop_card", dark) { Chat(stoppedTurn) }

    @Test fun stopCardDetails() {
        // Outlaw 0.1.1 final, item 12: no « Détails » with the engine's raw words on the card (they are in the journal).
        shot("${prefix}_l03_stop_card_tmp", dark) { Chat(stoppedTurn) }
        compose.onAllNodesWithText(str(R.string.l03_stop_details)).assertCountEquals(0)
        compose.onAllNodesWithText("RESOURCE_EXHAUSTED", substring = true).assertCountEquals(0)
    }

    @Test fun typingWhileRunning() {
        shot("${prefix}_l03_running_tmp", dark) {
            Chat(
                messages = planTurn.take(2),
                isRunning = true,
                live = listOf(ActivityItem("Running Edit", "src/theme.ts", false, kind = ActivityKind.TOOL, tool = "Edit")),
            )
        }
        compose.onNode(hasSetTextAction()).performTextInput("Et ajoute une transition douce")
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${prefix}_l03_running_typing.png", reviewOnly())
    }

    /** Review-only capture: recorded whenever a Roborazzi task runs, never verified (no reference exists). */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun reviewOnly(): RoborazziOptions {
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        return RoborazziOptions(taskType = type)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun retryConfirm() {
        shot("${prefix}_l03_retry_tmp", dark) {
            Chat(
                listOf(
                    ChatMessage(fromUser = true, text = "Ajoute une page contact.", checkpointId = "cp3"),
                    ChatMessage(
                        fromUser = false,
                        text = "J'ai créé `contact.html` et ajouté le lien dans le menu.",
                        workedMillis = 30_000,
                        workItems = listOf(ActivityItem("Write completed", "contact.html", kind = ActivityKind.TOOL, tool = "Write")),
                    ),
                ),
            )
        }
        // Outlaw 0.1.1 final, item 4: « Réessayer » lives in the answer's long-press menu.
        compose.onAllNodesWithText("J'ai créé", substring = true).onFirst().performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.chat_retry)).performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/${prefix}_l03_retry_confirm.png", reviewOnly())
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatL03ShotsFrLight : ChatL03Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatL03ShotsFrDark : ChatL03Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatL03ShotsEnLight : ChatL03Shots("en_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatL03ShotsFrLightLargeFont : ChatL03Shots("fr_light_font150", false)
