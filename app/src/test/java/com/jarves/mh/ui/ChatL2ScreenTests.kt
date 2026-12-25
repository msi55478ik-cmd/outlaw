package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnDiff
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane L chunk 2 (B2, M9, M8): Plan · Valider · Auto in the model sheet, turn diff cards
 * (Valider pending, Auto kept, after undo), the diff viewer, the Valider stall card, and tool
 * cards (running, ok, failed, capped). Rendered through the shared [ScreenshotBase] wrapper.
 */
abstract class ChatL2Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    /** Review shot plus, for fr light/dark, a golden (see [LANE_L_GOLDEN_SHOTS]). */
    private fun goldenShot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        shot(name, dark, content = content)
        laneLGolden(name)
    }

    private val fr = prefix.startsWith("fr") || prefix.startsWith("ar")

    private val noActions = TurnChangeActions({ _, _ -> }, { _, _ -> }, { _, _ -> }, { _, _ -> emptyList() })

    @Composable
    private fun Chat(
        messages: List<ChatMessage>,
        isRunning: Boolean = false,
        live: List<ActivityItem> = emptyList(),
        reviewStalled: Boolean = false,
        mode: AgyMode = AgyMode.REVIEW,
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
            taskStartedAtMillis = if (isRunning) System.currentTimeMillis() - 64_000 else null,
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
        )
    }

    private val ask = ChatMessage(fromUser = true, text = if (fr) "Ajoute un mode sombre au site." else "Add a dark mode to the site.", checkpointId = "cp1")
    private val answer = ChatMessage(
        fromUser = false,
        text = if (fr) "C'est fait : le thème suit le système, avec un bouton dans l'en-tête." else "Done: the theme follows the system, with a toggle in the header.",
        workedMillis = 48_000,
        workItems = listOf(
            ActivityItem("Write completed", "tailwind.config.ts", kind = ActivityKind.TOOL, tool = "Write"),
            ActivityItem("Write completed", "src/components/ThemeToggle.tsx", kind = ActivityKind.TOOL, tool = "Write"),
        ),
    )

    private fun files(decision: FileDecision) = listOf(
        TurnFileChange("tailwind.config.ts", FileChangeKind.MODIFIED, 3, 2, "a1", "a2", decision = decision),
        TurnFileChange("src/components/ThemeToggle.tsx", FileChangeKind.ADDED, 38, 0, null, "b2", decision = decision),
        TurnFileChange("src/app/layout.tsx", FileChangeKind.MODIFIED, 6, 2, "c1", "c2", decision = decision),
        TurnFileChange("public/old-logo.png", FileChangeKind.DELETED, 0, 0, "d1", null, binary = true, decision = decision),
    )

    private fun card(changes: TurnChanges) = ChatMessage(fromUser = false, text = "", changes = changes)

    @Test fun modeSheet() = shot("${prefix}_l2_mode_sheet", dark) {
        androidx.compose.material3.Surface(color = com.jarves.mh.ui.theme.OutlawTheme.colors.surfaceRaised) {
            ModelSheetContent(
                ModelSheetState(
                    models = listOf("claude-sonnet-5-5", "gemini-3.8-flash-high"),
                    selected = "claude-sonnet-5-5",
                    effort = "high",
                    mode = AgyMode.REVIEW,
                    loading = false,
                    error = null,
                ),
                {}, {}, {}, {},
            )
        }
    }

    // Hotfix beta 3.1 (Guest 27 Oct): a turn that edited files ends its answer with ONE line, « 4 fichiers modifiés +47 −4 ·
    // Annuler », between the answer and its action row; no card (no « Tout garder » / « Tout défaire »). Red on 7e937c75.
    @Test fun changesLineAtTheEndOfTheAnswer() {
        shot("${prefix}_b3h1_changes_line", dark) {
            Chat(listOf(ask, answer, card(TurnChanges("cp1", "cp1b", AgyMode.REVIEW, files(FileDecision.PENDING)))))
        }
        val res = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources
        for (label in listOf(res.getString(com.jarves.mh.R.string.l03_diff_keep_all), res.getString(com.jarves.mh.R.string.l03_diff_revert_all))) {
            org.junit.Assert.assertEquals(
                "« $label » is still drawn",
                0,
                compose.onAllNodes(androidx.compose.ui.test.hasText(label, substring = true), useUnmergedTree = true).fetchSemanticsNodes().size,
            )
        }
        fun bounds(tag: String) = compose.onNode(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val text = compose.onNode(androidx.compose.ui.test.hasText(answer.text.take(12), substring = true), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val line = bounds(TURN_CHANGES_LINE_TAG)
        val row = bounds(ASSISTANT_META_TAG)
        org.junit.Assert.assertTrue("the line sits under the answer ($line, $text)", line.top >= text.bottom - 1f)
        org.junit.Assert.assertTrue("the line sits above the hour row ($line, $row)", line.bottom <= row.top + 1f)
    }

    @Test fun diffViewer() = shot("${prefix}_l2_diff_viewer", dark) {
        val before = listOf(
            "import type { Config } from 'tailwindcss'",
            "",
            "const config: Config = {",
            "  content: ['./src/**/*.{ts,tsx}'],",
            "  theme: { extend: {} },",
            "  plugins: [],",
            "}",
            "export default config",
        )
        val after = before.toMutableList().apply {
            add(3, "  darkMode: 'class',")
            set(5, "  theme: { extend: { colors: { ember: '#FF6A1A', night: '#0B0B0C' } } },")
            removeAt(6)
            add(6, "  plugins: [require('@tailwindcss/typography')],")
        }
        DiffViewerContent(
            messageId = "m",
            file = TurnFileChange("tailwind.config.ts", FileChangeKind.MODIFIED, 3, 2, "a1", "a2", decision = FileDecision.PENDING),
            actions = noActions,
            onClose = {},
            preloaded = TurnDiff.unified(before, after),
        )
    }

    private fun tool(tool: String, detail: String, ms: Long? = null, done: Boolean = true, failed: Boolean = false, output: String? = null) =
        ActivityItem(
            if (done) "$tool completed" else "Running $tool",
            detail,
            isComplete = done,
            isCommand = tool == "Bash",
            kind = ActivityKind.TOOL,
            tool = tool,
            id = "$tool-$detail",
            durationMillis = ms,
            failed = failed,
            output = output,
        )

    private val testLog = (1..40).joinToString("\n") { i ->
        when (i) {
            36 -> "FAIL src/components/ThemeToggle.test.tsx"
            37 -> "  ● ThemeToggle › renders the moon icon in dark mode"
            38 -> "    expect(icon).toHaveAttribute('data-theme', 'dark') — received 'light'"
            40 -> "Tests: 1 failed, 38 passed"
            else -> "PASS src/components/case$i.test.tsx (${i * 7} ms)"
        }
    }

    @Test fun toolRunning() = shot("${prefix}_l2_tool_running", dark) {
        Chat(
            messages = listOf(ask),
            isRunning = true,
            live = listOf(
                tool("Read", "tailwind.config.ts", 420),
                tool("Write", "src/components/ThemeToggle.tsx", 1_240),
                tool("Bash", "npm test", done = false, output = "> outlaw-site@1.0.0 test\n> vitest run\n\n RUNS  src/components/ThemeToggle.test.tsx"),
            ),
        )
    }

    @Test fun toolOk() = shot("${prefix}_l2_tool_ok", dark) {
        Chat(
            messages = listOf(ask),
            live = listOf(
                tool("Read", "tailwind.config.ts", 420),
                tool("Bash", "npm test", 4_200, output = "Tests: 12 passed"),
                tool("Search", "darkMode", 380),
            ),
        )
    }

    @Test fun toolFailed() = goldenShot("${prefix}_l2_tool_failed", dark) {
        Chat(
            listOf(
                ask,
                ChatMessage(
                    fromUser = false,
                    text = if (fr) "La compilation échoue : il manque un type." else "The build fails: a type is missing.",
                    workedMillis = 21_000,
                    workItems = listOf(
                        tool("Write", "src/app/layout.tsx", 900),
                        tool("Bash", "npm run build", 8_600, failed = true, output = "src/app/layout.tsx:12:7 - error TS2304: Cannot find name 'Theme'.\n\n12   const t: Theme = 'dark'\n         ~~~~~\nFound 1 error."),
                    ),
                ),
            ),
        )
    }

    @Test fun toolCapped() = shot("${prefix}_l2_tool_capped", dark) {
        Chat(
            listOf(
                ask,
                ChatMessage(
                    fromUser = false,
                    text = "",
                    workedMillis = 64_000,
                    workItems = listOf(tool("Bash", "npm test", 61_300, failed = true, output = testLog)),
                ),
            ),
        )
    }

    @Test fun reviewStall() = shot("${prefix}_l2_review_stall", dark) {
        Chat(
            messages = listOf(ask),
            isRunning = true,
            live = listOf(ActivityItem("Running Bash", "npm install @tailwindcss/typography", false, isCommand = true, kind = ActivityKind.TOOL, tool = "Bash")),
            reviewStalled = true,
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatL2ShotsFrLight : ChatL2Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatL2ShotsFrDark : ChatL2Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatL2ShotsEnLight : ChatL2Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatL2ShotsEnDark : ChatL2Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatL2ShotsFrLightLargeFont : ChatL2Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatL2ShotsArDark : ChatL2Shots("ar_dark", true)
