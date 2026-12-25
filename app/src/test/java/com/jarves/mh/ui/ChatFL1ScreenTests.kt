package com.jarves.mh.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.harness.TurnReviewer
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane L fix chunk FL1: the Valider watchdog card ("Toujours en cours ?") and its rerun confirm,
 * "Appliqué · à valider" and "Modifications gardées" diff cards, the restore dialog's exclusion
 * note, "Relire tout" on a cut review, the typed auto-fix line and the compact composer pill.
 */
abstract class ChatFL1Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val fr = prefix.startsWith("fr") || prefix.startsWith("ar")
    private fun t(fr: String, en: String) = if (this.fr) fr else en
    private fun str(id: Int) = ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    private fun goldenShot(name: String, settleSpinner: Boolean = false, content: @Composable () -> Unit) {
        shot(name, dark, settleSpinner = settleSpinner, content = content)
        laneLGolden(name)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun reviewOnly(): RoborazziOptions {
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        return RoborazziOptions(taskType = type)
    }

    private val noActions = TurnChangeActions({ _, _ -> }, { _, _ -> }, { _, _ -> }, { _, _ -> emptyList() })
    private val noHarness = object : ChatHarnessActions {
        override fun compact() = Unit
        override fun cancelCompaction() = Unit
        override fun undoCompaction() = Unit
        override fun snoozeCompactHint() = Unit
        override fun review(messageId: String) = Unit
        override fun cancelReview() = Unit
        override fun fixFromReview(messageId: String) = Unit
        override fun setAutoReview(enabled: Boolean) = Unit
    }

    @Composable
    private fun Chat(
        messages: List<ChatMessage>,
        isRunning: Boolean = false,
        reviewStalled: Boolean = false,
        harness: HarnessState = HarnessState(chatId = "chat-1"),
        mode: AgyMode = AgyMode.REVIEW,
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
            listState = rememberChatEndListState(messages.size),
            taskStartedAtMillis = if (isRunning) System.currentTimeMillis() - 150_000 else null,
            taskFinishedAtMillis = null,
            thinkingActive = false,
            agentKind = AgentKind.ANTIGRAVITY,
            pendingAttachments = emptyList(),
            onAttach = {},
            onRemoveAttachment = {},
            onOpenAttachment = {},
            onRunInTerminal = {},
            projectName = "outlaw-site",
            composerModel = ComposerModel(label = "Claude Sonnet 5.5", effortLabel = agyEffortLabelRes(composerEffortFor("claude-sonnet-5-5", "high"))?.let { androidx.compose.ui.res.stringResource(it) }, mode = mode),
            onRetry = {},
            onEditLast = {},
            onRunPlan = {},
            onRestoreCheckpoint = {},
            chatId = "chat-1",
            turnChangeActions = noActions,
            reviewStalled = reviewStalled,
            harness = harness,
            harnessActions = noHarness,
        )
    }

    private val ask = ChatMessage(fromUser = true, text = t("Installe les dépendances et lance les tests.", "Install the dependencies and run the tests."), checkpointId = "cp1")
    private val running = listOf(
        ActivityItem("Write completed", "package.json", kind = ActivityKind.TOOL, tool = "Write", isComplete = true),
        ActivityItem("Running Bash", "npm install && npm test", isComplete = false, kind = ActivityKind.TOOL, tool = "Bash", isCommand = true),
    )
    private val answer = ChatMessage(
        fromUser = false,
        text = t("C'est fait : le thème suit le système, avec un bouton dans l'en-tête.", "Done: the theme follows the system, with a toggle in the header."),
        workedMillis = 48_000,
        workItems = listOf(
            ActivityItem("Write completed", "tailwind.config.ts", kind = ActivityKind.TOOL, tool = "Write"),
            ActivityItem("Write completed", "src/components/ThemeToggle.tsx", kind = ActivityKind.TOOL, tool = "Write"),
        ),
    )
    private val darkAsk = ChatMessage(fromUser = true, text = t("Ajoute un mode sombre au site.", "Add a dark mode to the site."), checkpointId = "cp2")
    private fun card(decision: FileDecision, keptOnSend: Int = 0) = ChatMessage(
        id = "diff-1",
        fromUser = false,
        text = "",
        changes = TurnChanges(
            "cp2", "cp2b", AgyMode.REVIEW,
            listOf(
                TurnFileChange("tailwind.config.ts", FileChangeKind.MODIFIED, 3, 2, "a1", "a2", decision = decision),
                TurnFileChange("src/components/ThemeToggle.tsx", FileChangeKind.ADDED, 38, 0, null, "b2", decision = decision),
            ),
            keptOnSend = keptOnSend,
        ),
    )

    // Critic R4 N6: the running card's spinner shows an open arc, not its first-frame « , ».
    @Test fun stallCard() = goldenShot("${prefix}_fl1_stall_card", settleSpinner = true) {
        Chat(listOf(ask), isRunning = true, reviewStalled = true, live = running)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun rerunConfirm() {
        shot("${prefix}_fl1_rerun_tmp", dark, checkContrast = false) {
            Chat(
                listOf(ask),
                isRunning = true,
                reviewStalled = true,
                live = running,
                harness = HarnessState(
                    chatId = "chat-1",
                    rerunPreview = RerunPreview(listOf("package.json", "package-lock.json", "src/setupTests.ts"), hasCheckpoint = true),
                ),
            )
        }
        captureScreenRoboImage("build/outputs/roborazzi/${prefix}_fl1_rerun_confirm.png", reviewOnly())
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun rerunConfirmNothingChanged() {
        shot("${prefix}_fl1_rerun_tmp2", dark, checkContrast = false) {
            Chat(listOf(ask), isRunning = true, reviewStalled = true, live = running,
                harness = HarnessState(chatId = "chat-1", rerunPreview = RerunPreview(emptyList(), hasCheckpoint = true)))
        }
        captureScreenRoboImage("build/outputs/roborazzi/${prefix}_fl1_rerun_confirm_none.png", reviewOnly())
    }

    @Test fun diffPending() = shot("${prefix}_fl1_diff_pending", dark) {
        Chat(listOf(darkAsk, answer, card(FileDecision.PENDING)))
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun restoreDialogNote() {
        shot("${prefix}_fl1_restore_tmp", dark) {
            Chat(listOf(darkAsk, answer, card(FileDecision.KEPT)))
        }
        // At 150 % the (labelled) diff card is tall enough to push the answer's actions out of the lazy list.
        // Outlaw 0.1.1 final, item 4: « Restaurer » lives in the person's bubble's long-press menu (no icon under it).
        compose.onNode(androidx.compose.ui.test.hasTestTag(CHAT_USER_BUBBLE_TAG), useUnmergedTree = true).performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.chat_restore)).performClick()
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/${prefix}_fl1_restore_dialog.png", reviewOnly())
    }

    @Test fun reviewCut() = shot("${prefix}_fl1_review_cut", dark) {
        val review = TurnReviewer.parse(
            t("VERDICT: OK\nFINDINGS: none", "VERDICT: OK\nFINDINGS: none"),
            truncated = true,
        )
        Chat(listOf(darkAsk, answer, card(FileDecision.KEPT).copy(review = review)))
    }

    @Test fun autoFixLine() = shot("${prefix}_fl1_autofix_line", dark) {
        Chat(
            listOf(
                darkAsk, answer,
                ChatMessage(fromUser = true, auto = true, text = "Automatic verification failed (attempt 2 of 3).", autoKind = AutoKind.VERIFY_FIX, autoAttempt = 2, autoMax = 3),
                ChatMessage(fromUser = true, auto = true, text = "Your previous run was interrupted…", autoKind = AutoKind.RESUME),
            ),
            mode = AgyMode.AUTO,
        )
    }

    @Test fun pillValider() = shot("${prefix}_fl1_pill_review", dark) {
        Chat(listOf(darkAsk, answer), mode = AgyMode.REVIEW)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatFL1ShotsFrLight : ChatFL1Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatFL1ShotsFrDark : ChatFL1Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatFL1ShotsEnLight : ChatFL1Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatFL1ShotsEnDark : ChatFL1Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatFL1ShotsFrLightLargeFont : ChatFL1Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatFL1ShotsArDark : ChatFL1Shots("ar_dark", true)
