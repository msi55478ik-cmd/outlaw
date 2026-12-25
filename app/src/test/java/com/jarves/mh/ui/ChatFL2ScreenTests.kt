package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.ReviewVerdict
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.harness.TurnReview
import com.jarves.mh.harness.TurnReviewer
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane L fix chunk FL2: the typed "could not reach Google" stop card, a failed command showing
 * its tail, the partial and raw-OK reviews, folded earlier steps, a long running command that
 * keeps its elapsed time, and the stop card's action rows.
 */
abstract class ChatFL2Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val fr = prefix.startsWith("fr") || prefix.startsWith("ar")
    private fun t(fr: String, en: String) = if (this.fr) fr else en
    private fun str(id: Int) = ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    private fun goldenShot(name: String, content: @Composable () -> Unit) {
        shot(name, dark, content = content)
        laneLGolden(name)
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
    private fun Chat(messages: List<ChatMessage>, isRunning: Boolean = false, live: List<ActivityItem> = emptyList(), startedAgoMs: Long? = null) {
        ChatTab(
            state = ChatTabState(
                messages = messages,
                liveProcess = live,
                isRunning = isRunning,
                taskStartedAtMillis = startedAgoMs?.let { System.currentTimeMillis() - it },
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "outlaw-site",
                composerModel = ComposerModel(
                    label = "Gemini 3.8 Flash",
                    effortLabel = androidx.compose.ui.res.stringResource(R.string.chat_effort_high),
                    mode = AgyMode.AUTO,
                ),
                chatId = "chat-1",
                harness = HarnessState(chatId = "chat-1"),
            ),
            actions = ChatTabActions(
                retry = {},
                editLast = {},
                restoreCheckpoint = {},
                openModelSheet = {},
                turnChangeActions = noActions,
                harnessActions = noHarness,
            ),
            listState = rememberChatEndListState(messages.size),
        )
    }

    private val ask = ChatMessage(fromUser = true, text = t("Ajoute un mode sombre au site.", "Add a dark mode to the site."), checkpointId = "cp1")
    private fun tool(name: String, detail: String, ms: Long, failed: Boolean = false, output: String? = null) = ActivityItem(
        "", detail, kind = ActivityKind.TOOL, tool = name, isCommand = name == "Bash", id = "$name-$detail",
        durationMillis = ms, failed = failed, output = output,
    )
    private fun stopped(reason: StopReason, detail: String, raw: String) = ChatMessage(
        fromUser = false,
        text = "",
        workedMillis = 14_000,
        workItems = listOf(
            tool("Read", "tailwind.config.ts", 420),
            ActivityItem("", detail, kind = ActivityKind.STOPPED, stopReason = reason, raw = raw),
        ),
    )
    private val log = (1..40).joinToString("\n") { i ->
        when (i) {
            36 -> "FAIL src/components/ThemeToggle.test.tsx"
            37 -> "  ● ThemeToggle › renders the moon icon in dark mode"
            38 -> "    expect(icon).toHaveAttribute('data-theme', 'dark') — received 'light'"
            40 -> "Tests: 1 failed, 38 passed"
            else -> "PASS src/components/case$i.test.tsx (${i * 7} ms)"
        }
    }
    private val answer = ChatMessage(
        fromUser = false,
        text = t("C'est fait : le thème suit le système.", "Done: the theme follows the system."),
        workedMillis = 48_000,
        workItems = listOf(tool("Write", "src/components/ThemeToggle.tsx", 900)),
    )
    private fun card(review: TurnReview) = ChatMessage(
        id = "diff-1",
        fromUser = false,
        text = "",
        changes = TurnChanges(
            "cp1", "cp1b", AgyMode.AUTO,
            listOf(TurnFileChange("src/components/ThemeToggle.tsx", FileChangeKind.ADDED, 38, 0, null, "b2", decision = FileDecision.KEPT)),
        ),
        review = review,
    )

    @Test fun stopUnreachable() = goldenShot("${prefix}_fl2_stop_unreachable") {
        Chat(listOf(ask, stopped(StopReason.UNREACHABLE, str(R.string.fl2_stop_unreachable),
            "You are not logged into Antigravity\nE1014 userinfo request failed: dial tcp: lookup www.googleapis.com: i/o timeout")))
    }

    @Test fun stopQuotaActions() = shot("${prefix}_fl2_stop_quota", dark) {
        Chat(listOf(ask, stopped(StopReason.QUOTA, str(R.string.md_reason_antigravity_no_credits), "rpc error: code = ResourceExhausted desc = RESOURCE_EXHAUSTED: quota")))
    }

    @Test fun toolTail() = goldenShot("${prefix}_fl2_tool_tail") {
        Chat(
            listOf(
                ask,
                ChatMessage(fromUser = false, text = "", workedMillis = 64_000, workItems = listOf(tool("Bash", "npm test", 61_300, failed = true, output = log))),
            ),
        )
    }

    @Test fun reviewPartial() = shot("${prefix}_fl2_review_partial", dark) {
        Chat(listOf(ask, answer, card(TurnReviewer.parse("VERDICT: OK\nFINDINGS: none", truncated = true))))
    }

    @Test fun reviewRawOk() = shot("${prefix}_fl2_review_raw_ok", dark) {
        Chat(listOf(ask, answer, card(TurnReview(ReviewVerdict.UNKNOWN, emptyList(), raw = t("Rien à corriger : le bouton et la config Tailwind sont cohérents.", "Nothing to fix: the toggle and the Tailwind config are consistent.")))))
    }

    @Test fun earlierSteps() = shot("${prefix}_fl2_earlier_steps", dark) {
        val steps = (1..40).map { i -> tool(if (i % 3 == 0) "Bash" else "Read", if (i % 3 == 0) "npm run lint -- --fix" else "src/pages/page$i.tsx", 300L + i) } +
            tool("Bash", "npm run build", 8_600, failed = true, output = "src/app/layout.tsx:12:7 - error TS2304: Cannot find name 'Theme'.\nFound 1 error.")
        Chat(listOf(ask, ChatMessage(fromUser = false, text = "", workedMillis = 190_000, workItems = AgentTurnReducer.boundWork(steps))))
    }

    @Test fun liveLongCommand() = shot("${prefix}_fl2_live_long_command", dark) {
        Chat(
            listOf(ask),
            isRunning = true,
            startedAgoMs = 134_000,
            live = listOf(
                tool("Write", "package.json", 300),
                ActivityItem("", "npm install && npm run build && npm test -- --coverage --runInBand", isComplete = false, kind = ActivityKind.TOOL, tool = "Bash", isCommand = true, id = "run"),
            ),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatFL2ShotsFrLight : ChatFL2Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatFL2ShotsFrDark : ChatFL2Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatFL2ShotsEnLight : ChatFL2Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatFL2ShotsEnDark : ChatFL2Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatFL2ShotsFrLightLargeFont : ChatFL2Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatFL2ShotsFrDarkLargeFont : ChatFL2Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatFL2ShotsArLight : ChatFL2Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatFL2ShotsArDark : ChatFL2Shots("ar_dark", true)
